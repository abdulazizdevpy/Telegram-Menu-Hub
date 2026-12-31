package com.example.data

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.example.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipFile

data class VerifiedApkInfo(
    val filePath: String,
    val fileSizeBytes: Long,
    val packageName: String,
    val versionCode: Long,
    val versionName: String,
    val signingSha256: String,
    val releaseNumber: Int
)

sealed interface ApkVerificationResult {
    data class Valid(val info: VerifiedApkInfo) : ApkVerificationResult
    data class Invalid(val reasonArabic: String, val reasonEnglish: String) : ApkVerificationResult
}

sealed interface ApkInstallLaunchResult {
    data object PermissionRequired : ApkInstallLaunchResult
    data object SessionCommitted : ApkInstallLaunchResult
    data object FallbackIntentLaunched : ApkInstallLaunchResult
    data class Failed(val reasonArabic: String, val reasonEnglish: String) : ApkInstallLaunchResult
}

/**
 * Manages real in-app APK downloading, cryptographic/package verification,
 * and official Android PackageInstaller installation.
 */
class AppUpdateManager(private val context: Context) {

    private val appContext = context.applicationContext
    private val updatesDir = File(appContext.filesDir, "app_updates")
    private val activeCall = AtomicReference<Call?>(null)

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    fun getCachedApkFile(releaseNumber: Int): File =
        File(updatesDir, "update_v${releaseNumber}.apk")

    fun cancelActiveDownload() {
        activeCall.getAndSet(null)?.cancel()
    }

    /**
     * Checks if a previously downloaded APK for [updateInfo] already exists on disk and passes full verification.
     */
    suspend fun findVerifiedCachedApk(updateInfo: AppUpdateInfo): VerifiedApkInfo? =
        withContext(Dispatchers.IO) {
            val file = getCachedApkFile(updateInfo.effectiveReleaseNumber)
            if (!file.exists() || file.length() < MIN_APK_BYTES) return@withContext null
            when (val verification = verifyDownloadedApk(file, updateInfo)) {
                is ApkVerificationResult.Valid -> verification.info
                is ApkVerificationResult.Invalid -> {
                    runCatching { file.delete() }
                    null
                }
            }
        }

    /**
     * Downloads the APK directly into app-private storage (`filesDir/app_updates`) with real byte progress.
     */
    suspend fun downloadApk(
        updateInfo: AppUpdateInfo,
        onProgress: (bytesRead: Long, totalBytes: Long, percent: Int) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        val url = updateInfo.downloadUrl.trim()
        if (!isSecureApkDownloadUrl(url)) {
            return@withContext Result.failure(IllegalArgumentException("Invalid or non-HTTPS APK URL"))
        }

        if (!updatesDir.exists()) updatesDir.mkdirs()

        // Clean older downloaded APKs to save storage space
        updatesDir.listFiles()?.forEach { oldFile ->
            if (oldFile.name != "update_v${updateInfo.effectiveReleaseNumber}.apk") {
                runCatching { oldFile.delete() }
            }
        }

        val targetFile = getCachedApkFile(updateInfo.effectiveReleaseNumber)
        val partFile = File(updatesDir, "update_v${updateInfo.effectiveReleaseNumber}.apk.part")
        runCatching { partFile.delete() }

        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "Telegram-Menu-Hub-Android/${BuildConfig.VERSION_NAME}")
            .build()

        val call = httpClient.newCall(request)
        activeCall.set(call)

