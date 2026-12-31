package com.example.engine

import com.example.model.CalibratedRoom
import com.example.model.IntensityLevel
import com.example.model.MemberState
import com.example.model.PresenceMode
import com.example.model.SessionMemory
import com.example.model.SpatialEventType
import com.example.model.SpatialSoundEvent
import com.example.model.VoiceActivity
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.random.Random

data class PresenceTickOutput(
    val roomName: String,
    val mode: PresenceMode,
    val tension: Float,
    val distanceMeters: Float,
    val azimuthDeg: Float,
    val targetUid: String,
    val emittedEvent: SpatialSoundEvent?,
)

/**
 * Stateful Presence intelligence with behavior, reaction rules, group isolation targeting,
 * and cross-session hiding-spot memory. Not random noises — every movement has acoustic cause & consequence.
 */
class PresenceBrain(
    private var rooms: List<CalibratedRoom>,
    private var intensity: IntensityLevel,
    private val initialMemory: SessionMemory,
    private val isLateNight: Boolean,
) {
    private val rng = Random(System.currentTimeMillis() xor initialMemory.totalSessions.toLong())

    var currentRoom: String = rooms.lastOrNull()?.name ?: "Corredor"
        private set
    var mode: PresenceMode = PresenceMode.ROAMING
        private set
    var tension: Float = if (isLateNight) 0.24f else 0.14f
        private set
    var distanceMeters: Float = 8.2f
        private set
    var worldAzimuthDeg: Float = rng.nextFloat() * 360f
        private set
    var targetUid: String = ""
        private set

    // Memory within the current session + prior sessions
    private val localRoomVisits = mutableMapOf<String, Int>()
    private val localHidingCounts = mutableMapOf<String, Int>()
    private var lastUserRoom: String = ""
    private var silenceStreakSec = 0f
    private var timeInSameRoomSec = 0f
    private var torchRetreatCooldownSec = 0f
    private var eventCooldownSec = 2.8f
    private var roamCooldownSec = 9.0f

    fun updateRooms(newRooms: List<CalibratedRoom>) {
        if (newRooms.isNotEmpty()) {
            rooms = newRooms
            if (rooms.none { it.name == currentRoom }) {
                currentRoom = rooms.first().name
            }
        }
    }

    fun setIntensity(level: IntensityLevel) {
        intensity = level
    }

    fun sessionVisitedRooms(): Map<String, Int> = localRoomVisits.toMap()
    fun sessionHidingRooms(): Map<String, Int> = localHidingCounts.toMap()

    fun tickSolo(
        dtSec: Float,
        userRoom: String,
        voiceActivity: VoiceActivity,
        stepRate: Float,
        torchOn: Boolean,
    ): PresenceTickOutput {
        recordUserBehavior(dtSec, userRoom, voiceActivity)

        val nightFactor = if (isLateNight) 1.25f else 1.0f
        val intensityFactor = intensity.tensionScale
        val inSameRoom = currentRoom == userRoom

        // 1. Reaction to flashlight (pushes back briefly, then reveals player's room & draws curiosity!)
        if (torchOn && inSameRoom && distanceMeters < 3.6f && torchRetreatCooldownSec <= 0f) {
            mode = PresenceMode.RETREATING
            distanceMeters = (distanceMeters + 3.4f).coerceAtMost(9.0f)
            tension = (tension - 0.10f).coerceAtLeast(0.18f)
            torchRetreatCooldownSec = 7.5f
            return emitAndBuild(
                userRoom = userRoom,
                type = SpatialEventType.LOW_THUD,
                target = "solo",
                distOverride = distanceMeters,
                intensityOverride = 0.72f,
            )
        }
        if (torchRetreatCooldownSec > 0f) torchRetreatCooldownSec -= dtSec

        // 2. Reaction to user's voice & steps
        when (voiceActivity) {
            VoiceActivity.LOUD -> {
                silenceStreakSec = 0f
                val wasHushed = mode != PresenceMode.APPROACHING
                mode = PresenceMode.APPROACHING
                currentRoom = userRoom
                tension = (tension + 0.24f * intensityFactor).coerceAtMost(1f)
                distanceMeters = (distanceMeters - 1.9f * dtSec).coerceAtLeast(intensity.minDistanceMeters)
                if (wasHushed) {
                    return emitAndBuild(userRoom, SpatialEventType.SILENCE_HUSH, "solo", distanceMeters, 0.85f)
                }
            }
            VoiceActivity.NORMAL -> {
                silenceStreakSec = 0f
                if (mode == PresenceMode.ROAMING || mode == PresenceMode.LISTENING) {
                    mode = PresenceMode.STALKING
                }
                tension = (tension + 0.06f * dtSec * intensityFactor * nightFactor).coerceAtMost(1f)
                distanceMeters = (distanceMeters - 0.55f * dtSec).coerceAtLeast(intensity.minDistanceMeters)
            }
            VoiceActivity.WHISPER -> {
                // Whispers intrigue the Presence — approaches slowly and eerily!
                silenceStreakSec = 0f
                mode = PresenceMode.LISTENING
                tension = (tension + 0.045f * dtSec * intensityFactor * nightFactor).coerceAtMost(1f)
                if (inSameRoom) {
                    distanceMeters = (distanceMeters - 0.38f * dtSec).coerceAtLeast(intensity.minDistanceMeters)
                }
            }
            VoiceActivity.SILENCE -> {
                silenceStreakSec += dtSec
                if (silenceStreakSec > 8f && !torchOn) {
                    // Staying still & silent causes the Presence to lose the trail!
                    tension = (tension - 0.025f * dtSec).coerceAtLeast(if (isLateNight) 0.18f else 0.10f)
                    distanceMeters = (distanceMeters + 0.35f * dtSec).coerceAtMost(9.8f)
                    if (silenceStreakSec > 13f && mode != PresenceMode.RETREATING) {
                        mode = PresenceMode.ROAMING
                    }
                }
            }
        }

        // Walking fast makes noise that draws the Presence
        if (stepRate > 1.2f) {
            tension = (tension + 0.05f * dtSec * intensityFactor).coerceAtMost(1f)
            if (!inSameRoom && rng.nextFloat() < 0.08f * dtSec * intensityFactor) {
                currentRoom = userRoom
                mode = PresenceMode.STALKING
            }
        }

        // Torch reveals location over time even when quiet
        if (torchOn && !inSameRoom && rng.nextFloat() < 0.09f * dtSec) {
            mode = PresenceMode.STALKING
            currentRoom = userRoom
            distanceMeters = (distanceMeters - 0.8f).coerceAtLeast(2.2f)
        }

        // Learned hiding-spot behavior: revisits rooms the user stayed silent in before!
        roamCooldownSec -= dtSec
        if (roamCooldownSec <= 0f) {
            roamCooldownSec = rng.nextFloat() * 7f + 7f / intensity.eventRateScale
            if (mode == PresenceMode.ROAMING) {
                val nextRoom = pickNextRoomUsingMemory(userRoom)
                currentRoom = nextRoom
                if (nextRoom == userRoom) {
                    mode = PresenceMode.STALKING
                    distanceMeters = rng.nextFloat() * 3.5f + 2.8f
                }
            } else if (mode == PresenceMode.RETREATING) {
                currentRoom = rooms.filter { it.name != userRoom }.randomOrNull(rng)?.name ?: currentRoom
                mode = PresenceMode.ROAMING
            }
        }

        // Smooth orbital stalking drift around the listener
        worldAzimuthDeg = ((worldAzimuthDeg + (rng.nextFloat() * 2f - 1f) * 16f * dtSec) % 360f + 360f) % 360f
        if (mode == PresenceMode.STALKING || mode == PresenceMode.APPROACHING) {
            val stepClose = (if (mode == PresenceMode.APPROACHING) 0.42f else 0.16f) * dtSec * intensityFactor
            distanceMeters = (distanceMeters - stepClose).coerceAtLeast(intensity.minDistanceMeters)
        }

        // Scheduled acoustic event emission based on mode, room, intensity, and late-night hour
        eventCooldownSec -= dtSec
        val emitted = if (eventCooldownSec <= 0f) {
            val minGap = (2.1f / (intensity.eventRateScale * nightFactor)).coerceAtLeast(1.1f)
            val maxGap = (6.8f / (intensity.eventRateScale * nightFactor)).coerceAtLeast(2.6f)
            eventCooldownSec = minGap + rng.nextFloat() * (maxGap - minGap)
            chooseContextualEvent(userRoom = userRoom, inSameRoom = currentRoom == userRoom)
        } else null

        return PresenceTickOutput(
            roomName = currentRoom,
            mode = mode,
            tension = tension,
            distanceMeters = distanceMeters,
            azimuthDeg = worldAzimuthDeg,
            targetUid = "solo",
            emittedEvent = emitted,
        )
    }

    /**
     * Group Host Brain: evaluates every player's room, noise, torch, and isolation from the group!
     * Prefers players who wandered off alone or made loud noises.
     */
    fun tickGroupHost(
        dtSec: Float,
        members: Map<String, MemberState>,
    ): PresenceTickOutput {
        if (members.isEmpty()) {
            return PresenceTickOutput(currentRoom, mode, tension, distanceMeters, worldAzimuthDeg, "", null)
        }

        // Score every member: loud voice + alone in room + torch on + fast steps = high attraction
        val roomPop = members.values.groupingBy { it.roomName }.eachCount()
        val scored = members.entries.map { (uid, state) ->
            val aloneBonus = if ((roomPop[state.roomName] ?: 1) == 1 && members.size > 1) 1.65f else 0.0f
            val voiceScore = (state.voiceLevel.toFloat() * 4.5f)
            val stepScore = (state.stepRate.toFloat() * 0.45f)
            val torchScore = if (state.torchOn) 1.1f else 0f
            val memBonus = if (initialMemory.mostFrequentHidingRoom == state.roomName) 0.55f else 0f
            uid to (aloneBonus + voiceScore + stepScore + torchScore + memBonus + rng.nextFloat() * 0.35f)
        }

        val chosen = scored.maxByOrNull { it.second }
        if (chosen != null) {
            targetUid = chosen.first
            val targetState = members[targetUid]!!
            val loudestVoice = members.values.maxOfOrNull { it.voiceLevel.toFloat() } ?: 0f

            val activity = when {
                loudestVoice > 0.14f -> VoiceActivity.LOUD
                loudestVoice > 0.055f -> VoiceActivity.NORMAL
                loudestVoice > 0.018f -> VoiceActivity.WHISPER
                else -> VoiceActivity.SILENCE
            }

            val tick = tickSolo(
                dtSec = dtSec,
                userRoom = targetState.roomName,
                voiceActivity = activity,
                stepRate = targetState.stepRate.toFloat(),
                torchOn = targetState.torchOn,
            )
            return tick.copy(targetUid = targetUid)
        }

        return PresenceTickOutput(currentRoom, mode, tension, distanceMeters, worldAzimuthDeg, targetUid, null)
    }

    private fun recordUserBehavior(dtSec: Float, userRoom: String, voice: VoiceActivity) {
        if (userRoom != lastUserRoom) {
            lastUserRoom = userRoom
            timeInSameRoomSec = 0f
            localRoomVisits[userRoom] = (localRoomVisits[userRoom] ?: 0) + 1
        } else {
            timeInSameRoomSec += dtSec
            if (timeInSameRoomSec > 18f && voice == VoiceActivity.SILENCE) {
                localHidingCounts[userRoom] = (localHidingCounts[userRoom] ?: 0) + 1
                timeInSameRoomSec = 0f // increment once every 18s of hiding quietly
            }
        }
    }

    private fun pickNextRoomUsingMemory(userRoom: String): String {
        val weighted = mutableListOf<String>()
        rooms.forEach { r ->
            val pastHide = initialMemory.hidingSpotCounts[r.name] ?: 0
            val curHide = localHidingCounts[r.name] ?: 0
            val weight = (1 + pastHide + curHide * 2 + if (r.name == userRoom) 1 else 0).coerceAtMost(8)
            repeat(weight) { weighted.add(r.name) }
        }
        return weighted.randomOrNull(rng) ?: userRoom
    }

    private fun chooseContextualEvent(userRoom: String, inSameRoom: Boolean): SpatialSoundEvent {
        val behindWall = !inSameRoom
        val roll = rng.nextFloat()
        val type = when {
            behindWall -> when {
                roll < 0.32f -> SpatialEventType.FOOTSTEP
                roll < 0.56f -> SpatialEventType.DOOR_CREAK
                roll < 0.74f -> SpatialEventType.LOW_THUD
                roll < 0.90f -> SpatialEventType.WOOD_CRACK
                else -> SpatialEventType.OBJECT_FALL
            }
            distanceMeters < 1.9f -> when {
                roll < 0.34f -> SpatialEventType.CLOSE_BREATH
                roll < 0.64f -> SpatialEventType.WHISPER
                roll < 0.84f -> SpatialEventType.HEAVY_STEP
                else -> SpatialEventType.WOOD_CRACK
            }
            else -> when {
                roll < 0.32f -> SpatialEventType.FOOTSTEP
                roll < 0.52f -> SpatialEventType.WOOD_CRACK
                roll < 0.70f -> SpatialEventType.DOOR_CREAK
                roll < 0.86f -> SpatialEventType.WHISPER
                else -> SpatialEventType.OBJECT_FALL
            }
        }

        // Occasionally place close whispers/breaths directly behind the listener's head!
        val eventAzimuth = if (type == SpatialEventType.CLOSE_BREATH || (type == SpatialEventType.WHISPER && distanceMeters < 2.2f)) {
            worldAzimuthDeg = ((150f + rng.nextFloat() * 60f) % 360f)
            worldAzimuthDeg
        } else {
            worldAzimuthDeg = ((worldAzimuthDeg + (rng.nextFloat() * 140f - 70f)) % 360f + 360f) % 360f
            worldAzimuthDeg
        }

        val eventDist = if (behindWall) (distanceMeters + 3.2f).coerceAtMost(12f) else distanceMeters
        val evIntensity = (0.55f + tension * 0.42f) * (if (isLateNight) 1.1f else 1.0f)

        return SpatialSoundEvent(
            type = type,
            worldAzimuthDeg = eventAzimuth,
            distanceMeters = eventDist,
            behindWall = behindWall,
            intensity = evIntensity.coerceIn(0.35f, 1.0f),
            sourceRoom = currentRoom,
        )
    }

    private fun emitAndBuild(
        userRoom: String,
        type: SpatialEventType,
        target: String,
        distOverride: Float,
        intensityOverride: Float,
    ): PresenceTickOutput {
        val event = SpatialSoundEvent(
            type = type,
            worldAzimuthDeg = worldAzimuthDeg,
            distanceMeters = distOverride,
            behindWall = currentRoom != userRoom,
            intensity = intensityOverride,
            sourceRoom = currentRoom,
        )
        return PresenceTickOutput(currentRoom, mode, tension, distOverride, worldAzimuthDeg, target, event)
    }

    companion object {
        /** Computes approximate distance (meters) and world azimuth between two players. */
        fun relativeSpatialVector(
            listenerX: Float,
            listenerY: Float,
            otherX: Float,
            otherY: Float,
        ): Pair<Float, Float> {
            val dx = otherX - listenerX
            val dy = otherY - listenerY
            val dist = hypot(dx, dy).coerceAtLeast(0.5f)
            val az = ((Math.toDegrees(atan2(dx.toDouble(), dy.toDouble())).toFloat()) % 360f + 360f) % 360f
            return dist to az
        }
    }
}
