package com.example.audio

import com.example.model.SpatialEventType
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.tanh
import kotlin.random.Random

/**
 * Location-agnostic procedural acoustic elements for Presença Oculta.
 * Every sound adapts its tone, crispness, and reverb tail to the live EnvironmentAcousticProfile
 * measured from the user's real surroundings (never a fixed haunted house or cave preset).
 */
class BinauralVoice(
    val type: SpatialEventType,
    val worldAzimuthDeg: Float,
    val distanceMeters: Float,
    val behindWall: Boolean,
    val intensity: Float,
    private val sampleRate: Int,
    private val roomBrightness: Float = 0.45f,
    private val roomOpenness: Float = 0.35f,
) {
    private val rng = Random(System.nanoTime())
    private val totalSamples: Int
    private var cursor = 0

    // State for resonant filters & envelopes
    private var lpL = 0f
    private var lpR = 0f
    private var hpPrev = 0f
    private var formant1 = 0f
    private var formant2 = 0f
    private var toneLp = 0f
    private var phase = 0f
    private var phase2 = 0f
    private var bounceCursor = 0
    private var nextBounceAt = 0

    // Short ITD circular delay line (max ~0.8ms)
    private val itdMax = (sampleRate * 0.0009f).toInt().coerceAtLeast(8)
    private val itdBuffer = FloatArray(itdMax + 2)
    private var itdWrite = 0

    // Subtle organic variation so no two events ever sound identical
    private val stepPitch = 0.80f + rng.nextFloat() * 0.38f + (roomBrightness - 0.5f) * 0.22f
    private val shiftBaseHz = 120f + rng.nextFloat() * 90f
    private val shiftDir = if (rng.nextBoolean()) 1f else -1f
    private val whisperSeed = rng.nextFloat() * 2f * PI.toFloat()

    // Wall / separation occlusion filter (sounds left behind in another area get muffled)
    private val wallAlpha: Float = if (behindWall) {
        val cutoff = 380f + rng.nextFloat() * 140f
        (1f - exp(-2f * PI.toFloat() * cutoff / sampleRate)).coerceIn(0.05f, 0.85f)
    } else 1f

    // Real-environment tonal color filter (blends synthetic Presence events into the user's actual room/outdoor air)
    private val envColorAlpha: Float = (0.28f + roomBrightness * 0.56f).coerceIn(0.24f, 0.88f)
    private var rearLp = 0f

    init {
        val durSec = when (type) {
            SpatialEventType.NONE -> 0.01f
            SpatialEventType.FOOTSTEP -> 0.22f + rng.nextFloat() * 0.09f
            SpatialEventType.HEAVY_STEP -> 0.38f + rng.nextFloat() * 0.14f
            SpatialEventType.DOOR_CREAK -> 0.95f + rng.nextFloat() * 0.70f   // subtle local hinge/friction shift
            SpatialEventType.WOOD_CRACK -> 0.16f + rng.nextFloat() * 0.12f   // subtle local surface tick/settle
            SpatialEventType.WHISPER -> 1.15f + rng.nextFloat() * 0.90f
            SpatialEventType.CLOSE_BREATH -> 1.35f + rng.nextFloat() * 0.70f
            SpatialEventType.OBJECT_FALL -> 0.95f + rng.nextFloat() * 0.45f  // subtle brush/shift/drop nearby
            SpatialEventType.LOW_THUD -> 0.58f + rng.nextFloat() * 0.26f
            SpatialEventType.SILENCE_HUSH -> 0.52f
            SpatialEventType.TORCH_CLICK_ON -> 0.08f
            SpatialEventType.TORCH_CLICK_OFF -> 0.07f
        }
        totalSamples = (durSec * sampleRate).toInt().coerceAtLeast(16)
        nextBounceAt = (0.14f * sampleRate).toInt()
    }

    val isFinished: Boolean
        get() = cursor >= totalSamples

    fun renderSample(
        headYawDeg: Float,
        outPair: FloatArray,
        reverbSendOut: FloatArray,
    ) {
        if (cursor >= totalSamples) {
            outPair[0] = 0f
            outPair[1] = 0f
            reverbSendOut[0] = 0f
            return
        }

        val t = cursor.toFloat() / sampleRate.toFloat()
        val progress = cursor.toFloat() / totalSamples.toFloat()
        val raw = synthesizeRaw(t, progress)
        cursor++

        // Tint raw sound with the real environment's acoustic brightness so it feels physically present there
        toneLp += envColorAlpha * (raw - toneLp)
        val envTinted = if (type == SpatialEventType.TORCH_CLICK_ON || type == SpatialEventType.TORCH_CLICK_OFF) {
            raw
        } else {
            toneLp
        }

        // Relative angle: 0° = ahead, +90° = right, -90° = left, ±180° = behind
        var relDeg = (worldAzimuthDeg - headYawDeg) % 360f
        if (relDeg > 180f) relDeg -= 360f
        if (relDeg < -180f) relDeg += 360f
        val relRad = relDeg * (PI.toFloat() / 180f)

        // Rear hemisphere darkening (pinna shadow so behind ≠ front)
        val backFactor = ((1f - cos(relRad)) * 0.5f).coerceIn(0f, 1f)
        val rearCutoffAlpha = 1f - backFactor * 0.68f
        rearLp += rearCutoffAlpha * (envTinted - rearLp)
        val shaped = rearLp * (1f - backFactor * 0.14f)

        // Distance attenuation (close = crisp/loud, far = softer + heavier reverb)
        val safeDist = distanceMeters.coerceAtLeast(0.28f)
        val atten = (1.35f / (1f + 0.38f * safeDist + 0.06f * safeDist * safeDist)).coerceIn(0.06f, 1.0f)

        val panSin = sin(relRad)
        val panAngle = (panSin + 1f) * 0.25f * PI.toFloat()
        val gainL = cos(panAngle) * atten * intensity
        val gainR = sin(panAngle) * atten * intensity

        // Interaural Time Difference (ITD)
        itdBuffer[itdWrite] = shaped
        val delaySamples = (abs(panSin) * sampleRate * 0.00065f).toInt().coerceIn(0, itdMax - 1)
        val delayedIdx = (itdWrite - delaySamples + itdBuffer.size) % itdBuffer.size
        val delayedSample = itdBuffer[delayedIdx]
        itdWrite = (itdWrite + 1) % itdBuffer.size

        var sL = (if (panSin > 0f) delayedSample else shaped) * gainL
        var sR = (if (panSin < 0f) delayedSample else shaped) * gainR

        // Wall / distance occlusion when sound comes from a different area than where the listener is
        if (behindWall) {
            lpL += wallAlpha * (sL - lpL)
            lpR += wallAlpha * (sR - lpR)
            sL = lpL * 0.80f
            sR = lpR * 0.80f
        }

        // Reverb send follows BOTH distance AND the real environment's openness (dry bedroom vs airy yard)
        val openScale = 0.65f + roomOpenness * 0.7f
        val reverbSend = ((0.14f + (safeDist / 12f).coerceIn(0f, 0.66f)) * openScale * (if (behindWall) 1.25f else 1f))
            .coerceIn(0.10f, 0.90f)
        outPair[0] = sL
        outPair[1] = sR
        reverbSendOut[0] = (sL + sR) * 0.5f * reverbSend
    }

    private fun synthesizeRaw(t: Float, progress: Float): Float {
        val noise = rng.nextFloat() * 2f - 1f
        return when (type) {
            SpatialEventType.NONE -> 0f
            SpatialEventType.FOOTSTEP -> {
                // Adapts from soft indoor heel-step to crisp open/ground crunch based on real environment openness
                val heelEnv = exp(-t * 28f * stepPitch.coerceAtLeast(0.6f))
                val scuffEnv = exp(-maxOf(0f, t - 0.025f) * (24f - roomOpenness * 10f))
                phase += (2f * PI.toFloat() * (68f * stepPitch.coerceAtLeast(0.6f) + 38f * heelEnv)) / sampleRate
                val thump = sin(phase) * heelEnv * (0.82f - roomOpenness * 0.30f)
                formant1 += (0.18f + roomBrightness * 0.24f) * (noise - formant1)
                val texture = (formant1 - hpPrev) * scuffEnv * (0.34f + roomOpenness * 0.42f)
                hpPrev = formant1
                (thump + texture) * (1f - progress * progress)
            }
            SpatialEventType.HEAVY_STEP -> {
                val heelEnv = exp(-t * 15f)
                val bodyEnv = exp(-t * 8f)
                phase += (2f * PI.toFloat() * (44f + 24f * heelEnv)) / sampleRate
                phase2 += (2f * PI.toFloat() * 94f) / sampleRate
                val body = sin(phase) * heelEnv * 0.92f + sin(phase2) * bodyEnv * 0.26f
                formant1 += (0.14f + roomOpenness * 0.18f) * (noise - formant1)
                (body + formant1 * exp(-t * 16f) * (0.28f + roomOpenness * 0.22f)).coerceIn(-1f, 1f)
            }
            SpatialEventType.DOOR_CREAK -> {
                // Subtle localized friction/shift sound scaled to the room — airy rustle outdoors, faint creak indoors
                val env = sin(progress * PI.toFloat()).let { it * it }
                if (roomOpenness > 0.68f) {
                    formant1 += (0.16f + 0.08f * sin(t * 6f)) * (noise - formant1)
                    formant1 * env * 0.55f
                } else {
                    val jitter = sin(t * 21f) * 12f + sin(t * 7.1f) * 14f
                    val pitchHz = shiftBaseHz + shiftDir * progress * 34f + jitter
                    phase += (2f * PI.toFloat() * pitchHz.coerceAtLeast(45f)) / sampleRate
                    val scrape = tanh((sin(phase) * 0.85f + sin(phase * 2.02f) * 0.45f) * 1.9f)
                    formant1 += 0.14f * (scrape - formant1)
                    (formant1 * 0.42f + noise * 0.03f) * env
                }
            }
            SpatialEventType.WOOD_CRACK -> {
                // Subtle localized surface settle/tap — neutral for bedroom, desk, wall, or outdoor ground
                val snap = exp(-t * (105f - roomOpenness * 35f)) * noise
                val bodyEnv = exp(-t * 30f)
                phase += (2f * PI.toFloat() * (125f + 190f * exp(-t * 42f))) / sampleRate
                val res = sin(phase) * bodyEnv * (0.48f - roomOpenness * 0.16f)
                (snap * 0.78f + res).coerceIn(-1f, 1f)
            }
            SpatialEventType.WHISPER -> {
                val env = sin(progress * PI.toFloat()) * (0.6f + 0.4f * sin(t * 9.5f + whisperSeed))
                formant1 += (0.14f + 0.06f * sin(t * 5.2f)) * (noise - formant1)
                formant2 += (0.40f + 0.14f * cos(t * 7.8f)) * (noise - formant2)
                (formant2 - formant1) * 1.72f * env.coerceAtLeast(0f) * 0.64f
            }
            SpatialEventType.CLOSE_BREATH -> {
                val env = if (progress < 0.42f) {
                    sin((progress / 0.42f) * PI.toFloat())
                } else {
                    sin(((progress - 0.42f) / 0.58f) * PI.toFloat()) * 0.82f
                }
                formant1 += 0.12f * (noise - formant1)
                val air = (formant1 - hpPrev) * 1.45f
                hpPrev = formant1 * 0.92f
                air * env.coerceAtLeast(0f) * 0.62f
            }
            SpatialEventType.OBJECT_FALL -> {
                // Soft localized movement/brush/shift nearby adapted to the real environment
                if (cursor == 1 || cursor == nextBounceAt) {
                    bounceCursor++
                    val spacing = (0.20f / (bounceCursor + 0.7f)) * sampleRate
                    nextBounceAt = cursor + spacing.toInt().coerceAtLeast(220)
                    phase = 0f
                }
                val bounceAmp = exp(-t * 3.8f)
                phase += (2f * PI.toFloat() * (165f + bounceCursor * 42f)) / sampleRate
                formant1 += (0.24f + roomBrightness * 0.22f) * (noise - formant1)
                val shift = (sin(phase) * 0.35f + formant1 * 0.62f) *
                    exp(-(cursor % nextBounceAt.coerceAtLeast(1)).toFloat() / (sampleRate * 0.045f))
                (shift * bounceAmp).coerceIn(-1f, 1f)
            }
            SpatialEventType.LOW_THUD -> {
                val env = exp(-t * 6.5f)
                phase += (2f * PI.toFloat() * (42f + 35f * exp(-t * 20f))) / sampleRate
                tanh(sin(phase) * 1.6f) * env * 0.88f
            }
            SpatialEventType.SILENCE_HUSH -> {
                val env = sin(progress * PI.toFloat())
                formant1 += 0.04f * (noise - formant1)
                formant1 * env * 0.30f
            }
            SpatialEventType.TORCH_CLICK_ON -> {
                val click1 = exp(-t * 240f) * noise * 0.9f
                val t2 = (t - 0.028f).coerceAtLeast(0f)
                val click2 = if (t > 0.028f) exp(-t2 * 300f) * (noise * 0.7f + sin(t2 * 4200f) * 0.35f) else 0f
                (click1 + click2).coerceIn(-1f, 1f)
            }
            SpatialEventType.TORCH_CLICK_OFF -> {
                val click = exp(-t * 260f) * (noise * 0.78f + sin(t * 2900f) * 0.25f)
                click.coerceIn(-1f, 1f)
            }
        }
    }
}

