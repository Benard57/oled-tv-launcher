package com.oledtv.launcher

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class OtaReleaseInfo(
    val versionCode: Int,
    val versionName: String,
    val changelog: String,
    val apkUrl: String,
    val demoVideoUrl: String = OtaUpdateParser.DEFAULT_DEMO_VIDEO_URL
)

/**
 * Parseur pur (testable hors Android) du fichier `version.json` hébergé sur GitHub Releases.
 */
object OtaUpdateParser {
    const val DEFAULT_VERSION_JSON_URL =
        "https://github.com/Benard57/oled-tv-launcher/releases/latest/download/version.json"

    const val DEFAULT_DEMO_VIDEO_URL =
        "https://github.com/Benard57/oled-tv-launcher/releases/latest/download/demo-tv-30fps.mp4"

    fun parseReleaseInfo(jsonBody: String, flavorId: String = LauncherConfig.FLAVOR_ID): OtaReleaseInfo? {
        val root = MiniJson.parseObject(jsonBody) ?: return null
        val versionCode = (root["versionCode"] as? Number)?.toInt() ?: return null
        if (versionCode <= 0) return null
        val versionName = (root["versionName"] as? String)?.trim().orEmpty()
        if (versionName.isEmpty()) return null
        val changelog = (root["changelog"] as? String)?.trim().orEmpty()

        @Suppress("UNCHECKED_CAST")
        val apksMap = root["apks"] as? Map<String, Any?>
        val flavorUrl = (apksMap?.get(flavorId) as? String)?.trim()?.takeIf { it.isNotEmpty() }
        val fallbackUrl = (root["apkUrl"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
        val resolvedUrl = flavorUrl ?: fallbackUrl ?: return null
        if (!isSafeHttpsUrl(resolvedUrl)) return null

        val rawDemoUrl = (root["demoVideoUrl"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
        val resolvedDemoUrl = if (rawDemoUrl != null && isSafeHttpsUrl(rawDemoUrl)) {
            rawDemoUrl
        } else {
            DEFAULT_DEMO_VIDEO_URL
        }

        return OtaReleaseInfo(
            versionCode = versionCode,
            versionName = versionName,
            changelog = changelog,
            apkUrl = resolvedUrl,
            demoVideoUrl = resolvedDemoUrl
        )
    }

    fun isUpdateAvailable(currentVersionCode: Int, remote: OtaReleaseInfo): Boolean =
        remote.versionCode > currentVersionCode

    fun isSafeHttpsUrl(url: String): Boolean =
        url.startsWith("https://", ignoreCase = true) && url.length > 10 && !url.any { it.isWhitespace() }
}

/**
 * Vérificateur et téléchargeur OTA 100 % à la demande (zéro service en arrière-plan).
 * Lit `version.json` sur GitHub Releases uniquement quand l'utilisateur clique dans les réglages.
 */
object OtaUpdater {

    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000
    private const val MAX_APK_BYTES = 60L * 1024L * 1024L
    private const val MAX_REDIRECTS = 6

    sealed class CheckResult {
        data class UpToDate(val currentVersionName: String, val remoteVersionName: String?) : CheckResult()
        data class UpdateAvailable(val release: OtaReleaseInfo) : CheckResult()
        data class Error(val message: String) : CheckResult()
    }

    enum class InstallLaunchResult {
        LAUNCHED,
        NEEDS_PERMISSION,
        FAILED
    }

    fun checkForUpdate(
        flavorId: String = LauncherConfig.FLAVOR_ID,
        currentVersionCode: Int = BuildConfig.VERSION_CODE,
        currentVersionName: String = BuildConfig.VERSION_NAME,
        endpointUrl: String = OtaUpdateParser.DEFAULT_VERSION_JSON_URL
    ): CheckResult {
        val conn = runCatching { openHttpsFollowingRedirects(endpointUrl) }.getOrElse { err ->
            return CheckResult.Error(err.message ?: "Impossible de joindre GitHub Releases")
        }
        return try {
            val code = conn.responseCode
            if (code !in 200..299) {
                return CheckResult.Error(
                    if (code == 404) "Aucune release publiée (version.json introuvable)"
                    else "Erreur serveur HTTP $code"
                )
            }
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val info = OtaUpdateParser.parseReleaseInfo(body, flavorId)
                ?: return CheckResult.Error("Format version.json invalide")
            if (OtaUpdateParser.isUpdateAvailable(currentVersionCode, info)) {
                CheckResult.UpdateAvailable(info)
            } else {
                CheckResult.UpToDate(currentVersionName, info.versionName)
            }
        } catch (t: Throwable) {
            CheckResult.Error(t.message ?: "Erreur lors de la vérification")
        } finally {
            conn.disconnect()
        }
    }

    fun downloadApk(
        context: Context,
        apkUrl: String,
        onProgress: (Int) -> Unit
    ): Result<File> = runCatching {
        require(OtaUpdateParser.isSafeHttpsUrl(apkUrl)) { "URL APK non sécurisée" }
        val otaDir = File(context.cacheDir, "ota").apply {
            if (!exists()) mkdirs()
        }
        val destFile = File(otaDir, "update.apk")
        val tmpFile = File(otaDir, "update.apk.tmp")
        if (tmpFile.exists()) tmpFile.delete()

        val conn = openHttpsFollowingRedirects(apkUrl)
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("Téléchargement impossible (HTTP $code)")
            }
            val totalBytes = conn.contentLengthLong
            if (totalBytes > MAX_APK_BYTES) {
                throw IllegalArgumentException("APK trop volumineux")
            }
            var downloaded = 0L
            var lastPct = -1
            conn.inputStream.use { input ->
                FileOutputStream(tmpFile).use { out ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        downloaded += n
                        if (downloaded > MAX_APK_BYTES) {
                            throw IllegalArgumentException("APK trop volumineux")
                        }
                        out.write(buf, 0, n)
                        if (totalBytes > 0L) {
                            val pct = ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                            if (pct != lastPct) {
                                lastPct = pct
                                onProgress(pct)
                            }
                        }
                    }
                }
            }
            if (downloaded < 10_000L) {
                throw IllegalStateException("Fichier APK incomplet")
            }
            if (destFile.exists()) destFile.delete()
            if (!tmpFile.renameTo(destFile)) {
                tmpFile.copyTo(destFile, overwrite = true)
                tmpFile.delete()
            }
            onProgress(100)
            destFile
        } catch (t: Throwable) {
            tmpFile.delete()
            throw t
        } finally {
            conn.disconnect()
        }
    }

    fun launchApkInstall(context: Context, apkFile: File): InstallLaunchResult {
        if (!apkFile.isFile || apkFile.length() <= 0L) return InstallLaunchResult.FAILED
        if (!context.packageManager.canRequestPackageInstalls()) {
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(permIntent) }
            return InstallLaunchResult.NEEDS_PERMISSION
        }
        return runCatching {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(installIntent)
            InstallLaunchResult.LAUNCHED
        }.getOrDefault(InstallLaunchResult.FAILED)
    }

    private fun openHttpsFollowingRedirects(initialUrl: String): HttpURLConnection {
        var currentUrl = initialUrl
        repeat(MAX_REDIRECTS) {
            require(OtaUpdateParser.isSafeHttpsUrl(currentUrl)) { "URL non HTTPS refusée" }
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("User-Agent", "OLED-TV-Launcher/${BuildConfig.VERSION_NAME}")
            }
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw IllegalStateException("Redirection invalide ($code)")
                }
                currentUrl = URL(URL(currentUrl), location).toString()
            } else {
                return conn
            }
        }
        throw IllegalStateException("Trop de redirections")
    }
}
