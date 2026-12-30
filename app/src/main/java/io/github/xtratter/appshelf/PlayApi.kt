package io.github.xtratter.appshelf

import android.content.Context
import android.net.Uri
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

// The connection, the registration of the phone and the sending are taken from Zero Apps
// (https://github.com/AbsoluteXYZero/ZeroApps, GPL-3.0-or-later), which is based on AppShelf. Of its requests only the
// two for the details of apps are here: AppShelf asks for nothing else.

/**
 * The requests to Google Play that asking for categories needs. This is the interface of the Play Store app, which
 * Google does not offer to others: it can change. All requests block, so call them from a worker thread, and only when
 * the user has asked for it.
 */
internal class PlayApi(ctx: Context) {
    private companion object {
        const val BASE = "https://android.clients.google.com"
        const val FDFE = "$BASE/fdfe"
        const val PROTOBUF = "application/x-protobuf"
        const val PAYLOAD_DEVICE_CONFIG = 28
    }

    /** Called every second while waiting because Play asked to slow down, with the seconds that are left; 0 — going on. */
    var onWait: (Int) -> Unit = {}
    /** Has the user stopped the run? Asked while waiting. */
    var stopped: () -> Boolean = { false }
    /** Play has asked to slow down in this run: the caller should leave more time between requests. */
    @Volatile var limited = false
        private set

    private val account = PlayAccount(ctx)
    private val profile = DeviceProfile(ctx.applicationContext)
    @Volatile private var token = ""

    /** For the log: as which Play Store the requests are made. */
    val client: String get() = profile.client

    /** Get a token and, the first time only, register the phone with Google Play. */
    fun connect() {
        token = account.token()
        if (account.deviceId.isEmpty()) checkIn()
        if (account.configToken.isEmpty()) uploadDeviceConfig()
    }

    private fun checkIn() {
        val headers = mapOf("app" to "com.google.android.gms", "User-Agent" to profile.checkInUserAgent)
        val reply = ProtoMessage(send("$BASE/checkin", headers, profile.checkInRequest().bytes()))
        val id = reply.number(7)
        if (id == 0L) throw PlayException("Google did not register this phone", kind = PlayException.Kind.NOT_REGISTERED)
        account.saveDevice(java.lang.Long.toHexString(id), reply.text(12))
    }

    private fun uploadDeviceConfig() {
        val request = ProtoWriter().message(1, profile.configuration())
        val config = PlayCategory.payload(call("uploadDeviceConfig", request.bytes())).message(PAYLOAD_DEVICE_CONFIG)?.text(1).orEmpty()
        if (config.isEmpty()) throw PlayException("Google did not accept the phone description", kind = PlayException.Kind.NO_PROFILE)
        account.saveConfigToken(config)
    }

    /** The details of several apps in one request. Pass app package names only: one other id makes the server reject it all. */
    fun bulk(packages: List<String>): ProtoMessage =
        PlayCategory.payload(call("bulkDetails", ProtoWriter().texts(1, packages.sorted()).flag(3, true).bytes()))

    /** The details of one app: the reply for several has less in it. Null — Play does not have the app. */
    fun details(pkg: String): ProtoMessage? = try {
        PlayCategory.payload(call("details?doc=" + Uri.encode(pkg), null))
    } catch (e: PlayException) {
        if (e.code == 404) null else throw e
    }

    /** The category of one app; null — Play does not have the app. */
    fun category(pkg: String): String? = details(pkg)?.let { PlayCategory.single(it) }

    /** Send a request with the account's token. Without a [body], it is a GET request. */
    private fun call(path: String, body: ByteArray?): ByteArray {
        val used = token
        try {
            return send("$FDFE/$path", playHeaders(), body)
        } catch (e: PlayException) {
            if (e.code != 401 && e.code != 403) throw e
            // The token has expired: get a new one and try one more time.
            if (token == used) {
                account.invalidate(used)
                token = account.token()
            }
            return send("$FDFE/$path", playHeaders(), body)
        }
    }

    private fun playHeaders(): Map<String, String> {
        // in English: the reply may have the name of the category, and only the English names are known here
        val headers = profile.headers(Locale.US).toMutableMap()
        headers["Authorization"] = "GoogleLogin auth=$token"
        headers["X-DFE-Device-Id"] = account.deviceId
        if (account.consistencyToken.isNotEmpty())
            headers["X-DFE-Device-Checkin-Consistency-Token"] = account.consistencyToken
        if (account.configToken.isNotEmpty()) headers["X-DFE-Device-Config-Token"] = account.configToken
        return headers
    }

    /**
     * Send, and try again where that helps. When Play says «too many requests», wait as long as it asks, or longer each
     * time ([PlayCategory.wait]), a few times. Its servers also fail for a moment with another HTTP 5xx now and then, and
     * the same request works right after: one more try for that.
     */
    private fun send(url: String, headers: Map<String, String>, body: ByteArray?): ByteArray {
        var attempt = 0
        var again = true
        while (true) {
            try {
                return sendOnce(url, headers, body)
            } catch (e: PlayException) {
                if (PlayCategory.limited(e.code)) {
                    limited = true
                    val seconds = PlayCategory.wait(attempt++, e.retryAfter) ?: throw e
                    for (left in seconds downTo 1) {
                        if (stopped()) throw PlayStopped()
                        onWait(left)
                        Thread.sleep(1_000)
                    }
                    onWait(0)
                } else if (e.code in 500..599 && again) {
                    again = false
                    Thread.sleep(2_000)
                } else throw e
            }
        }
    }

    private fun sendOnce(url: String, headers: Map<String, String>, body: ByteArray?): ByteArray {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 60_000
            for ((name, value) in headers) connection.setRequestProperty(name, value)
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", PROTOBUF)
                connection.setFixedLengthStreamingMode(body.size)
                connection.outputStream.use { it.write(body) }
            }
            val code = connection.responseCode
            if (code in 200..299) return connection.inputStream.use { it.readBytes() }
            val reply = connection.errorStream?.use { it.readBytes() } ?: ByteArray(0)
            val message = PlayCategory.serverMessage(reply)
            val retryAfter = PlayCategory.retryAfter(connection.getHeaderField("Retry-After"))
            if (message.isNotEmpty()) throw PlayException(message, code, retryAfter = retryAfter)
            throw PlayException("Google Play refused the request", code, PlayException.Kind.REFUSED, retryAfter)
        } finally {
            connection.disconnect()
        }
    }
}
