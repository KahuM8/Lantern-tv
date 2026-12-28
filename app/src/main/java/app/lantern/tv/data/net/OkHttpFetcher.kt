package app.lantern.tv.data.net

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

class OkHttpFetcher(
    client: OkHttpClient,
    private val maxBytes: Long = 8L * 1024 * 1024,
) : HttpFetcher {
    // The overall deadline applies to small JSON calls only. The shared client must not have one,
    // because the player uses it for downloads that legitimately run for minutes.
    private val client = client.newBuilder().callTimeout(20, TimeUnit.SECONDS).build()

    override suspend fun get(url: String, headers: Map<String, String>): String {
        val request = Request.Builder().url(url).apply {
            headers.forEach { (name, value) -> header(name, value) }
        }.build()
        val call = client.newCall(request)
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching { response.use { it.readText() } }
                    if (!continuation.isActive) return
                    result.fold(continuation::resume, continuation::resumeWithException)
                }
            })
        }
    }

    private fun Response.readText(): String {
        val host = request.url.host
        if (!isSuccessful) throw HttpStatusException(code, host)
        val source = body.source()
        // request() returns true only if more than the limit is available.
        if (source.request(maxBytes + 1)) throw ResponseTooLargeException(host)
        return source.readUtf8()
    }
}
