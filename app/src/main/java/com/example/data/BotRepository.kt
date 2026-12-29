package com.example.data

import android.content.Context
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.security.MessageDigest

class BotRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String =
        auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")

    /**
     * Real-time observer for /bot/data. Returns null if the document has not been created yet.
     */
    fun observeBotData(): Flow<BotData?> = flow {
        val uid = requireUserId()
        val path = "bot/data"
        emitAll(
            db.collection("bot").document("data")
                .snapshots()
                .map { snapshot ->
                    if (snapshot.exists()) {
                        BotTreeHelper.parseBotData(snapshot.data ?: emptyMap())
                    } else {
                        null
                    }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    /**
     * Admin-only save of /bot/data (matching the exact Python bot schema).
     */
    suspend fun saveBotData(data: BotData): Result<Unit> {
        val docPath = "bot/data"
        return try {
            requireUserId()
            val payload = mapOf(
                "bot_state" to if (data.active) "active" else "stopped",
                "main_posts" to data.mainPosts.map { it.toFirestoreMap() },
                "buttons" to data.buttons.map { it.toFirestoreMap() },
                "buttons_layout" to data.buttonsLayout,
                "buttons_layout_user" to data.buttonsLayoutUser,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            db.collection("bot").document("data").set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    /**
     * Tracks a media play or download event in /media_stats/{sha256(file_id)}.
     * Matches POST /api/track/:file_id semantics with rule-validated +1 increments.
     */
    suspend fun trackMediaEvent(
        fileId: String,
        title: String,
        mediaType: PostType,
        isDownload: Boolean = false
    ): Result<Unit> {
        if (fileId.isBlank()) return Result.success(Unit)
        val statId = hashFileId(fileId)
        val docPath = "media_stats/$statId"
        return try {
            val uid = requireUserId()
            val safeTitle = title.take(200)
            val safeFileId = fileId.take(300)
            val docRef = db.collection("media_stats").document(statId)
            val snapshot = docRef.get().await()

            if (!snapshot.exists()) {
                val createPayload = mapOf(
                    "fileId" to safeFileId,
                    "title" to safeTitle,
                    "mediaType" to mediaType.raw,
                    "playCount" to if (isDownload) 0L else 1L,
                    "downloadCount" to if (isDownload) 1L else 0L,
                    "lastPlayedBy" to uid,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.set(createPayload).await()
            } else {
                val updatePayload = if (isDownload) {
                    mapOf(
                        "downloadCount" to FieldValue.increment(1L),
                        "lastPlayedBy" to uid,
                        "title" to safeTitle,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                } else {
                    mapOf(
                        "playCount" to FieldValue.increment(1L),
                        "lastPlayedBy" to uid,
                        "title" to safeTitle,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                }
                docRef.update(updatePayload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    /**
     * Admin-only real-time listener for /media_stats collection.
     */
    fun observeAdminMediaStats(): Flow<List<MediaStat>> = flow {
        val uid = requireUserId()
        val path = "media_stats"
        emitAll(
            db.collection("media_stats")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        MediaStat::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.playCount + it.downloadCount }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeUserProfile(userId: String): Flow<UserProfile?> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Refusing cross-user profile observation." }
        val path = "users/$userId"
        emitAll(
            db.collection("users").document(userId)
                .snapshots()
                .map { snap ->
                    if (snap.exists()) {
                        snap.toObject(
                            UserProfile::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        )
                    } else {
                        null
                    }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    suspend fun upsertUserProfile(
        displayName: String,
        telegramId: String? = null,
        telegramUsername: String? = null,
        telegramVerified: Boolean = false
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid)
            docPath = docRef.path
            val safeName = displayName.trim().ifBlank { "Member" }.take(100)
            val existing = docRef.get().await()

            if (!existing.exists()) {
                val payload = mapOf(
                    "userId" to uid,
                    "displayName" to safeName,
                    "telegramId" to telegramId?.trim()?.takeIf { it.isNotEmpty() }?.take(32),
                    "telegramUsername" to telegramUsername?.trim()?.removePrefix("@")?.takeIf { it.isNotEmpty() }?.take(64),
                    "telegramVerified" to telegramVerified,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }
                docRef.set(payload).await()
            } else {
                val updates = mutableMapOf<String, Any>(
                    "displayName" to safeName,
                    "telegramVerified" to telegramVerified,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                telegramId?.trim()?.takeIf { it.isNotEmpty() }?.let { updates["telegramId"] = it.take(32) }
                telegramUsername?.trim()?.removePrefix("@")?.takeIf { it.isNotEmpty() }?.let {
                    updates["telegramUsername"] = it.take(64)
                }
                docRef.update(updates).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun isUserAdmin(user: FirebaseUser?): Boolean {
        if (user == null) return false
        if (user.email.equals(BOOTSTRAPPED_ADMIN_EMAIL, ignoreCase = true) && user.isEmailVerified) {
            return true
        }
        return try {
            val snap = db.collection("admins").document(user.uid).get().await()
            snap.exists()
        } catch (_: Exception) {
            false
        }
    }

    companion object {
        const val BOOTSTRAPPED_ADMIN_EMAIL = "abdulazizdevpy@gmail.com"

        fun hashFileId(fileId: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(fileId.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }.take(40)
        }
    }
}
