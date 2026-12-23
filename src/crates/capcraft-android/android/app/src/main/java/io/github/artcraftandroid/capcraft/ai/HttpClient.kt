package io.github.artcraftandroid.capcraft.ai

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * Lightweight zero-dependency HTTPS transport built on `HttpURLConnection`.
 *
 * Security notes:
 * - Never logs authorization headers, API keys, or request bodies.
 * - Caps response reads to 2 MB to protect 6 GB RAM devices from runaway payloads.
 * - Applies explicit connect & read timeouts and rejects cleartext `http://` endpoints.
 */
class UrlConnectionTransport(
    private val maxResponseBytes: Int = 2 * 1024 * 1024,
) : HttpTransport {
    override suspend fun execute(request: AiHttpRequest): AiHttpResponse {
        coroutineContext.ensureActive()
        if (!request.url.startsWith("https://")) {
            throw AiException(
                AiErrorKind.PERMISSION_DENIED,
                "Refusing non-HTTPS endpoint for security.",
            )
        }
        return withContext(Dispatchers.IO) {
            coroutineContext.ensureActive()
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(request.url).openConnection() as HttpURLConnection).apply {
                    requestMethod = request.method
                    connectTimeout = request.connectTimeoutMs
                    readTimeout = request.readTimeoutMs
                    instanceFollowRedirects = false
                    useCaches = false
                    for ((k, v) in request.headers) {
                        setRequestProperty(k, v)
                    }
                    if (request.body != null) {
                        doOutput = true
                        val bytes = request.body.encodeToByteArray()
                        setFixedLengthStreamingMode(bytes.size)
                        outputStream.use { it.write(bytes) }
                    }
                }
                val status = conn.responseCode
                val stream = if (status in 200..299) conn.inputStream else conn.errorStream
                val body = stream?.use { readCapped(it, maxResponseBytes) }.orEmpty()
                val headers = LinkedHashMap<String, String>()
                conn.headerFields?.forEach { (key, values) ->
                    if (!key.isNullOrBlank() && !values.isNullOrEmpty()) {
                        headers[key.lowercase()] = values.last()
                    }
                }
                AiHttpResponse(statusCode = status, body = body, headers = headers)
            } catch (e: SocketTimeoutException) {
                throw AiException(
                    AiErrorKind.TIMEOUT,
                    "The provider did not respond within ${request.readTimeoutMs / 1000}s.",
                    retryable = true,
                    cause = e,
                )
            } catch (e: UnknownHostException) {
                throw AiException(
                    AiErrorKind.OFFLINE,
                    "Cannot reach provider host — check your internet connection.",
                    retryable = false,
                    cause = e,
                )
            } catch (e: IOException) {
                coroutineContext.ensureActive()
                throw AiException(
                    AiErrorKind.SERVER_ERROR,
                    "Network error while contacting provider: ${e.message ?: "connection interrupted"}.",
                    retryable = true,
                    cause = e,
                )
            } finally {
                conn?.disconnect()
            }
        }
    }

    private fun readCapped(stream: InputStream, limit: Int): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = stream.read(buf)
            if (n <= 0) break
            val allow = (limit - total).coerceAtMost(n)
            if (allow > 0) {
                out.write(buf, 0, allow)
                total += allow
            }
            if (total >= limit) break
        }
        return out.toByteArray().decodeToString()
    }
}

class AndroidNetworkMonitor(context: Context) : NetworkStatus {
    private val appContext = context.applicationContext

    override fun isOnline(): Boolean = runCatching {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return true
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }.getOrDefault(false)
}
