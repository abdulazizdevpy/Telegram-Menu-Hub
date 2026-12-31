package com.example.data

import android.content.Context
import android.util.Log
import com.example.R
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.tasks.await

/**
 * Offline-first, read-only Firestore repository connected to `/bot/data`.
 *
 * - Immediately emits the last cached menu tree saved on device (`BotMenuLocalCache`) so users can
 *   open and browse all menus completely offline if internet connection drops.
 * - Live-syncs with Firestore whenever connectivity is available and updates the on-device cache.
 * - Supports explicit on-demand server refresh (`refreshFromServer`) for both menu data and app updates.
 */
class BotRepository(
    private val db: FirebaseFirestore,
    private val localCache: BotMenuLocalCache? = null
) {
    private val manualRefreshEvents = MutableSharedFlow<BotData?>(extraBufferCapacity = 4)

    constructor(db: FirebaseFirestore, context: Context) : this(
        db = db,
        localCache = BotMenuLocalCache(context.applicationContext)
    )

    constructor(context: Context) : this(
        db = FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        ),
        localCache = BotMenuLocalCache(context.applicationContext)
    )

    /**
     * Offline-first real-time observer for `/bot/data`.
     * Emits locally saved menus immediately on startup, streams live updates from Firestore,
     * and incorporates any explicit server refresh triggers.
     */
    fun observeBotData(): Flow<BotData?> {
        val firestoreStream = flow {
            val path = "bot/data"
            var hasCachedData = false

            val cached = localCache?.load()
            if (cached != null) {
                hasCachedData = true
                emit(cached)
            }

            db.collection("bot").document("data")
                .snapshots()
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null) {
                        handleFirestoreError(exceptionToLog, OperationType.GET, path)
                    }
                    if (hasCachedData) {
                        Log.w(TAG, "Firestore unavailable offline; continuing with local menu cache.")
                    } else {
                        throw error
                    }
                }
                .collect { snapshot ->
                    if (snapshot.exists()) {
                        val parsed = BotTreeHelper.parseBotData(snapshot.data ?: emptyMap())
                        hasCachedData = true
                        localCache?.save(parsed)
                        emit(parsed)
                    } else if (!snapshot.metadata.isFromCache || !hasCachedData) {
                        emit(null)
                    }
                }
        }
        return merge(firestoreStream, manualRefreshEvents)
    }

    /**
     * Forces a fresh read of `/bot/data` directly from Firestore servers, updates the local
     * offline menu cache, and pushes the latest data to active observers immediately.
     */
    suspend fun refreshFromServer(): Result<BotData?> {
        return try {
            val snapshot = db.collection("bot").document("data")
                .get(Source.SERVER)
                .await()
            if (snapshot.exists()) {
                val parsed = BotTreeHelper.parseBotData(snapshot.data ?: emptyMap())
                localCache?.save(parsed)
                manualRefreshEvents.emit(parsed)
                Result.success(parsed)
            } else {
                Result.success(null)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Manual server refresh failed: ${e.message}")
            Result.failure(e)
        }
    }

    companion object {
        private const val TAG = "BotRepository"
    }
}
