package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.audio.SpatialAudioEngine
import com.example.data.GroupRoomRepository
import com.example.data.LanP2pVoiceManager
import com.example.data.SessionMemoryStore
import com.example.engine.PresenceBrain
import com.example.hardware.FlickerTorchController
import com.example.hardware.HeadTrackerAndMotion
import com.example.hardware.HeadsetAndSystemMonitor
import com.example.hardware.SystemStatusSnapshot
import com.example.model.CalibratedRoom
import com.example.model.DEFAULT_P2P_PORT
import com.example.model.DEFAULT_ROOMS
import com.example.model.ExperienceMode
import com.example.model.GroupRoom
import com.example.model.IntensityLevel
import com.example.model.MemberState
import com.example.model.SessionMemory
import com.example.model.SpatialEventType
import com.example.model.SpatialSoundEvent
import com.example.model.VoiceActivity
import com.example.model.buildCalibratedRoomGraph
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.hypot

enum class AppScreen {
    HOME,
    GUIDED_SETUP,
    GROUP_LOBBY,
    EXPERIENCE,
}

data class PresencaUiState(
    val screen: AppScreen = AppScreen.HOME,
    val experienceMode: ExperienceMode = ExperienceMode.SOLO,
    val intensity: IntensityLevel = IntensityLevel.MEDIUM,
    val calibratedRoomNames: List<String> = DEFAULT_ROOMS,
    val startingRoom: String = DEFAULT_ROOMS.first(),
    val currentRoom: String = DEFAULT_ROOMS.first(),
    val userAlias: String = "",
    val systemStatus: SystemStatusSnapshot = SystemStatusSnapshot(),
    val sessionMemory: SessionMemory = SessionMemory(),
    val micPermissionGranted: Boolean = false,
    val micEchoTestActive: Boolean = false,
    val liveVoiceRms: Float = 0f,
    val liveVoiceActivity: VoiceActivity = VoiceActivity.SILENCE,
    val headYawDeg: Float = 0f,
    val torchRequestedOn: Boolean = false,
    val torchVisuallyLit: Boolean = false,
    val isEndingSoftly: Boolean = false,
    val inExperience: Boolean = false,
    val groupRoom: GroupRoom? = null,
    val groupLoading: Boolean = false,
    val groupError: String? = null,
    val groupOfflineFallback: Boolean = false,
    val localLanIp: String = "",
    val lastNotice: String? = null,
    val currentUid: String? = null,
)

