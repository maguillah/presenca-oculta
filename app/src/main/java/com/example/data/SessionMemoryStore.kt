package com.example.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.DEFAULT_ROOMS
import com.example.model.IntensityLevel
import com.example.model.SessionMemory
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.presencaDataStore by preferencesDataStore(name = "presenca_memory")

class SessionMemoryStore(private val context: Context) {

    private val keyTotalSessions = intPreferencesKey("total_sessions")
    private val keyLastIntensity = stringPreferencesKey("last_intensity")
    private val keyRoomVisits = stringPreferencesKey("room_visits")
    private val keyHidingSpots = stringPreferencesKey("hiding_spots")
    private val keyCalibratedRooms = stringPreferencesKey("calibrated_rooms")
    private val keyUserAlias = stringPreferencesKey("user_alias")
    private val keyLastSessionMs = longPreferencesKey("last_session_ms")

    val memoryFlow: Flow<SessionMemory> = context.presencaDataStore.data.map { prefs ->
        val rawIntensity = prefs[keyLastIntensity] ?: IntensityLevel.MEDIUM.name
        val intensity = enumValues<IntensityLevel>().firstOrNull { it.name == rawIntensity } ?: IntensityLevel.MEDIUM
        val rooms = prefs[keyCalibratedRooms]
            ?.split("|")
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.take(8)
            ?.ifEmpty { DEFAULT_ROOMS }
            ?: DEFAULT_ROOMS
        SessionMemory(
            totalSessions = prefs[keyTotalSessions] ?: 0,
            lastIntensity = intensity,
            roomVisitCounts = decodeCountMap(prefs[keyRoomVisits]),
            hidingSpotCounts = decodeCountMap(prefs[keyHidingSpots]),
            calibratedRoomNames = rooms,
            userAlias = prefs[keyUserAlias] ?: "",
            lastSessionEpochMs = prefs[keyLastSessionMs] ?: 0L,
        )
    }

    suspend fun getMemory(): SessionMemory = memoryFlow.first()

    suspend fun saveIntensity(level: IntensityLevel) {
        context.presencaDataStore.edit { it[keyLastIntensity] = level.name }
    }

    suspend fun saveCalibratedRooms(rooms: List<String>) {
        val sanitized = rooms.map { it.trim().take(32) }.filter { it.isNotEmpty() }.distinct().take(8)
        if (sanitized.isEmpty()) return
        context.presencaDataStore.edit { it[keyCalibratedRooms] = sanitized.joinToString("|") }
    }

    suspend fun saveUserAlias(alias: String) {
        context.presencaDataStore.edit { it[keyUserAlias] = alias.trim().take(24) }
    }

    suspend fun recordSessionFinished(
        visitedRooms: Map<String, Int>,
        hidingRooms: Map<String, Int>,
    ) {
        context.presencaDataStore.edit { prefs ->
            val currentTotal = prefs[keyTotalSessions] ?: 0
            prefs[keyTotalSessions] = currentTotal + 1
            prefs[keyLastSessionMs] = System.currentTimeMillis()

            val mergedVisits = decodeCountMap(prefs[keyRoomVisits]).toMutableMap()
            visitedRooms.forEach { (k, v) -> mergedVisits[k] = (mergedVisits[k] ?: 0) + v }
            prefs[keyRoomVisits] = encodeCountMap(mergedVisits)

            val mergedHiding = decodeCountMap(prefs[keyHidingSpots]).toMutableMap()
            hidingRooms.forEach { (k, v) -> mergedHiding[k] = (mergedHiding[k] ?: 0) + v }
            prefs[keyHidingSpots] = encodeCountMap(mergedHiding)
        }
    }

    private fun encodeCountMap(map: Map<String, Int>): String =
        map.entries
            .sortedByDescending { it.value }
            .take(12)
            .joinToString(";") { "${it.key.replace(";", "").replace("=", "")}=${it.value}" }

    private fun decodeCountMap(raw: String?): Map<String, Int> {
        if (raw.isNullOrBlank()) return emptyMap()
        return raw.split(";").mapNotNull { entry ->
            val parts = entry.split("=")
            if (parts.size == 2) {
                val key = parts[0].trim()
                val count = parts[1].trim().toIntOrNull()
                if (key.isNotEmpty() && count != null && count > 0) key to count else null
            } else null
        }.toMap()
    }
}