        try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException("HTTP ${response.code}")
                    )
                }
                val body = response.body
                    ?: return@withContext Result.failure(IllegalStateException("Empty response body"))

                val totalBytes = body.contentLength()
                var bytesRead = 0L
                var lastEmitMs = 0L
                val buffer = ByteArray(16 * 1024)

                body.byteStream().use { input ->
                    FileOutputStream(partFile).use { output ->
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            bytesRead += read

                            val now = System.currentTimeMillis()
                            if (now - lastEmitMs >= 100L || (totalBytes > 0L && bytesRead >= totalBytes)) {
                                lastEmitMs = now
                                val pct = if (totalBytes > 0L) {
                                    ((bytesRead * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                } else {
                                    -1
                                }
                                onProgress(bytesRead, totalBytes, pct)
                            }
                        }
                        output.flush()
                    }
                }

                if (bytesRead < MIN_APK_BYTES) {
                    runCatching { partFile.delete() }
                    return@withContext Result.failure(
                        IllegalStateException("Downloaded file is too small ($bytesRead bytes)")
                    )
                }

                if (targetFile.exists()) targetFile.delete()
                if (!partFile.renameTo(targetFile)) {
                    partFile.copyTo(targetFile, overwrite = true)
                    partFile.delete()
                }
                onProgress(bytesRead, if (totalBytes > 0L) totalBytes else bytesRead, 100)
                Result.success(targetFile)
            }
        } catch (ce: CancellationException) {
            runCatching { partFile.delete() }
            throw ce
        } catch (e: Exception) {
            runCatching { partFile.delete() }
            Result.failure(e)
        } finally {
            activeCall.compareAndSet(call, null)
        }
    }

    /**
     * Verifies APK integrity (ZIP structure + AndroidManifest.xml), package ID,
     * versionCode compatibility (>= installed), and signing certificate SHA-256 match.
     */
    suspend fun verifyDownloadedApk(
        apkFile: File,
        updateInfo: AppUpdateInfo
    ): ApkVerificationResult = withContext(Dispatchers.IO) {
        if (!apkFile.exists() || apkFile.length() < MIN_APK_BYTES) {
            return@withContext ApkVerificationResult.Invalid(
                reasonArabic = "ملف التحديث غير مكتمل أو غير موجود.",
                reasonEnglish = "Downloaded APK file is missing or incomplete."
            )
        }

        // 1. Verify valid ZIP/APK archive containing AndroidManifest.xml
        val validArchive = runCatching {
            ZipFile(apkFile).use { zip ->
                zip.getEntry("AndroidManifest.xml") != null
            }
        }.getOrDefault(false)
        if (!validArchive) {
            return@withContext ApkVerificationResult.Invalid(
                reasonArabic = "الملف الذي تم تنزيله تالف أو ليس حزمة Android صالحة.",
                reasonEnglish = "Downloaded file is corrupted or not a valid APK archive."
            )
        }

        // 2. Inspect APK package metadata and signing certificates using PackageManager
        val archiveInfo = readPackageArchiveInfo(apkFile.absolutePath)
            ?: return@withContext ApkVerificationResult.Invalid(
                reasonArabic = "تعذر قراءة بيانات حزمة APK للتحقق منها.",
                reasonEnglish = "Unable to parse downloaded APK package metadata."
            )

        val expectedPackage = appContext.packageName
        if (archiveInfo.packageName != expectedPackage) {
            return@withContext ApkVerificationResult.Invalid(
                reasonArabic = "اسم الحزمة في التحديث (${archiveInfo.packageName}) لا يطابق التطبيق المثبت.",
                reasonEnglish = "Package name mismatch (${archiveInfo.packageName} != $expectedPackage)."
            )
        }

        val archiveVersionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            archiveInfo.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            archiveInfo.versionCode.toLong()
        }
        val installedVersionCode = BuildConfig.VERSION_CODE.toLong()
        if (archiveVersionCode < installedVersionCode) {
            return@withContext ApkVerificationResult.Invalid(
                reasonArabic = "رقم إصدار APK ($archiveVersionCode) أقل من النسخة المثبتة ($installedVersionCode).",
                reasonEnglish = "APK versionCode ($archiveVersionCode) is lower than installed ($installedVersionCode)."
            )
        }

        // 3. Verify signing certificate SHA-256 against installed app and remote metadata
        val apkSha256 = extractArchiveSigningSha256(archiveInfo)
        val installedSha256 = AppSignatureHelper.getInstalledSigningSha256(appContext)
        val remoteExpectedSha256 = AppSignatureHelper.normalizeSha256(updateInfo.signingSha256)

        if (apkSha256.isNullOrBlank()) {
            return@withContext ApkVerificationResult.Invalid(
                reasonArabic = "ملف التحديث غير موقّع رقمياً أو تعذر التحقق من شهادة التوقيع.",
                reasonEnglish = "Downloaded APK is unsigned or its signing certificate could not be verified."
            )
        }

        if (!installedSha256.isNullOrBlank() && apkSha256 != installedSha256) {
            return@withContext ApkVerificationResult.Invalid(
                reasonArabic = "توقيع ملف التحديث لا يطابق توقيع النسخة المثبتة حالياً، ولا يمكن التثبيت فوقها.",
                reasonEnglish = "Downloaded APK signature does not match the currently installed app."
            )
        }

        if (remoteExpectedSha256.isNotEmpty() && apkSha256 != remoteExpectedSha256) {
            return@withContext ApkVerificationResult.Invalid(
                reasonArabic = "بصمة شهادة ملف APK لا تطابق البصمة المسجلة للإصدار.",
                reasonEnglish = "Downloaded APK SHA-256 does not match the published release fingerprint."
            )
        }

        ApkVerificationResult.Valid(
            VerifiedApkInfo(
                filePath = apkFile.absolutePath,
                fileSizeBytes = apkFile.length(),
                packageName = archiveInfo.packageName,
                versionCode = archiveVersionCode,
                versionName = archiveInfo.versionName.orEmpty().ifBlank { BuildConfig.VERSION_NAME },
                signingSha256 = apkSha256.orEmpty(),
                releaseNumber = updateInfo.effectiveReleaseNumber
            )
        )
    }

    fun canRequestPackageInstalls(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            appContext.packageManager.canRequestPackageInstalls()
        } else {
            true
        }

    fun openInstallUnknownAppsSettings(activityContext: Context): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${appContext.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            activityContext.startActivity(intent)
            true
        } else {
            false
        }
    }.getOrDefault(false)

    /**
     * Installs the verified APK using Android's official PackageInstaller session API
     * (with user confirmation dialog). Falls back cleanly to FileProvider ACTION_VIEW if needed.
     */
    suspend fun installVerifiedApk(
        apkFile: File,
        updateInfo: AppUpdateInfo
    ): ApkInstallLaunchResult {
        val verification = verifyDownloadedApk(apkFile, updateInfo)
        if (verification is ApkVerificationResult.Invalid) {
            return ApkInstallLaunchResult.Failed(
                reasonArabic = verification.reasonArabic,
                reasonEnglish = verification.reasonEnglish
            )
        }

        if (!canRequestPackageInstalls()) {
            return ApkInstallLaunchResult.PermissionRequired
        }

        // Primary official path: Android PackageInstaller Session
        val sessionResult = withContext(Dispatchers.IO) {
            runCatching {
                val installer = appContext.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(
                    PackageInstaller.SessionParams.MODE_FULL_INSTALL
                ).apply {
                    setAppPackageName(appContext.packageName)
                    setSize(apkFile.length())
                }

                val sessionId = installer.createSession(params)
                installer.openSession(sessionId).use { session ->
                    FileInputStream(apkFile).use { input ->
                        session.openWrite("base.apk", 0L, apkFile.length()).use { output ->
                            val buffer = ByteArray(32 * 1024)
                            while (true) {
                                val read = input.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                            }
                            session.fsync(output)
                        }
                    }

                    val callbackIntent = Intent(appContext, AppUpdateInstallReceiver::class.java).apply {
                        action = AppUpdateInstallReceiver.ACTION_INSTALL_COMMIT
                    }
                    val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                    } else {
                        PendingIntent.FLAG_UPDATE_CURRENT
                    }
                    val statusIntent = PendingIntent.getBroadcast(
                        appContext,
                        sessionId,
                        callbackIntent,
                        flags
                    )
                    session.commit(statusIntent.intentSender)
                }
                true
            }
        }

        if (sessionResult.isSuccess) {
            return ApkInstallLaunchResult.SessionCommitted
        }

        // Fallback official path: FileProvider + ACTION_VIEW installer intent
        val fallbackLaunched = runCatching {
            val contentUri = FileProvider.getUriForFile(
                appContext,
                "${appContext.packageName}.fileprovider",
                apkFile
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            appContext.startActivity(installIntent)
            true
        }.getOrDefault(false)

        return if (fallbackLaunched) {
            ApkInstallLaunchResult.FallbackIntentLaunched
        } else {
            ApkInstallLaunchResult.Failed(
                reasonArabic = "تعذر تشغيل مثبت النظام لتطبيق التحديث.",
                reasonEnglish = "Unable to launch Android's package installer."
            )
        }
    }

    private fun readPackageArchiveInfo(apkPath: String): PackageInfo? = runCatching {
        val pm = appContext.packageManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val flags = PackageManager.GET_SIGNING_CERTIFICATES.toLong()
            pm.getPackageArchiveInfo(apkPath, PackageManager.PackageInfoFlags.of(flags))
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(apkPath, PackageManager.GET_SIGNING_CERTIFICATES)
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(apkPath, PackageManager.GET_SIGNATURES)
        }
    }.getOrNull()

    private fun extractArchiveSigningSha256(archiveInfo: PackageInfo): String? = runCatching {
        val signatures: Array<Signature> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = archiveInfo.signingInfo
            if (signingInfo != null) {
                if (signingInfo.hasMultipleSigners()) signingInfo.apkContentsSigners
                else signingInfo.signingCertificateHistory
            } else {
                @Suppress("DEPRECATION")
                archiveInfo.signatures
            }
        } else {
            @Suppress("DEPRECATION")
            archiveInfo.signatures
        } ?: return@runCatching null

        val cert = signatures.firstOrNull() ?: return@runCatching null
        val digest = MessageDigest.getInstance("SHA-256").digest(cert.toByteArray())
        digest.joinToString(separator = "") { "%02X".format(it) }
    }.getOrNull()

    companion object {
        private const val MIN_APK_BYTES = 100_000L

        fun isSecureApkDownloadUrl(url: String): Boolean {
            val trimmed = url.trim()
            if (!trimmed.startsWith("https://", ignoreCase = true)) return false
            val host = trimmed.removePrefix("https://").removePrefix("HTTPS://").substringBefore("/")
            return host.contains(".") && !host.contains(" ")
        }
    }
}