class PresencaViewModel @JvmOverloads constructor(
    application: Application,
) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val memoryStore = SessionMemoryStore(appContext)
    private val systemMonitor = HeadsetAndSystemMonitor(appContext)
    private val roomRepo by lazy { GroupRoomRepository(appContext) }

    private val _uiState = MutableStateFlow(PresencaUiState())
    val uiState: StateFlow<PresencaUiState> = _uiState.asStateFlow()

    @Volatile private var latestVoiceRms = 0f
    @Volatile private var latestVoiceActivity = VoiceActivity.SILENCE
    @Volatile private var latestStepRate = 0f
    @Volatile private var latestPosX = 0f
    @Volatile private var latestPosY = 0f

    private var p2pVoice: LanP2pVoiceManager? = null

    private val audioEngine = SpatialAudioEngine(
        sampleRate = 16000,
        onLocalVoiceMetrics = { rms, activity ->
            latestVoiceRms = rms
            latestVoiceActivity = activity
            _uiState.update { it.copy(liveVoiceRms = rms, liveVoiceActivity = activity) }
        },
        onLocalMicPcmFrame = { pcm, count ->
            p2pVoice?.sendLocalVoiceFrame(pcm, count)
        },
    )

    private val torchController = FlickerTorchController(
        context = appContext,
        scope = viewModelScope,
        onBuzzLevelChanged = { buzz, lit ->
            audioEngine.torchBuzzLevel = buzz
            audioEngine.torchOn = lit
            _uiState.update { it.copy(torchVisuallyLit = lit) }
        },
        onClickSound = { turnedOn ->
            audioEngine.triggerTorchClick(turnedOn)
            _uiState.update { it.copy(torchRequestedOn = turnedOn) }
        },
    )

    private val headTracker = HeadTrackerAndMotion(
        context = appContext,
        onHeadYawChanged = { yaw ->
            audioEngine.headYawDeg = yaw
            _uiState.update { it.copy(headYawDeg = yaw) }
        },
        onStepDetected = { x, y, stepRate ->
            latestPosX = x
            latestPosY = y
            latestStepRate = stepRate
            updateRoomFromMovement(x, y)
        },
    )

    private var roomGraph: List<CalibratedRoom> = buildCalibratedRoomGraph(DEFAULT_ROOMS)
    private var brain: PresenceBrain? = null
    private var engineLoopJob: Job? = null
    private var roomObserverJob: Job? = null
    private var syncUploadJob: Job? = null
    private var lastSyncedEventSeq: Long = -1L
    private var localEventSeq: Long = 0L
    private var lastEnvTransitionX: Float = 0f
    private var lastEnvTransitionY: Float = 0f

    init {
        p2pVoice = LanP2pVoiceManager { peerUid, pcm, count ->
            audioEngine.pushPeerAudio(peerUid, pcm, count)
        }
        systemMonitor.start()
        headTracker.start()

        viewModelScope.launch {
            systemMonitor.status.collect { status ->
                val wasConnected = _uiState.value.systemStatus.headphonesConnected
                _uiState.update { it.copy(systemStatus = status) }
                audioEngine.isLateNight = status.isLateNight
                // Safety rule: if headphones are unplugged during immersion, end cleanly immediately
                if (wasConnected && !status.headphonesConnected && _uiState.value.inExperience) {
                    emergencyStop("Fones desconectados — experiência encerrada por segurança.")
                }
            }
        }

        viewModelScope.launch {
            memoryStore.memoryFlow.collect { mem ->
                roomGraph = buildCalibratedRoomGraph(mem.calibratedRoomNames)
                _uiState.update { state ->
                    val startRoom = if (mem.calibratedRoomNames.contains(state.startingRoom)) {
                        state.startingRoom
                    } else {
                        mem.calibratedRoomNames.first()
                    }
                    state.copy(
                        sessionMemory = mem,
                        intensity = if (!state.inExperience) mem.lastIntensity else state.intensity,
                        calibratedRoomNames = mem.calibratedRoomNames,
                        startingRoom = startRoom,
                        userAlias = state.userAlias.ifBlank { mem.userAlias },
                    )
                }
            }
        }

        _uiState.update {
            it.copy(
                currentUid = try { Firebase.auth.currentUser?.uid } catch (_: Exception) { null },
                localLanIp = LanP2pVoiceManager.detectLocalLanIpv4(),
            )
        }
    }

    fun refreshSystemStatus() {
        systemMonitor.refresh()
    }

    fun onMicPermissionResult(granted: Boolean) {
        _uiState.update { it.copy(micPermissionGranted = granted) }
        if (!granted) {
            _uiState.update {
                it.copy(
                    micEchoTestActive = false,
                    lastNotice = "Sem microfone, o eco da voz e as reações à fala ficam desativados.",
                )
            }
        }
    }

    fun setIntensity(level: IntensityLevel) {
        _uiState.update { it.copy(intensity = level) }
        audioEngine.intensityLevel = level
        brain?.setIntensity(level)
        viewModelScope.launch { memoryStore.saveIntensity(level) }

        val room = _uiState.value.groupRoom
        if (room != null && room.status == "lobby" && room.hostUid == _uiState.value.currentUid) {
            viewModelScope.launch {
                roomRepo.updateLobbyConfig(room.code, level, _uiState.value.calibratedRoomNames)
            }
        }
    }

    fun setStartingRoom(roomName: String) {
        _uiState.update { it.copy(startingRoom = roomName, currentRoom = roomName) }
    }

    fun setUserAlias(alias: String) {
        val clean = alias.take(24)
        _uiState.update { it.copy(userAlias = clean) }
        viewModelScope.launch { memoryStore.saveUserAlias(clean) }
    }

    fun addCalibratedRoom(rawName: String) {
        val name = rawName.trim().take(32)
        if (name.isEmpty()) return
        val current = _uiState.value.calibratedRoomNames
        if (current.size >= 8 || current.any { it.equals(name, ignoreCase = true) }) return
        val updated = current + name
        applyCalibratedRooms(updated)
    }

    fun removeCalibratedRoom(name: String) {
        val current = _uiState.value.calibratedRoomNames
        if (current.size <= 2) return
        val updated = current.filter { it != name }
        applyCalibratedRooms(updated)
    }

    private fun applyCalibratedRooms(updated: List<String>) {
        roomGraph = buildCalibratedRoomGraph(updated)
        brain?.updateRooms(roomGraph)
        _uiState.update { state ->
            val start = if (updated.contains(state.startingRoom)) state.startingRoom else updated.first()
            state.copy(calibratedRoomNames = updated, startingRoom = start, currentRoom = start)
        }
        viewModelScope.launch { memoryStore.saveCalibratedRooms(updated) }
        val room = _uiState.value.groupRoom
        if (room != null && room.status == "lobby" && room.hostUid == _uiState.value.currentUid) {
            viewModelScope.launch {
                roomRepo.updateLobbyConfig(room.code, _uiState.value.intensity, updated)
            }
        }
    }

    fun openSoloSetup() {
        stopEchoTest()
        _uiState.update {
            it.copy(
                experienceMode = ExperienceMode.SOLO,
                screen = AppScreen.GUIDED_SETUP,
                lastNotice = null,
            )
        }
    }

    fun openGroupLobby() {
        stopEchoTest()
        _uiState.update {
            it.copy(
                experienceMode = ExperienceMode.GROUP,
                screen = AppScreen.GROUP_LOBBY,
                currentUid = try { Firebase.auth.currentUser?.uid } catch (_: Exception) { null },
                groupError = null,
                localLanIp = LanP2pVoiceManager.detectLocalLanIpv4(),
            )
        }
    }

    fun onGroupAuthChanged() {
        _uiState.update {
            it.copy(
                currentUid = try { Firebase.auth.currentUser?.uid } catch (_: Exception) { null },
                groupError = null,
            )
        }
    }

    fun navigateHome() {
        stopEchoTest()
        if (_uiState.value.inExperience) {
            requestSmoothExit()
            return
        }
        _uiState.update { it.copy(screen = AppScreen.HOME, lastNotice = null, groupError = null) }
    }

    fun toggleEchoTest() {
        val state = _uiState.value
        if (!state.systemStatus.headphonesConnected) {
            _uiState.update { it.copy(lastNotice = "Conecte um fone de ouvido antes de testar o retorno de voz.") }
            return
        }
        if (!state.micPermissionGranted) {
            _uiState.update { it.copy(lastNotice = "Permita o acesso ao microfone para testar o eco.") }
            return
        }
        if (state.micEchoTestActive) {
            stopEchoTest()
        } else {
            audioEngine.start(enableMic = true, echoTestOnly = true)
            _uiState.update { it.copy(micEchoTestActive = true, lastNotice = null) }
        }
    }

    fun stopEchoTest() {
        if (_uiState.value.micEchoTestActive) {
            audioEngine.stopImmediate()
            _uiState.update { it.copy(micEchoTestActive = false) }
        }
    }

    fun playSpatialTestPing(relativeDirection: String) {
        if (!_uiState.value.systemStatus.headphonesConnected) {
            _uiState.update { it.copy(lastNotice = "Conecte um fone de ouvido para ouvir o áudio 3D.") }
            return
        }
        val baseYaw = _uiState.value.headYawDeg
        val azimuth = when (relativeDirection) {
            "LEFT" -> (baseYaw - 90f + 360f) % 360f
            "RIGHT" -> (baseYaw + 90f) % 360f
            "BEHIND" -> (baseYaw + 180f) % 360f
            else -> baseYaw
        }
        audioEngine.triggerSpatialTestPing(azimuthDeg = azimuth, distanceMeters = 1.6f)
    }

    fun toggleFlashlight() {
        torchController.toggle()
    }

    fun clearNotice() {
        _uiState.update { it.copy(lastNotice = null, groupError = null) }
    }

    // ---- GROUP ROOM OPERATIONS (FIREBASE FREE SPARK PLAN) ----

    fun createGroupRoom() {
        val state = _uiState.value
        if (!state.systemStatus.headphonesConnected) {
            _uiState.update { it.copy(groupError = "Coloque os fones de ouvido antes de criar a sala.") }
            return
        }
        val alias = state.userAlias.trim().ifBlank { "Ouvinte" }
        val lanIp = LanP2pVoiceManager.detectLocalLanIpv4()
        viewModelScope.launch {
            _uiState.update { it.copy(groupLoading = true, groupError = null, localLanIp = lanIp) }
            val result = roomRepo.createRoom(
                alias = alias,
                intensity = state.intensity,
                roomNames = state.calibratedRoomNames,
                startingRoom = state.startingRoom,
                peerLanIp = lanIp,
            )
            result.onSuccess { room ->
                _uiState.update {
                    it.copy(
                        groupRoom = room,
                        groupLoading = false,
                        experienceMode = ExperienceMode.GROUP,
                    )
                }
                startObservingGroupRoom(room.code)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(groupLoading = false, groupError = err.message ?: "Erro ao criar sala.")
                }
            }
        }
    }

    fun joinGroupRoom(code: String) {
        val state = _uiState.value
        if (!state.systemStatus.headphonesConnected) {
            _uiState.update { it.copy(groupError = "Coloque os fones de ouvido antes de entrar na sala.") }
            return
        }
        val alias = state.userAlias.trim().ifBlank { "Ouvinte" }
        val lanIp = LanP2pVoiceManager.detectLocalLanIpv4()
        viewModelScope.launch {
            _uiState.update { it.copy(groupLoading = true, groupError = null, localLanIp = lanIp) }
            val result = roomRepo.joinRoomByCode(code, alias, lanIp)
            result.onSuccess { room ->
                roomGraph = buildCalibratedRoomGraph(room.roomNames)
                _uiState.update {
                    it.copy(
                        groupRoom = room,
                        groupLoading = false,
                        experienceMode = ExperienceMode.GROUP,
                        calibratedRoomNames = room.roomNames,
                        intensity = room.parsedIntensity,
                        startingRoom = room.roomNames.firstOrNull() ?: DEFAULT_ROOMS.first(),
                    )
                }
                startObservingGroupRoom(room.code)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(groupLoading = false, groupError = err.message ?: "Não foi possível entrar na sala.")
                }
            }
        }
    }

    fun startGroupExperienceAsHost() {
        val room = _uiState.value.groupRoom ?: return
        if (!_uiState.value.systemStatus.headphonesConnected) {
            _uiState.update { it.copy(groupError = "Conecte os fones de ouvido antes de iniciar.") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(groupLoading = true, groupError = null) }
            roomRepo.startRoom(room.code)
                .onSuccess {
                    _uiState.update { it.copy(groupLoading = false) }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(groupLoading = false, groupError = err.message ?: "Erro ao iniciar sala.")
                    }
                }
        }
    }

    fun leaveGroupRoom() {
        val room = _uiState.value.groupRoom
        roomObserverJob?.cancel()
        roomObserverJob = null
        syncUploadJob?.cancel()
        syncUploadJob = null
        p2pVoice?.stop()
        if (room != null) {
            viewModelScope.launch {
                roomRepo.leaveRoom(room.code, room)
            }
        }
        _uiState.update {
            it.copy(
                groupRoom = null,
                groupOfflineFallback = false,
                groupError = null,
            )
        }
    }

    private fun startObservingGroupRoom(roomCode: String) {
        roomObserverJob?.cancel()
        lastSyncedEventSeq = -1L
        roomObserverJob = viewModelScope.launch {
            roomRepo.observeRoom(roomCode)
                .catch { error ->
                    if (error is CancellationException && error.cause == null) throw error
                    // Seamless offline resilience: never freeze or crash the audio experience!
                    _uiState.update { it.copy(groupOfflineFallback = true) }
                }
                .collect { room ->
                    if (room == null) {
                        if (_uiState.value.inExperience) {
                            _uiState.update { it.copy(groupOfflineFallback = true) }
                        } else {
                            _uiState.update { it.copy(groupRoom = null) }
                        }
                        return@collect
                    }

                    val myUid = _uiState.value.currentUid ?: ""
                    roomGraph = buildCalibratedRoomGraph(room.roomNames)
                    _uiState.update {
                        it.copy(
                            groupRoom = room,
                            groupOfflineFallback = false,
                            calibratedRoomNames = room.roomNames,
                            intensity = room.parsedIntensity,
                        )
                    }

                    // Update direct LAN P2P peer addresses (strictly local network, never server!)
                    val peerIps = room.memberData
                        .filter { (uid, m) -> uid != myUid && m.peerLanIp.isNotBlank() }
                        .mapValues { it.value.peerLanIp }
                    p2pVoice?.updatePeers(peerIps)

                    // Update spatial panning + wall occlusion for every friend's voice
                    val myPos = headTracker.currentPosition()
                    val myRoom = _uiState.value.currentRoom
                    room.memberData.forEach { (uid, m) ->
                        if (uid != myUid) {
                            val (dist, az) = PresenceBrain.relativeSpatialVector(
                                listenerX = myPos.first,
                                listenerY = myPos.second,
                                otherX = m.posX.toFloat(),
                                otherY = m.posY.toFloat(),
                            )
                            val differentRoom = m.roomName != myRoom
                            audioEngine.updatePeerStreamMetadata(
                                peerUid = uid,
                                worldAzimuthDeg = az,
                                distanceMeters = if (differentRoom) dist + 2.8f else dist,
                                behindWall = differentRoom,
                            )
                        }
                    }

                    // Synchronized start trigger for ALL members in the same second!
                    if (room.status == "started" && !_uiState.value.inExperience && !_uiState.value.isEndingSoftly) {
                        beginExperienceInternal(isGroup = true, groupRoom = room)
                    }

                    // Non-host devices follow synchronized Presence events & adapt occlusion per room
                    if (_uiState.value.inExperience && room.hostUid != myUid) {
                        audioEngine.tension = room.presenceTension.toFloat()
                        if (room.presenceEventSeq > lastSyncedEventSeq && room.parsedEventType != SpatialEventType.NONE) {
                            lastSyncedEventSeq = room.presenceEventSeq
                            val behindWall = room.presenceEventRoom != myRoom
                            val dist = if (behindWall) 6.5f else 2.2f
                            audioEngine.presenceDistanceMeters = dist
                            torchController.presenceProximity = (1f - (dist / 9f).coerceIn(0f, 1f))
                            audioEngine.triggerEvent(
                                SpatialSoundEvent(
                                    type = room.parsedEventType,
                                    worldAzimuthDeg = room.presenceEventAzimuth.toFloat(),
                                    distanceMeters = dist,
                                    behindWall = behindWall,
                                    intensity = (0.55f + room.presenceTension.toFloat() * 0.4f).coerceIn(0.35f, 1f),
                                    sourceRoom = room.presenceEventRoom,
                                )
                            )
                        }
                    }
                }
        }
    }

    // ---- EXPERIENCE LIFECYCLE ----

    fun beginSoloExperience() {
        val state = _uiState.value
        if (!state.systemStatus.headphonesConnected) {
            _uiState.update { it.copy(lastNotice = "Fone de ouvido obrigatório. Coloque os fones e apague a luz.") }
            return
        }
        beginExperienceInternal(isGroup = false, groupRoom = null)
    }

    private fun beginExperienceInternal(isGroup: Boolean, groupRoom: GroupRoom?) {
        stopEchoTest()
        val state = _uiState.value
        val activeRooms = buildCalibratedRoomGraph(groupRoom?.roomNames ?: state.calibratedRoomNames)
        roomGraph = activeRooms
        val startRoom = groupRoom?.roomNames?.firstOrNull() ?: state.startingRoom
        val roomNode = activeRooms.firstOrNull { it.name == startRoom } ?: activeRooms.first()

        headTracker.resetOrigin(roomNode.anchorX, roomNode.anchorY)
        latestPosX = roomNode.anchorX
        latestPosY = roomNode.anchorY
        lastEnvTransitionX = roomNode.anchorX
        lastEnvTransitionY = roomNode.anchorY
        latestStepRate = 0f

        brain = PresenceBrain(
            rooms = activeRooms,
            intensity = groupRoom?.parsedIntensity ?: state.intensity,
            initialMemory = state.sessionMemory,
            isLateNight = state.systemStatus.isLateNight,
        )

        audioEngine.setEchoTestMode(false)
        audioEngine.intensityLevel = groupRoom?.parsedIntensity ?: state.intensity
        audioEngine.isLateNight = state.systemStatus.isLateNight
        audioEngine.start(enableMic = state.micPermissionGranted, echoTestOnly = false)

        if (isGroup && groupRoom != null && state.currentUid != null) {
            val ip = p2pVoice?.start(groupRoom.code, state.currentUid) ?: ""
            _uiState.update { it.copy(localLanIp = ip) }
        }

        _uiState.update {
            it.copy(
                screen = AppScreen.EXPERIENCE,
                experienceMode = if (isGroup) ExperienceMode.GROUP else ExperienceMode.SOLO,
                currentRoom = roomNode.name,
                inExperience = true,
                isEndingSoftly = false,
                lastNotice = null,
            )
        }

        startPresenceLoop(isGroup = isGroup, roomCode = groupRoom?.code)
        if (isGroup && groupRoom != null) {
            startGroupSyncLoop(groupRoom.code)
        }
    }

    private fun startPresenceLoop(isGroup: Boolean, roomCode: String?) {
        engineLoopJob?.cancel()
        engineLoopJob = viewModelScope.launch {
            while (isActive && _uiState.value.inExperience && !_uiState.value.isEndingSoftly) {
                delay(450L)
                val currentBrain = brain ?: continue
                val state = _uiState.value
                val activeRoom = state.groupRoom
                val isOffline = state.groupOfflineFallback
                val myUid = state.currentUid ?: ""
                val isHostOrLocal = !isGroup || isOffline || activeRoom == null || activeRoom.hostUid == myUid

                if (isHostOrLocal) {
                    val out = if (isGroup && !isOffline && activeRoom != null && activeRoom.memberData.isNotEmpty()) {
                        currentBrain.tickGroupHost(dtSec = 0.45f, members = activeRoom.memberData)
                    } else {
                        currentBrain.tickSolo(
                            dtSec = 0.45f,
                            userRoom = state.currentRoom,
                            voiceActivity = latestVoiceActivity,
                            stepRate = latestStepRate,
                            torchOn = torchController.isRequestedOn,
                        )
                    }

                    audioEngine.tension = out.tension
                    audioEngine.presenceDistanceMeters = out.distanceMeters
                    audioEngine.presenceAzimuthDeg = out.azimuthDeg
                    torchController.presenceProximity = (1f - (out.distanceMeters / 9f).coerceIn(0f, 1f))

                    out.emittedEvent?.let { ev ->
                        val localEv = ev.copy(behindWall = ev.sourceRoom != state.currentRoom)
                        audioEngine.triggerEvent(localEv)

                        if (isGroup && !isOffline && roomCode != null && activeRoom?.hostUid == myUid) {
                            localEventSeq++
                            launch {
                                roomRepo.publishPresenceTick(
                                    roomCode = roomCode,
                                    presenceRoom = out.roomName,
                                    presenceMode = out.mode,
                                    tension = out.tension,
                                    targetUid = out.targetUid,
                                    eventType = ev.type,
                                    eventSeq = localEventSeq,
                                    azimuthDeg = ev.worldAzimuthDeg,
                                    eventRoom = ev.sourceRoom,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private fun startGroupSyncLoop(roomCode: String) {
        syncUploadJob?.cancel()
        syncUploadJob = viewModelScope.launch {
            while (isActive && _uiState.value.inExperience && !_uiState.value.isEndingSoftly) {
                delay(1200L)
                val state = _uiState.value
                val roomNode = roomGraph.firstOrNull { it.name == state.currentRoom }
                val member = MemberState(
                    alias = state.userAlias.ifBlank { "Ouvinte" },
                    roomName = state.currentRoom,
                    roomIndex = roomNode?.index ?: 0,
                    posX = latestPosX.toDouble(),
                    posY = latestPosY.toDouble(),
                    voiceLevel = latestVoiceRms.toDouble(),
                    stepRate = latestStepRate.toDouble(),
                    torchOn = torchController.isRequestedOn,
                    peerLanIp = state.localLanIp,
                    peerPort = DEFAULT_P2P_PORT,
                )
                roomRepo.updateMyMemberState(roomCode, member)
            }
        }
    }

    private fun updateRoomFromMovement(x: Float, y: Float) {
        if (!_uiState.value.inExperience || roomGraph.isEmpty()) return
        val closest = roomGraph.minByOrNull { hypot(it.anchorX - x, it.anchorY - y) } ?: return
        val movedDist = hypot(x - lastEnvTransitionX, y - lastEnvTransitionY)
        val roomChanged = closest.name != _uiState.value.currentRoom
        if (roomChanged || movedDist >= 4.5f) {
            lastEnvTransitionX = x
            lastEnvTransitionY = y
            // Push previous real environment acoustics behind listener (far & muffled) as new place takes over!
            audioEngine.notifyEnvironmentChanged()
            if (roomChanged) {
                _uiState.update { it.copy(currentRoom = closest.name) }
            }
        }
    }

    /** Smooth gentle ending: audio pulls away and fades down slowly over ~4.6s (no harsh cut). */
    fun requestSmoothExit() {
        if (_uiState.value.isEndingSoftly) return
        _uiState.update { it.copy(isEndingSoftly = true) }
        engineLoopJob?.cancel()
        syncUploadJob?.cancel()
        persistSessionMemory()
        audioEngine.startSmoothFadeOut(durationSec = 4.6f) {
            torchController.forceOffImmediate()
            p2pVoice?.stop()
            _uiState.update {
                it.copy(
                    inExperience = false,
                    isEndingSoftly = false,
                    screen = AppScreen.HOME,
                    torchRequestedOn = false,
                    torchVisuallyLit = false,
                )
            }
        }
    }

    /** 3-second emergency hold: instant audio kill, torch off, restore screen & return home immediately. */
    fun emergencyStop(notice: String? = null) {
        engineLoopJob?.cancel()
        syncUploadJob?.cancel()
        audioEngine.stopImmediate()
        torchController.forceOffImmediate()
        p2pVoice?.stop()
        persistSessionMemory()
        _uiState.update {
            it.copy(
                inExperience = false,
                isEndingSoftly = false,
                screen = AppScreen.HOME,
                torchRequestedOn = false,
                torchVisuallyLit = false,
                lastNotice = notice,
            )
        }
    }

    private fun persistSessionMemory() {
        val currentBrain = brain ?: return
        val visited = currentBrain.sessionVisitedRooms()
        val hiding = currentBrain.sessionHidingRooms()
        viewModelScope.launch {
            memoryStore.recordSessionFinished(visited, hiding)
        }
    }

    override fun onCleared() {
        super.onCleared()
        engineLoopJob?.cancel()
        syncUploadJob?.cancel()
        roomObserverJob?.cancel()
        audioEngine.stopImmediate()
        torchController.forceOffImmediate()
        p2pVoice?.stop()
        headTracker.stop()
        systemMonitor.stop()
    }
}
