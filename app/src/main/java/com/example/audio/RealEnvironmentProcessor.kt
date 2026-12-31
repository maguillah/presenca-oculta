package com.example.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Snapshot of the acoustic character of whatever real environment the user is currently in
 * (bedroom, living room, backyard, street, office — zero hardcoded locations).
 */
data class EnvironmentAcousticProfile(
    val noiseFloorRms: Float = 0.012f,
    val brightness: Float = 0.42f,    // 0 = dark/muffled, 1 = crisp/airy/outdoor
    val openness: Float = 0.35f,      // 0 = tight small room, 1 = open outdoor/large space
    val reverbDecay: Float = 0.46f,   // natural echo tail matching the real place
    val spectralTilt: Float = 0.48f,  // low-pass warmth applied to voice & Presence events
    val isQuietSpace: Boolean = true,
)

/**
 * Analyzes live microphone samples strictly in RAM to derive the real acoustic signature
 * of the user's current surroundings. Also maintains:
 * 1) A volatile 3D ambient reflection mirror (re-projects real room noises into 3D space with eerie echo).
 * 2) A fading trailing bed of the previous environment ("o que ficou para trás fica longe e abafado").
 *
 * PRIVACY: All buffers exist only in volatile RAM and are wiped on stop(). Nothing is ever saved or uploaded.
 */
