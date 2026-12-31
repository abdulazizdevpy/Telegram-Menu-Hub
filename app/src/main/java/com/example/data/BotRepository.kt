package com.example.data

import android.content.Context
import android.util.Log
import com.example.R
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow

/**
 * Offline-first, read-only Firestore repository connected to `/bot/data`.
 *
 * - Immediately emits the last cached menu tree saved on device (`BotMenuLocalCache`) so users can
 *   open and browse all menus completely offline if internet connection drops.
 * - Live-syncs with Firestore whenever connectivity is available and updates the on-device cache.
 * - Gracefully preserves cached menus instead of failing the UI when offline.
 */
class BotRepository(
    private val db: FirebaseFirestore,
    private val localCache: BotMenuLocalCache? = null
) {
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
     * Emits locally saved menus immediately on startup, then streams live updates from Firestore
     * and persists every fresh update back to device storage.
     */
    fun observeBotData(): Flow<BotData?> = flow {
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
                    // Stay seamlessly usable offline using the cached device menu tree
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
                    // Ignore empty offline cache-miss snapshots when we already have saved menus on disk
                    emit(null)
                }
            }
    }

    companion object {
        private const val TAG = "BotRepository"
    }
}
