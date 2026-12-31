package com.example.data

import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import java.security.MessageDigest

/**
 * Reads the currently installed APK's signing certificate SHA-256 fingerprint
 * and installation timestamp so the in-app updater can verify signature compatibility
 * and detect newly published GitHub Releases without altering Android versionCode/versionName.
 */
object AppSignatureHelper {

    fun normalizeSha256(value: String?): String =
        value.orEmpty()
            .replace(":", "")
            .replace("-", "")
            .replace(" ", "")
            .trim()
            .uppercase()

    fun getInstalledSigningSha256(context: Context): String? = runCatching {
        val pm = context.packageManager
        val pkgName = context.packageName
        val signatures: Array<Signature> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val pkgInfo = pm.getPackageInfo(pkgName, PackageManager.GET_SIGNING_CERTIFICATES)
            val signingInfo = pkgInfo.signingInfo ?: return@runCatching null
            if (signingInfo.hasMultipleSigners()) {
                signingInfo.apkContentsSigners
            } else {
                signingInfo.signingCertificateHistory
            }
        } else {
            @Suppress("DEPRECATION")
            val pkgInfo = pm.getPackageInfo(pkgName, PackageManager.GET_SIGNATURES)
            @Suppress("DEPRECATION")
            pkgInfo.signatures
        } ?: return@runCatching null

        val primaryCert = signatures.firstOrNull() ?: return@runCatching null
        val digest = MessageDigest.getInstance("SHA-256").digest(primaryCert.toByteArray())
        digest.joinToString(separator = "") { "%02X".format(it) }
    }.getOrNull()

    fun getInstalledLastUpdateTimeMs(context: Context): Long = runCatching {
        val pm = context.packageManager
        val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.packageName, 0)
        }
        pkgInfo.lastUpdateTime
    }.getOrDefault(0L)
}