/**
 * Lightweight stereo ambient reverb whose decay and damping adapt continuously to the user's real place.
 */
class EmptyRoomReverb(sampleRate: Int) {
    private val scale = sampleRate / 16000f
    private val comb1 = FloatArray((479 * scale).toInt().coerceAtLeast(64))
    private val comb2 = FloatArray((631 * scale).toInt().coerceAtLeast(84))
    private val comb3 = FloatArray((887 * scale).toInt().coerceAtLeast(112))
    private val comb4 = FloatArray((1151 * scale).toInt().coerceAtLeast(148))
    private val ap1 = FloatArray((173 * scale).toInt().coerceAtLeast(32))
    private val ap2 = FloatArray((269 * scale).toInt().coerceAtLeast(48))

    private var i1 = 0
    private var i2 = 0
    private var i3 = 0
    private var i4 = 0
    private var ia1 = 0
    private var ia2 = 0

    private var damp1 = 0f
    private var damp2 = 0f
    private var damp3 = 0f
    private var damp4 = 0f

    fun processStereo(input: Float, decay: Float, damping: Float = 0.34f, outPair: FloatArray) {
        val d = decay.coerceIn(0.28f, 0.80f)
        val damp = damping.coerceIn(0.18f, 0.58f)

        val y1 = comb1[i1]
        damp1 = y1 * (1f - damp) + damp1 * damp
        comb1[i1] = input + damp1 * d
        i1 = (i1 + 1) % comb1.size

        val y2 = comb2[i2]
        damp2 = y2 * (1f - damp) + damp2 * damp
        comb2[i2] = input + damp2 * d
        i2 = (i2 + 1) % comb2.size

        val y3 = comb3[i3]
        damp3 = y3 * (1f - damp) + damp3 * damp
        comb3[i3] = input + damp3 * (d * 0.96f)
        i3 = (i3 + 1) % comb3.size

        val y4 = comb4[i4]
        damp4 = y4 * (1f - damp) + damp4 * damp
        comb4[i4] = input + damp4 * (d * 0.94f)
        i4 = (i4 + 1) % comb4.size

        val sumL = (y1 + y3) * 0.34f
        val sumR = (y2 + y4) * 0.34f

        val a1Buf = ap1[ia1]
        val outL = -0.5f * sumL + a1Buf
        ap1[ia1] = sumL + 0.5f * a1Buf
        ia1 = (ia1 + 1) % ap1.size

        val a2Buf = ap2[ia2]
        val outR = -0.5f * sumR + a2Buf
        ap2[ia2] = sumR + 0.5f * a2Buf
        ia2 = (ia2 + 1) % ap2.size

        outPair[0] = outL
        outPair[1] = outR
    }

