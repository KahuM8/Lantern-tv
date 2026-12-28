package app.lantern.tv.data.net

import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.URLEncoder
import java.net.UnknownHostException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** The only network surface the data layer depends on, so it can be tested without Android. */
fun interface HttpFetcher {
    /** Returns the response body, or throws [IOException] (a [HttpStatusException] for non-2xx). */
    suspend fun get(url: String, headers: Map<String, String>): String
}

suspend fun HttpFetcher.get(url: String): String = get(url, emptyMap())

/** Deliberately carries only the host: request URLs can contain API keys or addon tokens. */
class HttpStatusException(val code: Int, host: String) : IOException("HTTP $code from $host")

class ResponseTooLargeException(host: String) : IOException("Response from $host is too large")

/** Tolerant JSON: public APIs add fields and send unexpected nulls. */
@OptIn(ExperimentalSerializationApi::class)
val LenientJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    explicitNulls = false
    isLenient = true
}

fun urlEncode(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

fun Throwable.userMessage(): String = when (this) {
    is HttpStatusException -> when (code) {
        401, 403 -> "Access was refused. Check the API key or addon URL."
        404 -> "Not found on the server."
        429 -> "Too many requests. Wait a moment and try again."
        in 500..599 -> "The server is having problems. Try again shortly."
        else -> "The server returned an error ($code)."
    }
    is UnknownHostException -> "Can't reach the server. Check your internet connection."
    is ConnectException -> "The server refused the connection."
    is SocketTimeoutException -> "The server took too long to respond."
    is SerializationException -> "The server sent a response this app can't read."
    is ResponseTooLargeException -> "The server sent more data than expected."
    is IllegalArgumentException -> message ?: "That isn't valid."
    else -> "Couldn't load this. Check your connection and try again."
}

/**
 * Enforces both a minimum gap between calls and a cap per window. Callers queue in order.
 */
class RateLimiter(
    private val minSpacingMs: Long,
    private val maxPerWindow: Int,
    private val windowMs: Long = 60_000,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private val mutex = Mutex()
    private val recent = ArrayDeque<Long>()

    suspend fun acquire() = mutex.withLock {
        while (true) {
            val time = now()
            while (recent.isNotEmpty() && time - recent.first() >= windowMs) recent.removeFirst()
            val spacingWait = recent.lastOrNull()?.let { it + minSpacingMs - time } ?: 0
            val windowWait = if (recent.size >= maxPerWindow) recent.first() + windowMs - time else 0
            val wait = maxOf(spacingWait, windowWait)
            if (wait <= 0) break
            delay(wait)
        }
        recent.addLast(now())
    }
}

/** Small in-memory LRU cache with expiry. Nothing is written to disk. */
class TtlCache<K : Any, V : Any>(
    private val ttlMs: Long,
    private val maxEntries: Int,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private class Entry<V>(val value: V, val storedAt: Long)

    private val mutex = Mutex()
    private val entries = object : LinkedHashMap<K, Entry<V>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, Entry<V>>): Boolean =
            size > maxEntries
    }

    suspend fun getOrLoad(key: K, load: suspend () -> V): V {
        mutex.withLock {
            entries[key]?.takeIf { now() - it.storedAt < ttlMs }?.let { return it.value }
        }
        val value = load()
        mutex.withLock { entries[key] = Entry(value, now()) }
        return value
    }
}
