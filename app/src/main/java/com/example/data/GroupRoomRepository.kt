package com.example.data

import android.content.Context
import com.example.R
import com.example.model.DEFAULT_P2P_PORT
import com.example.model.DEFAULT_ROOMS
import com.example.model.GroupRoom
import com.example.model.IntensityLevel
import com.example.model.MemberState
import com.example.model.PresenceMode
import com.example.model.SpatialEventType
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlin.random.Random

/**
 * Synchronizes group-mode room state via Firebase Firestore free Spark tier.
 * Always targets the custom named database from R.string.firestore_database_id.
 * Never uploads or stores any voice audio!
 */
class GroupRoomRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth,
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String =
        auth.currentUser?.uid
            ?: throw IllegalStateException("É necessário conectar-se para sincronizar a sala em grupo.")

    fun generateRoomCode(): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        return buildString(6) {
            repeat(6) { append(alphabet[Random.nextInt(alphabet.length)]) }
        }
    }

    suspend fun createRoom(
        alias: String,
        intensity: IntensityLevel,
        roomNames: List<String>,
        startingRoom: String,
        peerLanIp: String,
    ): Result<GroupRoom> {
        var docPath = "rooms"
        return try {
            val uid = requireUserId()
            val code = generateRoomCode()
            val safeRooms = roomNames.map { it.trim().take(32) }.filter { it.isNotEmpty() }.distinct().take(8)
                .ifEmpty { DEFAULT_ROOMS }
            val startRoom = if (safeRooms.contains(startingRoom)) startingRoom else safeRooms.first()
            val presenceStart = safeRooms.lastOrNull { it != startRoom } ?: startRoom
            val docRef = db.collection("rooms").document(code)
            docPath = docRef.path

            val myState = MemberState(
                alias = alias.trim().take(24).ifBlank { "Ouvinte" },
                roomName = startRoom,
                roomIndex = safeRooms.indexOf(startRoom).coerceAtLeast(0),
                posX = 0.0,
                posY = 0.0,
                voiceLevel = 0.0,
                stepRate = 0.0,
                torchOn = false,
                peerLanIp = peerLanIp.take(45),
                peerPort = DEFAULT_P2P_PORT,
            )

            val payload = mapOf(
                "hostUid" to uid,
                "code" to code,
                "status" to "lobby",
                "intensity" to intensity.name,
                "roomNames" to safeRooms,
                "memberUids" to listOf(uid),
                "memberData" to mapOf(uid to myState.toFirestoreMap()),
                "presenceRoom" to presenceStart,
                "presenceMode" to PresenceMode.ROAMING.name,
                "presenceTension" to 0.15,
                "presenceTargetUid" to "",
                "presenceEventType" to SpatialEventType.NONE.name,
                "presenceEventSeq" to 0L,
                "presenceEventAzimuth" to 180.0,
                "presenceEventRoom" to presenceStart,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            )

            docRef.set(payload).await()
            val snapshot = docRef.get().await()
            val room = snapshot.toObject(GroupRoom::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                ?: GroupRoom(
                    id = code,
                    hostUid = uid,
                    code = code,
                    status = "lobby",
                    intensity = intensity.name,
                    roomNames = safeRooms,
                    memberUids = listOf(uid),
                    memberData = mapOf(uid to myState),
                    presenceRoom = presenceStart,
                    presenceEventRoom = presenceStart,
                )
            Result.success(room)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun joinRoomByCode(
        rawCode: String,
        alias: String,
        peerLanIp: String,
    ): Result<GroupRoom> {
        val code = rawCode.trim().uppercase()
        if (!Regex("^[A-Z0-9]{6}$").matches(code)) {
            return Result.failure(IllegalArgumentException("O código da sala deve ter 6 letras ou números."))
        }
        val docPath = "rooms/$code"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("rooms").document(code)
            val snap = docRef.get().await()
            if (!snap.exists()) {
                return Result.failure(IllegalStateException("Sala $code não encontrada."))
            }
            val room = snap.toObject(GroupRoom::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                ?: return Result.failure(IllegalStateException("Dados da sala inválidos."))
            if (room.status == "ended") {
                return Result.failure(IllegalStateException("Esta sala já foi encerrada."))
            }

            if (uid !in room.memberUids) {
                if (room.status != "lobby") {
                    return Result.failure(IllegalStateException("A experiência nesta sala já começou."))
                }
                if (room.memberUids.size >= 8) {
                    return Result.failure(IllegalStateException("A sala está cheia (máximo 8 pessoas)."))
                }
                val startRoom = room.roomNames.firstOrNull() ?: DEFAULT_ROOMS.first()
                val myState = MemberState(
                    alias = alias.trim().take(24).ifBlank { "Ouvinte" },
                    roomName = startRoom,
                    roomIndex = 0,
                    peerLanIp = peerLanIp.take(45),
                    peerPort = DEFAULT_P2P_PORT,
                )
                val nextUids = (room.memberUids + uid).distinct()
                docRef.update(
                    mapOf(
                        "memberUids" to nextUids,
                        "memberData.$uid" to myState.toFirestoreMap(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            }

            val updatedSnap = docRef.get().await()
            val joined = updatedSnap.toObject(GroupRoom::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                ?: room
            Result.success(joined)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    fun observeRoom(roomCode: String): Flow<GroupRoom?> = flow {
        val uid = requireUserId()
        val path = "rooms/$roomCode"
        emitAll(
            db.collection("rooms").document(roomCode)
                .snapshots()
                .map { snapshot ->
                    if (!snapshot.exists()) null
                    else snapshot.toObject(GroupRoom::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .catch { error ->
                    val fsError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (fsError == null && error is CancellationException) throw error
                    val toLog = fsError ?: (error as? Exception)
                    if (toLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(toLog, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    suspend fun updateMyMemberState(roomCode: String, state: MemberState): Result<Unit> {
        val path = "rooms/$roomCode"
        return try {
            val uid = requireUserId()
            db.collection("rooms").document(roomCode).update(
                mapOf(
                    "memberData.$uid" to state.toFirestoreMap(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateLobbyConfig(
        roomCode: String,
        intensity: IntensityLevel,
        roomNames: List<String>,
    ): Result<Unit> {
        val path = "rooms/$roomCode"
        return try {
            requireUserId()
            val safeRooms = roomNames.map { it.trim().take(32) }.filter { it.isNotEmpty() }.distinct().take(8)
                .ifEmpty { DEFAULT_ROOMS }
            val presenceRoom = safeRooms.lastOrNull() ?: DEFAULT_ROOMS.first()
            db.collection("rooms").document(roomCode).update(
                mapOf(
                    "intensity" to intensity.name,
                    "roomNames" to safeRooms,
                    "presenceRoom" to presenceRoom,
                    "presenceEventRoom" to presenceRoom,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun startRoom(roomCode: String): Result<Unit> {
        val path = "rooms/$roomCode"
        return try {
            requireUserId()
            db.collection("rooms").document(roomCode).update(
                mapOf(
                    "status" to "started",
                    "startedAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun publishPresenceTick(
        roomCode: String,
        presenceRoom: String,
        presenceMode: PresenceMode,
        tension: Float,
        targetUid: String,
        eventType: SpatialEventType,
        eventSeq: Long,
        azimuthDeg: Float,
        eventRoom: String,
    ): Result<Unit> {
        val path = "rooms/$roomCode"
        return try {
            requireUserId()
            db.collection("rooms").document(roomCode).update(
                mapOf(
                    "presenceRoom" to presenceRoom.take(32),
                    "presenceMode" to presenceMode.name,
                    "presenceTension" to tension.toDouble().coerceIn(0.0, 1.0),
                    "presenceTargetUid" to targetUid.take(128),
                    "presenceEventType" to eventType.name,
                    "presenceEventSeq" to eventSeq,
                    "presenceEventAzimuth" to azimuthDeg.toDouble().coerceIn(0.0, 360.0),
                    "presenceEventRoom" to eventRoom.take(32),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun endRoom(roomCode: String): Result<Unit> {
        val path = "rooms/$roomCode"
        return try {
            requireUserId()
            db.collection("rooms").document(roomCode).update(
                mapOf(
                    "status" to "ended",
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun leaveRoom(roomCode: String, currentRoom: GroupRoom): Result<Unit> {
        val path = "rooms/$roomCode"
        return try {
            val uid = requireUserId()
            if (currentRoom.hostUid == uid) {
                endRoom(roomCode)
            } else {
                val nextUids = currentRoom.memberUids.filter { it != uid }
                db.collection("rooms").document(roomCode).update(
                    mapOf(
                        "memberUids" to nextUids,
                        "memberData.$uid" to FieldValue.delete(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
                Result.success(Unit)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }
}
