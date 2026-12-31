package com.example.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class ExperienceMode {
    SOLO,
    GROUP,
}

enum class IntensityLevel(
    val labelPt: String,
    val descriptionPt: String,
    val tensionScale: Float,
    val tremorScale: Float,
    val eventRateScale: Float,
    val minDistanceMeters: Float,
) {
    LIGHT(
        labelPt = "Leve",
        descriptionPt = "Distância maior, sussurros raros e clima sutil.",
        tensionScale = 0.65f,
        tremorScale = 0.45f,
        eventRateScale = 0.72f,
        minDistanceMeters = 3.2f,
    ),
    MEDIUM(
        labelPt = "Médio",
        descriptionPt = "Equilíbrio entre silêncio, passos e aproximações.",
        tensionScale = 1.0f,
        tremorScale = 0.78f,
        eventRateScale = 1.0f,
        minDistanceMeters = 1.4f,
    ),
    HEAVY(
        labelPt = "Pesado",
        descriptionPt = "Presença próxima, grave intenso e reações rápidas.",
        tensionScale = 1.32f,
        tremorScale = 1.0f,
        eventRateScale = 1.35f,
        minDistanceMeters = 0.45f,
    ),
}

enum class PresenceMode {
    ROAMING,
    LISTENING,
    STALKING,
    APPROACHING,
    RETREATING,
}

enum class SpatialEventType {
    NONE,
    FOOTSTEP,
    HEAVY_STEP,
    DOOR_CREAK,
    WOOD_CRACK,
    WHISPER,
    CLOSE_BREATH,
    OBJECT_FALL,
    LOW_THUD,
    SILENCE_HUSH,
    TORCH_CLICK_ON,
    TORCH_CLICK_OFF,
}

enum class VoiceActivity {
    SILENCE,
    WHISPER,
    NORMAL,
    LOUD,
}

data class CalibratedRoom(
    val name: String,
    val index: Int,
    val anchorX: Float,
    val anchorY: Float,
    val reverberation: Float,
    val windBias: Float,
)

data class SpatialSoundEvent(
    val type: SpatialEventType,
    val worldAzimuthDeg: Float,
    val distanceMeters: Float,
    val behindWall: Boolean,
    val intensity: Float,
    val sourceRoom: String,
)

data class SessionMemory(
    val totalSessions: Int = 0,
    val lastIntensity: IntensityLevel = IntensityLevel.MEDIUM,
    val roomVisitCounts: Map<String, Int> = emptyMap(),
    val hidingSpotCounts: Map<String, Int> = emptyMap(),
    val calibratedRoomNames: List<String> = DEFAULT_ROOMS,
    val userAlias: String = "",
    val lastSessionEpochMs: Long = 0L,
) {
    val mostFrequentHidingRoom: String?
        get() = hidingSpotCounts.maxByOrNull { it.value }?.key
}

@Keep
@IgnoreExtraProperties
data class MemberState(
    val alias: String = "Ouvinte",
    val roomName: String = "Quarto",
    val roomIndex: Int = 0,
    val posX: Double = 0.0,
    val posY: Double = 0.0,
    val voiceLevel: Double = 0.0,
    val stepRate: Double = 0.0,
    val torchOn: Boolean = false,
    val peerLanIp: String = "",
    val peerPort: Int = DEFAULT_P2P_PORT,
) {
    fun toFirestoreMap(): Map<String, Any> = mapOf(
        "alias" to alias.take(24).ifBlank { "Ouvinte" },
        "roomName" to roomName.take(32).ifBlank { "Quarto" },
        "roomIndex" to roomIndex.coerceIn(0, 7),
        "posX" to posX.coerceIn(-200.0, 200.0),
        "posY" to posY.coerceIn(-200.0, 200.0),
        "voiceLevel" to voiceLevel.coerceIn(0.0, 1.0),
        "stepRate" to stepRate.coerceIn(0.0, 10.0),
        "torchOn" to torchOn,
        "peerLanIp" to peerLanIp.take(45),
        "peerPort" to peerPort.coerceIn(0, 65535),
    )
}

@Keep
@IgnoreExtraProperties
data class GroupRoom(
    @DocumentId val id: String = "",
    val hostUid: String = "",
    val code: String = "",
    val status: String = "lobby",
    val intensity: String = IntensityLevel.MEDIUM.name,
    val roomNames: List<String> = DEFAULT_ROOMS,
    val memberUids: List<String> = emptyList(),
    val memberData: Map<String, MemberState> = emptyMap(),
    val presenceRoom: String = "Corredor",
    val presenceMode: String = PresenceMode.ROAMING.name,
    val presenceTension: Double = 0.15,
    val presenceTargetUid: String = "",
    val presenceEventType: String = SpatialEventType.NONE.name,
    val presenceEventSeq: Long = 0L,
    val presenceEventAzimuth: Double = 180.0,
    val presenceEventRoom: String = "Corredor",
    @ServerTimestamp val startedAt: Timestamp? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    val parsedIntensity: IntensityLevel
        get() = enumValues<IntensityLevel>().firstOrNull { it.name == intensity } ?: IntensityLevel.MEDIUM

    val parsedPresenceMode: PresenceMode
        get() = enumValues<PresenceMode>().firstOrNull { it.name == presenceMode } ?: PresenceMode.ROAMING

    val parsedEventType: SpatialEventType
        get() = enumValues<SpatialEventType>().firstOrNull { it.name == presenceEventType } ?: SpatialEventType.NONE
}

val DEFAULT_ROOMS = listOf("Quarto", "Sala", "Quintal", "Corredor")
val SUGGESTED_EXTRA_ROOMS = listOf("Rua", "Trabalho", "Varanda", "Banheiro", "Garagem", "Cozinha")
const val DEFAULT_P2P_PORT = 47392

fun buildCalibratedRoomGraph(roomNames: List<String>): List<CalibratedRoom> {
    val safeNames = roomNames.filter { it.isNotBlank() }.distinct().take(8).ifEmpty { DEFAULT_ROOMS }
    return safeNames.mapIndexed { idx, name ->
        val angle = (idx.toFloat() / safeNames.size.coerceAtLeast(1).toFloat()) * (Math.PI * 2.0).toFloat()
        val radius = if (safeNames.size == 1) 0f else 5.5f
        // No fixed acoustic presets: reverberation & tone come strictly from live microphone analysis!
        CalibratedRoom(
            name = name,
            index = idx,
            anchorX = kotlin.math.cos(angle) * radius,
            anchorY = kotlin.math.sin(angle) * radius,
            reverberation = 0.48f,
            windBias = 0f,
        )
    }
}
