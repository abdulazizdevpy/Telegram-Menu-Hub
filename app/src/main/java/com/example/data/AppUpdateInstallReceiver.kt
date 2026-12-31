package com.example.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface ApkInstallEvent {
    data object PendingUserAction : ApkInstallEvent
    data object Success : ApkInstallEvent
    data class Cancelled(val detail: String) : ApkInstallEvent
    data class Failure(val statusCode: Int, val detail: String) : ApkInstallEvent
}

object AppUpdateInstallEventBus {
    private val _lastEvent = MutableStateFlow<ApkInstallEvent?>(null)
    val lastEvent: StateFlow<ApkInstallEvent?> = _lastEvent.asStateFlow()

    fun emit(event: ApkInstallEvent) {
        _lastEvent.value = event
    }

    fun clear() {
        _lastEvent.value = null
    }
}

/**
 * Receives official Android PackageInstaller session commit callbacks.
 * Never bypasses Android security; launches the system confirmation dialog when
 * STATUS_PENDING_USER_ACTION is returned and reports real installation outcomes to the UI.
 */
class AppUpdateInstallReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_INSTALL_COMMIT) return

        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val statusMessage = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()

        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                AppUpdateInstallEventBus.emit(ApkInstallEvent.PendingUserAction)
                val confirmIntent: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                if (confirmIntent != null) {
                    runCatching {
                        confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        context.startActivity(confirmIntent)
                    }.onFailure { err ->
                        AppUpdateInstallEventBus.emit(
                            ApkInstallEvent.Failure(
                                statusCode = PackageInstaller.STATUS_FAILURE,
                                detail = err.localizedMessage ?: "Unable to open system installer dialog"
                            )
                        )
                    }
                }
            }

            PackageInstaller.STATUS_SUCCESS -> {
                AppUpdateInstallEventBus.emit(ApkInstallEvent.Success)
            }

            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                AppUpdateInstallEventBus.emit(
                    ApkInstallEvent.Cancelled(statusMessage)
                )
            }

            else -> {
                AppUpdateInstallEventBus.emit(
                    ApkInstallEvent.Failure(
                        statusCode = status,
                        detail = statusMessage
                    )
                )
            }
        }
    }

    companion object {
        const val ACTION_INSTALL_COMMIT = "com.example.action.APP_UPDATE_INSTALL_COMMIT"
    }
}
