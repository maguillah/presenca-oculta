package com.example.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.util.Log
import com.example.model.IntensityLevel
import com.example.model.SpatialEventType
import com.example.model.SpatialSoundEvent
import com.example.model.VoiceActivity
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh
import kotlin.random.Random

/**
 * Core real-time 3D spatial audio engine for Presença Oculta.
 * Builds the entire soundscape FROM the user's actual environment captured live via microphone:
 * - Zero fixed haunted house, cave, or fake wind loop!
 * - Real ambient noises echo eerily back in 3D space using volatile RAM-only buffers.
 * - Moving to a new place pushes the old environment behind the listener (far & muffled) while the new place takes over.
 * - Voice return echoes to match the real place where the listener is right now.
 */
class SpatialAudioEngine(
    private val sampleRate: Int = 16000,
    private val onLocalVoiceMetrics: (rms: Float, activity: VoiceActivity) -> Unit = { _, _ -> },
    private val onLocalMicPcmFrame: (FloatArray, Int) -> Unit = { _, _ -> },
) {
    private val running = AtomicBoolean(false)
    private val micEnabled = AtomicBoolean(false)
    private val fadingOut = AtomicBoolean(false)
    private val testEchoMode = AtomicBoolean(false)

    private var audioThread: Thread? = null
    private var micThread: Thread? = null

    private val activeVoices = CopyOnWriteArrayList<BinauralVoice>()
    private val peerStreams = ConcurrentHashMap<String, SpatialPeerVoiceStream>()
    private val reverb = EmptyRoomReverb(sampleRate)
    private val voiceReverb = EmptyRoomReverb(sampleRate)
    private val realEnvironment = RealEnvironmentProcessor(sampleRate)

    // Real-time parameters written by sensors & PresenceBrain
    @Volatile var headYawDeg: Float = 0f
    @Volatile var tension: Float = 0.15f
    @Volatile var presenceDistanceMeters: Float = 7.5f
    @Volatile var presenceAzimuthDeg: Float = 180f
    @Volatile var intensityLevel: IntensityLevel = IntensityLevel.MEDIUM
    @Volatile var isLateNight: Boolean = false
    @Volatile var torchBuzzLevel: Float = 0f
    @Volatile var torchOn: Boolean = false
    @Volatile var environmentHushUntilMs: Long = 0L

    // Real-time mic ring buffer for ultra-low-latency headphone return
    private val micRing = FloatArray(2048)
    @Volatile private var micWriteIdx = 0
    @Volatile private var micReadIdx = 0

    // Master envelope for gentle fade-in & fade-out
    @Volatile private var targetMasterGain: Float = 0f
    @Volatile private var currentMasterGain: Float = 0f
    @Volatile private var fadeRatePerSample: Float = 0.0001f

    // Physiological & sub-bass layers only (no artificial cave/wind bed!)
    private var heartPhase = 0f
    private var heartPulseSamples = 0
    private var subTremorPhase = 0f
    private var breathPhase = 0f
    private var breathLp = 0f
    private var buzzPhase = 0f
    private var voiceColorLp = 0f
    private var lastMicSample = 0f

    // Safe ear-protection ceiling (-1.5 dBFS soft-knee limiter)
    private val safetyCeiling = 0.84f

    fun start(enableMic: Boolean, echoTestOnly: Boolean = false) {
        if (running.get()) {
            testEchoMode.set(echoTestOnly)
            if (enableMic && !micEnabled.get()) startMicCapture()
            fadeTo(1.0f, 1.8f)
            return
        }
        testEchoMode.set(echoTestOnly)
        fadingOut.set(false)
        reverb.clear()
        voiceReverb.clear()
        realEnvironment.clear()
        activeVoices.clear()
        currentMasterGain = 0f
        fadeTo(1.0f, if (echoTestOnly) 0.4f else 2.8f)
        running.set(true)

        audioThread = Thread(::runAudioLoop, "PresencaAudio3D").apply {
            priority = Thread.MAX_PRIORITY
            start()
        }
        if (enableMic) {
            startMicCapture()
        }
    }

    fun startSmoothFadeOut(durationSec: Float = 4.6f, onComplete: () -> Unit = {}) {
        if (!running.get()) {
            onComplete()
            return
        }
        fadingOut.set(true)
        fadeTo(0f, durationSec.coerceAtLeast(0.8f))
        Thread {
            try {
                Thread.sleep((durationSec * 1000L).toLong() + 180L)
            } catch (_: InterruptedException) {
            }
            if (fadingOut.get()) {
                stopImmediate()
                onComplete()
            }
        }.start()
    }

    fun stopImmediate() {
        running.set(false)
        micEnabled.set(false)
        fadingOut.set(false)
        targetMasterGain = 0f
        currentMasterGain = 0f
        activeVoices.clear()
        peerStreams.clear()
        realEnvironment.clear()
        try {
            micThread?.join(180)
        } catch (_: InterruptedException) {
        }
        try {
            audioThread?.join(240)
        } catch (_: InterruptedException) {
        }
        micThread = null
        audioThread = null
    }

    fun setEchoTestMode(enabled: Boolean) {
        testEchoMode.set(enabled)
    }

    /** Called when user physically walks to a different environment (e.g., quarto → sala → quintal → rua). */
    fun notifyEnvironmentChanged() {
        realEnvironment.triggerEnvironmentTransition(headYawDeg)
    }

    fun currentEnvironmentProfile(): EnvironmentAcousticProfile = realEnvironment.profile

    fun triggerEvent(event: SpatialSoundEvent) {
        if (!running.get() || event.type == SpatialEventType.NONE) return
        if (event.type == SpatialEventType.SILENCE_HUSH) {
            environmentHushUntilMs = System.currentTimeMillis() + 2400L
        }
        val prof = realEnvironment.profile
        // Sometimes echo a real captured ambient sound directly from the Presence's direction!
        if (event.type == SpatialEventType.WOOD_CRACK || event.type == SpatialEventType.SILENCE_HUSH) {
            realEnvironment.triggerEchoFromRecentAmbient(
                listenerYawDeg = headYawDeg,
                azimuthDeg = event.worldAzimuthDeg,
                distanceMeters = event.distanceMeters,
                intensity = event.intensity,
            )
        }
        if (activeVoices.size > 14) {
            activeVoices.removeAt(0)
        }
        activeVoices.add(
            BinauralVoice(
                type = event.type,
                worldAzimuthDeg = event.worldAzimuthDeg,
                distanceMeters = event.distanceMeters,
                behindWall = event.behindWall,
                intensity = event.intensity.coerceIn(0.1f, 1.0f),
                sampleRate = sampleRate,
                roomBrightness = prof.brightness,
                roomOpenness = prof.openness,
            )
        )
    }

    fun triggerTorchClick(turnedOn: Boolean) {
        triggerEvent(
            SpatialSoundEvent(
                type = if (turnedOn) SpatialEventType.TORCH_CLICK_ON else SpatialEventType.TORCH_CLICK_OFF,
                worldAzimuthDeg = headYawDeg,
                distanceMeters = 0.45f,
                behindWall = false,
                intensity = 0.68f,
                sourceRoom = "local",
            )
        )
    }

    fun triggerSpatialTestPing(azimuthDeg: Float, distanceMeters: Float = 1.6f) {
        if (!running.get()) {
            start(enableMic = false, echoTestOnly = true)
        }
        triggerEvent(
            SpatialSoundEvent(
                type = SpatialEventType.WOOD_CRACK,
                worldAzimuthDeg = azimuthDeg,
                distanceMeters = distanceMeters,
                behindWall = false,
                intensity = 0.86f,
                sourceRoom = "teste",
            )
        )
        triggerEvent(
            SpatialSoundEvent(
                type = SpatialEventType.WHISPER,
                worldAzimuthDeg = azimuthDeg,
                distanceMeters = distanceMeters + 0.5f,
                behindWall = false,
                intensity = 0.62f,
                sourceRoom = "teste",
            )
        )
    }

    fun updatePeerStreamMetadata(
        peerUid: String,
        worldAzimuthDeg: Float,
        distanceMeters: Float,
        behindWall: Boolean,
    ) {
        val stream = peerStreams.getOrPut(peerUid) { SpatialPeerVoiceStream(sampleRate) }
        stream.worldAzimuthDeg = worldAzimuthDeg
        stream.distanceMeters = distanceMeters
        stream.behindWall = behindWall
    }

    fun pushPeerAudio(peerUid: String, pcmFloat: FloatArray, count: Int) {
        if (!running.get()) return
        val stream = peerStreams.getOrPut(peerUid) { SpatialPeerVoiceStream(sampleRate) }
        stream.pushSamples(pcmFloat, count)
    }

    fun removePeer(peerUid: String) {
        peerStreams.remove(peerUid)
    }

    private fun fadeTo(target: Float, durationSec: Float) {
        targetMasterGain = target.coerceIn(0f, 1f)
        val totalSamples = (durationSec * sampleRate).coerceAtLeast(100f)
        fadeRatePerSample = 1f / totalSamples
    }

    @SuppressLint("MissingPermission")
    private fun startMicCapture() {
        if (micEnabled.getAndSet(true)) return
        micThread = Thread({
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(1024)
            var record: AudioRecord? = null
            try {
                // UNPROCESSED or MIC captures the real room acoustics naturally without voice-chat noise suppression!
                record = AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2,
                )
                if (record.state != AudioRecord.STATE_INITIALIZED) {
                    Log.w(TAG, "AudioRecord failed to initialize")
                    micEnabled.set(false)
                    return@Thread
                }
                record.startRecording()
                val shortBuf = ShortArray(256) // 16ms chunks for minimal latency
                val floatBuf = FloatArray(256)
                var metricsAccum = 0
                var sqSum = 0.0
                var peakEnv = 0f

                while (running.get() && micEnabled.get()) {
                    val read = record.read(shortBuf, 0, shortBuf.size)
                    if (read > 0) {
                        var w = micWriteIdx
                        val yawNow = headYawDeg
                        val presAz = presenceAzimuthDeg
                        val tensNow = tension
                        val echoOnly = testEchoMode.get()
                        for (i in 0 until read) {
                            val s = shortBuf[i] / 32768f
                            floatBuf[i] = s
                            micRing[w] = s
                            w = (w + 1) % micRing.size
                            sqSum += s * s
                            if (!echoOnly) {
                                realEnvironment.ingestSample(s, yawNow, presAz, tensNow)
                            }
                        }
                        micWriteIdx = w
                        metricsAccum += read

                        // Forward frame to local LAN P2P voice sender in Group Mode
                        if (!echoOnly) {
                            onLocalMicPcmFrame(floatBuf, read)
                        }

                        // Emit voice activity metrics relative to the real environment's noise floor!
                        if (metricsAccum >= sampleRate / 10) {
                            val rms = sqrt(sqSum / metricsAccum).toFloat().coerceIn(0f, 1f)
                            val envFloor = realEnvironment.profile.noiseFloorRms
                            val aboveFloor = (rms - envFloor * 1.1f).coerceAtLeast(0f)
                            peakEnv = peakEnv * 0.55f + aboveFloor * 0.45f
                            val activity = when {
                                peakEnv > 0.12f -> VoiceActivity.LOUD
                                peakEnv > 0.048f -> VoiceActivity.NORMAL
                                peakEnv > 0.015f -> VoiceActivity.WHISPER
                                else -> VoiceActivity.SILENCE
                            }
                            onLocalVoiceMetrics(rms, activity)
                            metricsAccum = 0
                            sqSum = 0.0
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Mic capture ended: ${e.message}")
            } finally {
                try {
                    record?.stop()
                    record?.release()
                } catch (_: Exception) {
                }
                micEnabled.set(false)
            }
        }, "PresencaMicEnv").apply {
            priority = Thread.MAX_PRIORITY - 1
            start()
        }
    }

    private fun runAudioLoop() {
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(2048)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build()
            )
            .setBufferSizeInBytes(minBuf)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        val framesPerChunk = 256 // ~16ms latency
        val pcmOut = ShortArray(framesPerChunk * 2)
        val tmpPair = FloatArray(2)
        val tmpSend = FloatArray(1)
        val envPair = FloatArray(2)
        val envSend = FloatArray(1)
        val revOut = FloatArray(2)
        val voiceRevOut = FloatArray(2)
        val rng = Random(System.nanoTime())

        try {
            track.play()
            while (running.get()) {
                val now = System.currentTimeMillis()
                val isHushed = now < environmentHushUntilMs
                val echoOnly = testEchoMode.get()
                val curYaw = headYawDeg
                val curTension = tension.coerceIn(0f, 1f)
                val lateNightBoost = if (isLateNight) 1.24f else 1.0f
                val intensity = intensityLevel
                val proximity = (1f - (presenceDistanceMeters / 10f).coerceIn(0f, 1f))
                val hushFactor = if (isHushed) 0.14f else 1.0f
                val curTorchOn = torchOn
                val curBuzz = torchBuzzLevel
                val envProfile = realEnvironment.profile
                val revDecay = envProfile.reverbDecay
                val revDamp = (0.50f - envProfile.brightness * 0.28f).coerceIn(0.20f, 0.56f)

                for (i in 0 until framesPerChunk) {
                    if (currentMasterGain < targetMasterGain) {
                        currentMasterGain = (currentMasterGain + fadeRatePerSample).coerceAtMost(targetMasterGain)
                    } else if (currentMasterGain > targetMasterGain) {
                        currentMasterGain = (currentMasterGain - fadeRatePerSample).coerceAtLeast(targetMasterGain)
                    }

                    // Pull next live microphone sample (represents BOTH voice AND real surrounding environment)
                    val micR = micReadIdx
                    val micW = micWriteIdx
                    val micSample = if (micR != micW) {
                        val s = micRing[micR]
                        micReadIdx = (micR + 1) % micRing.size
                        lastMicSample = s
                        s
                    } else {
                        lastMicSample *= 0.985f
                        lastMicSample
                    }

                    var mixL = 0f
                    var mixR = 0f
                    var reverbBus = 0f

                    if (!echoOnly) {
                        // 1. REAL environment audio foundation + ghostly 3D ambient reflections + fading previous-place trail
                        realEnvironment.renderSample(micSample, curYaw, envPair, envSend)
                        mixL += envPair[0] * hushFactor
                        mixR += envPair[1] * hushFactor
                        reverbBus += envSend[0] * hushFactor

                        // 2. Heartbeat + synced ear-level sub-bass tremor (felt in the ear, never phone vibration!)
                        val bpm = 58f + curTension * 46f + proximity * 26f + (if (isLateNight) 6f else 0f)
                        val periodSamples = (sampleRate * 60f / bpm).toInt().coerceAtLeast(4000)
                        heartPulseSamples++
                        if (heartPulseSamples >= periodSamples) {
                            heartPulseSamples = 0
                            heartPhase = 0f
                        }
                        val beatT = heartPulseSamples.toFloat() / sampleRate.toFloat()
                        val lubEnv = exp(-beatT * 26f)
                        val dubDelay = (beatT - 0.18f).coerceAtLeast(0f)
                        val dubEnv = if (beatT > 0.18f) exp(-dubDelay * 32f) * 0.68f else 0f
                        heartPhase += (2f * PI.toFloat() * 52f) / sampleRate
                        val heartSample = sin(heartPhase) * (lubEnv + dubEnv) *
                            (0.10f + curTension * 0.16f + proximity * 0.18f) *
                            intensity.tremorScale * lateNightBoost

                        val tremorFreq = 35f + proximity * 11f
                        subTremorPhase += (2f * PI.toFloat() * tremorFreq) / sampleRate
                        val subPulse = 0.65f + 0.35f * sin(subTremorPhase * 0.08f)
                        val subTremor = sin(subTremorPhase) *
                            (proximity * proximity * 0.24f + curTension * 0.09f) *
                            intensity.tremorScale * subPulse * lateNightBoost

                        mixL += heartSample + subTremor
                        mixR += heartSample + subTremor

                        // 3. Subtle physiological breathing reacting to tension (shaped by real room tone)
                        val rawNoise = rng.nextFloat() * 2f - 1f
                        val breathRateHz = 0.20f + curTension * 0.16f + proximity * 0.08f
                        breathPhase += (2f * PI.toFloat() * breathRateHz) / sampleRate
                        val breathEnv = ((sin(breathPhase) + 1f) * 0.5f).let { it * it * it }
                        breathLp += (0.045f + envProfile.brightness * 0.04f) * (rawNoise - breathLp)
                        val breath = breathLp * breathEnv * (0.025f + curTension * 0.050f) * hushFactor
                        mixL += breath * 0.92f
                        mixR += breath * 0.92f
                    }

                    // 4. Dying flashlight electrical buzz when torch is ON
                    if (curTorchOn && curBuzz > 0.01f) {
                        buzzPhase += (2f * PI.toFloat() * 120f) / sampleRate
                        val hum = (sin(buzzPhase) * 0.65f + sin(buzzPhase * 3f) * 0.25f) * curBuzz * 0.09f
                        mixL += hum
                        mixR += hum
                    }

                    // 5. Active 3D Binaural Presence events adapted to the user's real place
                    var vIdx = activeVoices.size - 1
                    while (vIdx >= 0) {
                        val voice = activeVoices.getOrNull(vIdx)
                        if (voice != null) {
                            voice.renderSample(curYaw, tmpPair, tmpSend)
                            mixL += tmpPair[0]
                            mixR += tmpPair[1]
                            reverbBus += tmpSend[0]
                            if (voice.isFinished) {
                                activeVoices.removeAt(vIdx)
                            }
                        }
                        vIdx--
                    }

                    // 6. Friends' Real-Time P2P Voices (distance + head tracking + wall occlusion)
                    if (!echoOnly && peerStreams.isNotEmpty()) {
                        for (stream in peerStreams.values) {
                            stream.renderSample(curYaw, envProfile.openness, tmpPair, tmpSend)
                            mixL += tmpPair[0]
                            mixR += tmpPair[1]
                            reverbBus += tmpSend[0]
                        }
                    }

                    // 7. Adaptive reverb matching the real environment where the listener is right now
                    reverb.processStereo(reverbBus, revDecay, revDamp, revOut)
                    val wetMix = 0.28f + envProfile.openness * 0.34f
                    mixL += revOut[0] * wetMix
                    mixR += revOut[1] * wetMix

                    // 8. Real-time user voice return with mysterious echo matching the CURRENT real environment
                    val voiceFilterAlpha = (0.30f + envProfile.spectralTilt * 0.45f).coerceIn(0.28f, 0.78f)
                    voiceColorLp += voiceFilterAlpha * (micSample - voiceColorLp)
                    val shapedVoice = voiceColorLp * 0.80f + micSample * 0.20f
                    val voiceDecay = if (echoOnly) (revDecay + 0.18f).coerceAtMost(0.76f) else (revDecay + 0.14f).coerceAtMost(0.76f)
                    voiceReverb.processStereo(shapedVoice, voiceDecay, revDamp, voiceRevOut)
                    val dryGain = if (echoOnly) 0.56f else 0.34f
                    val wetGain = if (echoOnly) 0.58f else (0.34f + envProfile.openness * 0.24f)
                    mixL += shapedVoice * dryGain + voiceRevOut[0] * wetGain
                    mixR += shapedVoice * dryGain + voiceRevOut[1] * wetGain

                    // 9. Master envelope + Safety soft-knee limiter
                    val safeL = tanh((mixL * currentMasterGain).toDouble() * 1.15).toFloat() * safetyCeiling
                    val safeR = tanh((mixR * currentMasterGain).toDouble() * 1.15).toFloat() * safetyCeiling

                    pcmOut[i * 2] = (safeL.coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                    pcmOut[i * 2 + 1] = (safeR.coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                }

                track.write(pcmOut, 0, pcmOut.size)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Audio engine loop error", e)
        } finally {
            try {
                track.stop()
                track.release()
            } catch (_: Exception) {
            }
        }
    }

    private companion object {
        const val TAG = "SpatialAudioEngine"
    }
}
