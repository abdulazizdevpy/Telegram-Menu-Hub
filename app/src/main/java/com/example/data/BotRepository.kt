package com.example.data

import android.content.Context
import com.example.R
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

/**
 * Read-only Firestore repository connected to the external Telegram bot's `/bot/data` document.
 * All menu and post modifications are managed by the external Telegram bot server.
 */
class BotRepository(
    private val db: FirebaseFirestore
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    /**
     * Real-time observer for `/bot/data`. Automatically reflects changes pushed by the external bot server.
     * Returns null if the external bot has not yet initialized `/bot/data`.
     */
    fun observeBotData(): Flow<BotData?> = flow {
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
                    if (exceptionToLog != null) {
                        handleFirestoreError(exceptionToLog, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }
}
