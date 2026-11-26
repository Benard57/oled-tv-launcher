package com.oledtv.launcher

import android.content.Context
import android.os.Handler
import android.os.Looper
import fi.iki.elonen.NanoHTTPD
import java.io.File
import java.io.FileOutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom

/**
 * Mini-serveur HTTP local embarqué pour recevoir une photo depuis le téléphone sur le Wi-Fi local.
 * Aucun cloud, aucun service persistant : démarré uniquement quand la modale QR est ouverte.
 */
class LocalUploadServer private constructor(
    private val context: Context,
    port: Int,
    private val listener: Listener
) : NanoHTTPD(port) {

    interface Listener {
        fun onPageOpened()
        fun onUploadProgress(progress: Float)
        fun onUploadReceived(tempFile: File)
        fun onUploadError(message: String)
    }

    enum class State { WAITING, OPENED, UPLOADING, RECEIVED, EXPIRED }

    companion object {
        private const val TOKEN_TTL_MS = 5 * 60 * 1000L
        private const val MAX_UPLOAD_BYTES = 40L * 1024L * 1024L
        private val UPLOAD_PATH_REGEX = Regex("^/u/([0-9a-f]{32})(/upload)?/?$")

        fun startOnAvailablePort(context: Context, listener: Listener): LocalUploadServer {
            var lastError: Throwable? = null
            for (port in 8765..8775) {
                val server = LocalUploadServer(context, port, listener)
                try {
                    server.start(SOCKET_READ_TIMEOUT, false)
                    return server
                } catch (t: Throwable) {
                    lastError = t
                    runCatching { server.stop() }
                }
            }
            throw IllegalStateException("Impossible de démarrer le serveur HTTP local", lastError)
        }

        fun findLocalIpAddress(): String? {
            val candidates = ArrayList<Pair<String, Int>>()
            val ifaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull() ?: return null
            while (ifaces.hasMoreElements()) {
                val ni = ifaces.nextElement()
                val name = ni.name.orEmpty().lowercase()
                if (!runCatching { ni.isUp }.getOrDefault(false)) continue
                if (runCatching { ni.isLoopback }.getOrDefault(true)) continue
                if (Regex("dummy|tun|tap|rmnet|p2p|veth|docker").containsMatchIn(name)) continue
                val addrs = ni.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr !is Inet4Address || addr.isLoopbackAddress) continue
                    val ip = addr.hostAddress ?: continue
                    var score = when {
                        ip.startsWith("192.168.") -> 3
                        ip.startsWith("10.") -> 2
                        ip.startsWith("172.") -> 1
                        else -> 0
                    }
                    if (name.startsWith("wlan") || name.startsWith("wifi")) score += 2
                    else if (name.startsWith("eth")) score += 1
                    candidates.add(ip to score)
                }
            }
            return candidates.maxByOrNull { it.second }?.first
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val rng = SecureRandom()
    private val mobileHtml: String by lazy {
        context.assets.open("mobile.html").bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    @Volatile
    var token: String = ""
        private set

    @Volatile
    var expiresAt: Long = 0L
        private set

    @Volatile
    var state: State = State.EXPIRED
        private set

    fun issueNewToken(): String {
        val bytes = ByteArray(16)
        rng.nextBytes(bytes)
        val hex = bytes.joinToString("") { "%02x".format(it) }
        token = hex
        expiresAt = System.currentTimeMillis() + TOKEN_TTL_MS
        state = State.WAITING
        return hex
    }

    fun isExpired(): Boolean {
        if (state == State.RECEIVED || state == State.UPLOADING) return false
        if (System.currentTimeMillis() > expiresAt) {
            state = State.EXPIRED
            return true
        }
        return state == State.EXPIRED
    }

    override fun serve(session: IHTTPSession): Response {
        val m = UPLOAD_PATH_REGEX.matchEntire(session.uri)
            ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Introuvable")

        val reqToken = m.groupValues[1]
        val isUpload = m.groupValues[2].isNotEmpty()
        val usable = reqToken == token && !isExpired() && (state == State.WAITING || state == State.OPENED)

        if (session.method == Method.GET && !isUpload) {
            if (!usable) {
                val msg = if (reqToken == token && state == State.RECEIVED) {
                    "Photo déjà envoyée."
                } else {
                    "Ce QR code a expiré."
                }
                return newFixedLengthResponse(Response.Status.GONE, "text/html; charset=utf-8", expiredPageHtml(msg))
            }
            state = State.OPENED
            mainHandler.post { listener.onPageOpened() }
            return newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", mobileHtml).apply {
                addHeader("Cache-Control", "no-store")
            }
        }

        if (session.method == Method.POST && isUpload) {
            if (!usable) {
                return newFixedLengthResponse(
                    Response.Status.GONE,
                    "text/plain; charset=utf-8",
                    "Ce QR code a expiré, régénère-le sur la TV."
                )
            }
            val mime = (session.headers["content-type"] ?: "").substringBefore(';').trim().lowercase()
            if (!mime.startsWith("image/")) {
                return newFixedLengthResponse(
                    Response.Status.UNSUPPORTED_MEDIA_TYPE,
                    "text/plain; charset=utf-8",
                    "Seules les images sont acceptées."
                )
            }
            val contentLength = session.headers["content-length"]?.toLongOrNull() ?: -1L
            if (contentLength > MAX_UPLOAD_BYTES) {
                return newFixedLengthResponse(
                    Response.Status.PAYLOAD_TOO_LARGE,
                    "text/plain; charset=utf-8",
                    "Fichier trop volumineux (max 40 Mo)."
                )
            }

            state = State.UPLOADING
            val tmpFile = File(context.cacheDir, "incoming_upload.tmp")
            return try {
                val input = session.inputStream
                val buf = ByteArray(16 * 1024)
                var totalRead = 0L
                var lastReported = -1
                FileOutputStream(tmpFile).use { out ->
                    while (true) {
                        val toRead = if (contentLength > 0) {
                            minOf(buf.size.toLong(), contentLength - totalRead).toInt()
                        } else {
                            buf.size
                        }
                        if (toRead <= 0) break
                        val n = input.read(buf, 0, toRead)
                        if (n <= 0) break
                        totalRead += n
                        if (totalRead > MAX_UPLOAD_BYTES) {
                            throw IllegalArgumentException("Fichier trop volumineux (max 40 Mo).")
                        }
                        out.write(buf, 0, n)
                        if (contentLength > 0) {
                            val pct = ((totalRead * 100L) / contentLength).toInt().coerceIn(0, 100)
                            if (pct != lastReported) {
                                lastReported = pct
                                mainHandler.post { listener.onUploadProgress(pct / 100f) }
                            }
                        }
                    }
                }
                state = State.RECEIVED
                mainHandler.post { listener.onUploadReceived(tmpFile) }
                newFixedLengthResponse(Response.Status.OK, "text/plain; charset=utf-8", "OK")
            } catch (e: Exception) {
                state = State.OPENED
                tmpFile.delete()
                val err = e.message ?: "Erreur lors de la réception"
                mainHandler.post { listener.onUploadError(err) }
                newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain; charset=utf-8", err)
            }
        }

        return newFixedLengthResponse(Response.Status.METHOD_NOT_ALLOWED, MIME_PLAINTEXT, "Method not allowed")
    }

    private fun expiredPageHtml(msg: String): String =
        """<!DOCTYPE html><html lang="fr"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">""" +
            """<body style="margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;background:#05050b;color:#f4f5f7;font:17px -apple-system,Segoe UI,Roboto,sans-serif;text-align:center;padding:24px">""" +
            """<div><div style="font-size:44px;margin-bottom:12px">⌛</div><b>$msg</b><p style="color:#999">Ouvre à nouveau « Importer une photo depuis mon téléphone » sur la TV pour obtenir un nouveau QR code.</p></div></body></html>"""
}