    fun clear() {
        comb1.fill(0f)
        comb2.fill(0f)
        comb3.fill(0f)
        comb4.fill(0f)
        ap1.fill(0f)
        ap2.fill(0f)
        damp1 = 0f
        damp2 = 0f
        damp3 = 0f
        damp4 = 0f
    }
}

/**
 * Spatializes an incoming friend's real-time P2P voice stream matched to the listener's real acoustics.
 */
class SpatialPeerVoiceStream(
    private val sampleRate: Int,
) {
    private val ring = FloatArray(sampleRate / 2)
    @Volatile private var readIdx = 0
    @Volatile private var writeIdx = 0
    @Volatile var worldAzimuthDeg: Float = 0f
    @Volatile var distanceMeters: Float = 2f
    @Volatile var behindWall: Boolean = false

    private var wallLpL = 0f
    private var wallLpR = 0f
    private var rearLp = 0f
    private val itdMax = (sampleRate * 0.0008f).toInt().coerceAtLeast(8)
    private val itdBuffer = FloatArray(itdMax + 2)
    private var itdWrite = 0

    fun pushSamples(samples: FloatArray, count: Int) {
        var w = writeIdx
        for (i in 0 until count) {
            ring[w] = samples[i]
            w = (w + 1) % ring.size
        }
        writeIdx = w
    }

    fun renderSample(headYawDeg: Float, roomOpenness: Float, outPair: FloatArray, reverbSendOut: FloatArray) {
        val r = readIdx
        val w = writeIdx
        val raw = if (r != w) {
            val s = ring[r]
            readIdx = (r + 1) % ring.size
            s
        } else 0f

        var relDeg = (worldAzimuthDeg - headYawDeg) % 360f
        if (relDeg > 180f) relDeg -= 360f
        if (relDeg < -180f) relDeg += 360f
        val relRad = relDeg * (PI.toFloat() / 180f)

        val backFactor = ((1f - cos(relRad)) * 0.5f).coerceIn(0f, 1f)
        rearLp += (1f - backFactor * 0.55f) * (raw - rearLp)

        val d = distanceMeters.coerceAtLeast(0.4f)
        val atten = (1.25f / (1f + 0.34f * d + 0.045f * d * d)).coerceIn(0.05f, 1.0f)

        val panSin = sin(relRad)
        val panAngle = (panSin + 1f) * 0.25f * PI.toFloat()

        itdBuffer[itdWrite] = rearLp
        val delay = (abs(panSin) * sampleRate * 0.00062f).toInt().coerceIn(0, itdMax - 1)
        val delayed = itdBuffer[(itdWrite - delay + itdBuffer.size) % itdBuffer.size]
        itdWrite = (itdWrite + 1) % itdBuffer.size

        var sL = (if (panSin > 0f) delayed else rearLp) * cos(panAngle) * atten
        var sR = (if (panSin < 0f) delayed else rearLp) * sin(panAngle) * atten

        if (behindWall) {
            val alpha = 0.16f
            wallLpL += alpha * (sL - wallLpL)
            wallLpR += alpha * (sR - wallLpR)
            sL = wallLpL * 0.84f
            sR = wallLpR * 0.84f
        }

        val revScale = 0.72f + roomOpenness * 0.55f
        val revAmt = ((0.18f + (d / 10f).coerceIn(0f, 0.65f)) * revScale * (if (behindWall) 1.3f else 1f))
            .coerceIn(0.14f, 0.90f)
        outPair[0] = sL
        outPair[1] = sR
        reverbSendOut[0] = (sL + sR) * 0.5f * revAmt
    }
}