class RealEnvironmentProcessor(
    private val sampleRate: Int,
) {
    private val rng = Random(System.nanoTime())

    // 4-second live circular ambient buffer in volatile RAM
    private val ringSize = sampleRate * 4
    private val ambientRing = FloatArray(ringSize)
    private var ringWrite = 0

    // Ghostly 3D echo reflections replaying real captured sounds from around the listener
    private class AmbientEchoTap(
        var readIdx: Int,
        var remainingSamples: Int,
        val totalSamples: Int,
        val worldAzimuthDeg: Float,
        val distanceMeters: Float,
        val gain: Float,
    ) {
        var lpL = 0f
        var lpR = 0f
        var rearLp = 0f
        val itdBuf = FloatArray(16)
        var itdWrite = 0
    }

    private val echoTaps = ArrayList<AmbientEchoTap>(6)
    private val maxTaps = 6

    // Trailing muffled snapshot of the environment left behind when moving somewhere new
    private val trailSize = sampleRate * 3
    private val trailBuffer = FloatArray(trailSize)
    @Volatile private var trailActive = false
    private var trailRead = 0
    private var trailRemaining = 0
    private var trailTotal = 1
    private var trailBehindAzimuth = 180f
    private var trailLpL = 0f
    private var trailLpR = 0f

    // Adaptive acoustic tracking estimators
    private var envRmsAccum = 0.0
    private var envSampleCount = 0
    private var prevSample = 0f
    private var zcrCount = 0
    private var lastTransientTimeMs = 0L
    private var smoothedFloor = 0.010f
    private var smoothedBrightness = 0.42f
    private var smoothedOpenness = 0.35f
    private var decayTimerSamples = 0
    private var peakAfterTransient = 0f
    private var tailSamplesAccum = 0f

    // Real-time stereo diffuser for the live ambient bed
    private var bedLpL = 0f
    private var bedLpR = 0f
    private var bedDelayBuf = FloatArray((sampleRate * 0.018f).toInt().coerceAtLeast(128))
    private var bedDelayIdx = 0

    @Volatile var profile: EnvironmentAcousticProfile = EnvironmentAcousticProfile()
        private set

    /**
     * Captures a new real-time sample from the microphone, updates the acoustic profile,
     * and occasionally spawns a ghostly 3D echo of a real sound from the environment.
     */
    fun ingestSample(sample: Float, listenerYawDeg: Float, presenceAzimuthDeg: Float, tension: Float) {
        ambientRing[ringWrite] = sample
        val currentPos = ringWrite
        ringWrite = (ringWrite + 1) % ringSize

        // Track energy & zero-crossing rate (spectral brightness indicator)
        val absS = abs(sample)
        envRmsAccum += (sample * sample).toDouble()
        envSampleCount++
        if ((sample >= 0f && prevSample < 0f) || (sample < 0f && prevSample >= 0f)) {
            zcrCount++
        }
        prevSample = sample

        // Track natural reverberation tail after a real-world transient sound
        if (decayTimerSamples > 0) {
            tailSamplesAccum += absS
            decayTimerSamples--
            if (decayTimerSamples == 0 && peakAfterTransient > 0.02f) {
                val tailRatio = (tailSamplesAccum / (sampleRate * 0.25f) / peakAfterTransient).coerceIn(0.05f, 1.0f)
                val inferredOpenness = (tailRatio * 0.55f + smoothedBrightness * 0.45f).coerceIn(0.08f, 0.96f)
                smoothedOpenness = smoothedOpenness * 0.82f + inferredOpenness * 0.18f
                rebuildProfile()
            }
        }

        // Update noise-floor & spectral tilt roughly every 100ms
        val windowSize = sampleRate / 10
        if (envSampleCount >= windowSize) {
            val rms = sqrt(envRmsAccum / envSampleCount).toFloat().coerceIn(0f, 1f)
            val zcr = (zcrCount.toFloat() / envSampleCount.toFloat()).coerceIn(0f, 1f)
            // Brightness rises when high-frequency content (air, breeze, street, rustle) dominates
            val normBrightness = (zcr / 0.34f).coerceIn(0.08f, 0.98f)
            smoothedBrightness = smoothedBrightness * 0.86f + normBrightness * 0.14f

            // Slowly follow steady ambient baseline while letting sudden real noises trigger echoes
            val floorRate = if (rms < smoothedFloor) 0.16f else 0.03f
            smoothedFloor = (smoothedFloor * (1f - floorRate) + rms * floorRate).coerceIn(0.002f, 0.22f)
            rebuildProfile()

            // Detect real-world sound event (creak, door, fan shift, car, breeze, tap) above room baseline
            val nowMs = System.currentTimeMillis()
            val transientThreshold = (smoothedFloor * 2.6f).coerceAtLeast(0.024f)
            if (rms > transientThreshold && nowMs - lastTransientTimeMs > 1800L) {
                lastTransientTimeMs = nowMs
                peakAfterTransient = rms
                tailSamplesAccum = 0f
                decayTimerSamples = (sampleRate * 0.25f).toInt()
                spawnRealAmbientEcho(currentPos, listenerYawDeg, presenceAzimuthDeg, tension)
            }

            envRmsAccum = 0.0
            envSampleCount = 0
            zcrCount = 0
        }
    }

    /**
     * Re-injects the user's real surroundings softly into the 3D soundscape, plus any active
     * ghostly 3D echoes of recent real noises, plus the fading previous-environment trail.
     */
    fun renderSample(
        liveMicSample: Float,
        headYawDeg: Float,
        outPair: FloatArray,
        reverbSendOut: FloatArray,
    ) {
        val prof = profile

        // 1. Live real-environment bed (subtle stereo decorrelation so your real space wraps around you)
        val delayed = bedDelayBuf[bedDelayIdx]
        bedDelayBuf[bedDelayIdx] = liveMicSample
        bedDelayIdx = (bedDelayIdx + 1) % bedDelayBuf.size

        val bedAlpha = (0.28f + prof.spectralTilt * 0.42f).coerceIn(0.22f, 0.78f)
        bedLpL += bedAlpha * (liveMicSample - bedLpL)
        bedLpR += bedAlpha * (delayed - bedLpR)

        val bedGain = if (prof.isQuietSpace) 0.26f else 0.19f
        var mixL = bedLpL * bedGain
        var mixR = bedLpR * bedGain
        var revSend = ((bedLpL + bedLpR) * 0.5f) * bedGain * (0.35f + prof.openness * 0.35f)

        // 2. Ghostly 3D echoes replaying real noises captured in the current environment
        synchronized(echoTaps) {
            var i = echoTaps.size - 1
            while (i >= 0) {
                val tap = echoTaps[i]
                val s = ambientRing[tap.readIdx]
                tap.readIdx = (tap.readIdx + 1) % ringSize

                val progress = 1f - (tap.remainingSamples.toFloat() / tap.totalSamples.toFloat())
                val env = sin(progress * PI.toFloat()).coerceAtLeast(0f)
                val raw = s * env * tap.gain

                // Spatialize tap with head-tracking + rear darkening
                var relDeg = (tap.worldAzimuthDeg - headYawDeg) % 360f
                if (relDeg > 180f) relDeg -= 360f
                if (relDeg < -180f) relDeg += 360f
                val relRad = relDeg * (PI.toFloat() / 180f)

                val backFactor = ((1f - cos(relRad)) * 0.5f).coerceIn(0f, 1f)
                tap.rearLp += (1f - backFactor * 0.62f) * (raw - tap.rearLp)

                val d = tap.distanceMeters.coerceAtLeast(0.8f)
                val atten = (1.15f / (1f + 0.36f * d)).coerceIn(0.10f, 0.90f)
                val panSin = sin(relRad)
                val panAngle = (panSin + 1f) * 0.25f * PI.toFloat()

                tap.itdBuf[tap.itdWrite] = tap.rearLp
                val delay = (abs(panSin) * sampleRate * 0.00062f).toInt().coerceIn(0, tap.itdBuf.size - 2)
                val delayedTap = tap.itdBuf[(tap.itdWrite - delay + tap.itdBuf.size) % tap.itdBuf.size]
                tap.itdWrite = (tap.itdWrite + 1) % tap.itdBuf.size

                var sL = (if (panSin > 0f) delayedTap else tap.rearLp) * cos(panAngle) * atten
                var sR = (if (panSin < 0f) delayedTap else tap.rearLp) * sin(panAngle) * atten

                // Soft eerie tone filtering matching current space
                val toneAlpha = (0.24f + prof.spectralTilt * 0.30f).coerceIn(0.18f, 0.62f)
                tap.lpL += toneAlpha * (sL - tap.lpL)
                tap.lpR += toneAlpha * (sR - tap.lpR)

                mixL += tap.lpL
                mixR += tap.lpR
                revSend += (tap.lpL + tap.lpR) * 0.5f * (0.48f + prof.openness * 0.32f)

                tap.remainingSamples--
                if (tap.remainingSamples <= 0) {
                    echoTaps.removeAt(i)
                }
                i--
            }
        }

        // 3. Fading muffled previous-environment trail ("o que ficou para trás fica longe e abafado")
        if (trailActive && trailRemaining > 0) {
            val prev = trailBuffer[trailRead]
            trailRead = (trailRead + 1) % trailSize
            val ratio = (trailRemaining.toFloat() / trailTotal.toFloat()).coerceIn(0f, 1f)
            // Gets progressively darker and quieter as the user walks further into the new place
            val muffleAlpha = (0.04f + ratio * 0.14f).coerceIn(0.04f, 0.18f)

            var relDeg = (trailBehindAzimuth - headYawDeg) % 360f
            if (relDeg > 180f) relDeg -= 360f
            if (relDeg < -180f) relDeg += 360f
            val relRad = relDeg * (PI.toFloat() / 180f)
            val panAngle = (sin(relRad) + 1f) * 0.25f * PI.toFloat()
            val fade = ratio * ratio * 0.44f

            trailLpL += muffleAlpha * (prev - trailLpL)
            trailLpR += muffleAlpha * (prev - trailLpR)

            mixL += trailLpL * cos(panAngle) * fade
            mixR += trailLpR * sin(panAngle) * fade
            revSend += (trailLpL + trailLpR) * 0.5f * fade * 0.72f

            trailRemaining--
            if (trailRemaining <= 0) {
                trailActive = false
            }
        }

        outPair[0] = mixL
        outPair[1] = mixR
        reverbSendOut[0] = revSend
    }

    /**
     * Triggered when the user moves from one environment to another (e.g. quarto → sala → quintal → rua).
     * Snapshots the recent real acoustics of the place left behind, pushes it far behind the user
     * muffled through distance, and resets estimators so the new real environment immediately becomes the base.
     */
    fun triggerEnvironmentTransition(departureYawDeg: Float) {
        val copyLen = trailSize.coerceAtMost(ringSize)
        var srcIdx = (ringWrite - copyLen + ringSize) % ringSize
        for (i in 0 until copyLen) {
            trailBuffer[i] = ambientRing[srcIdx]
            srcIdx = (srcIdx + 1) % ringSize
        }
        trailRead = 0
        trailTotal = (sampleRate * 6.5f).toInt().coerceAtLeast(1)
        trailRemaining = trailTotal
        trailBehindAzimuth = (departureYawDeg + 180f) % 360f
        trailActive = true

        // Nudge estimators faster toward the new real place
        smoothedFloor = (smoothedFloor * 0.65f + 0.01f * 0.35f).coerceIn(0.002f, 0.22f)
        decayTimerSamples = 0
        rebuildProfile()
    }

    /** Manually triggers a single ghostly replay of the last ~1.4s of real sound around the user. */
    fun triggerEchoFromRecentAmbient(listenerYawDeg: Float, azimuthDeg: Float, distanceMeters: Float, intensity: Float) {
        if (smoothedFloor < 0.003f) return
        val lookback = (sampleRate * 1.4f).toInt().coerceAtMost(ringSize - 64)
        val startIdx = (ringWrite - lookback + ringSize) % ringSize
        val dur = (sampleRate * (0.9f + rng.nextFloat() * 0.9f)).toInt().coerceAtLeast(1000)
        synchronized(echoTaps) {
            if (echoTaps.size >= maxTaps) echoTaps.removeAt(0)
            echoTaps.add(
                AmbientEchoTap(
                    readIdx = startIdx,
                    remainingSamples = dur,
                    totalSamples = dur,
                    worldAzimuthDeg = azimuthDeg,
                    distanceMeters = distanceMeters.coerceAtLeast(1.2f),
                    gain = (0.34f + intensity * 0.36f).coerceIn(0.25f, 0.72f),
                )
            )
        }
    }

    fun clear() {
        ambientRing.fill(0f)
        trailBuffer.fill(0f)
        bedDelayBuf.fill(0f)
        synchronized(echoTaps) { echoTaps.clear() }
        trailActive = false
        trailRemaining = 0
        ringWrite = 0
        bedLpL = 0f
        bedLpR = 0f
        trailLpL = 0f
        trailLpR = 0f
        prevSample = 0f
        envRmsAccum = 0.0
        envSampleCount = 0
        zcrCount = 0
    }

    private fun spawnRealAmbientEcho(
        currentPos: Int,
        listenerYawDeg: Float,
        presenceAzimuthDeg: Float,
        tension: Float,
    ) {
        // Replay the real sound delayed ~0.5–1.3s from behind or near the Presence's position
        val lookback = (sampleRate * (0.45f + rng.nextFloat() * 0.85f)).toInt().coerceAtMost(ringSize - 64)
        val startIdx = (currentPos - lookback + ringSize) % ringSize
        val dur = (sampleRate * (0.85f + rng.nextFloat() * 0.95f)).toInt().coerceAtLeast(1000)
        val az = if (rng.nextFloat() < 0.6f) {
            (presenceAzimuthDeg + (rng.nextFloat() * 50f - 25f) + 360f) % 360f
        } else {
            (listenerYawDeg + 140f + rng.nextFloat() * 80f) % 360f
        }
        val dist = 1.9f + rng.nextFloat() * 4.5f
        synchronized(echoTaps) {
            if (echoTaps.size >= maxTaps) echoTaps.removeAt(0)
            echoTaps.add(
                AmbientEchoTap(
                    readIdx = startIdx,
                    remainingSamples = dur,
                    totalSamples = dur,
                    worldAzimuthDeg = az,
                    distanceMeters = dist,
                    gain = (0.36f + tension * 0.34f).coerceIn(0.28f, 0.72f),
                )
            )
        }
    }

    private fun rebuildProfile() {
        val reverbDecay = (0.34f + smoothedOpenness * 0.38f + (1f - smoothedBrightness) * 0.12f)
            .coerceIn(0.32f, 0.76f)
        val tilt = (0.28f + smoothedBrightness * 0.56f).coerceIn(0.25f, 0.88f)
        profile = EnvironmentAcousticProfile(
            noiseFloorRms = smoothedFloor,
            brightness = smoothedBrightness,
            openness = smoothedOpenness,
            reverbDecay = reverbDecay,
            spectralTilt = tilt,
            isQuietSpace = smoothedFloor < 0.028f,
        )
    }
}
