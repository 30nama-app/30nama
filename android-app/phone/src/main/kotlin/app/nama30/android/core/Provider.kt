package app.nama30.android.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CancellationException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.coroutines.Continuation
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlin.math.max
import kotlin.math.min

sealed class ProviderError(message: String) : Exception(message) {
    class Unavailable : ProviderError("30nama is currently unreachable. Please try again.")
    class Blocked : ProviderError("30nama rejected the connection (HTTP 403). Please retry later.")
    class InvalidResponse : ProviderError("30nama returned an unexpected response.")
    class Rejected : ProviderError("30nama could not complete this request.")
    class AccessRequired : ProviderError("This action requires an eligible 30nama account or subscription. Please retry if necessary.")
    class Expired : ProviderError("Your 30nama session has expired. Please sign in.")
    class SessionChanged : ProviderError("The account changed. Please try again.")
    class RateLimited(val wait: Double) : ProviderError("30nama is busy. Please try again shortly.")
    class Server : ProviderError("30nama is temporarily unavailable.")
    class NoPlaybackSources : ProviderError("30nama did not return any playback sources for this title.")
}

/** What to tell the person. Connection errors carry server names, so they get a plain sentence. */
val Throwable.readable: String get() = if (this is ProviderError) message.orEmpty() else if (this is IOException) "Check your internet connection and try again." else message ?: "Something went wrong."

/** Talks to 30nama. All state is touched on the main thread only. */
class Provider {
    private val hosts = listOf("https://world.hana-api.com/api/v2", "https://ir.kazem-api.com/api/v2")
    private val discovery = listOf(
        "https://pub-ac69cf865ce145f8b4c1ed87dc2a9fb7.r2.dev/sdk-endpoint.json",
        "https://30update.s3.ir-thr-at1.arvanstorage.ir/sdk-endpoint.json",
    )
    // Public upstream WebTV client identifier, separate from account credentials.
    private val publicKey = "83hRzBabjDnuv9SmV2GFaftpxjhZSHXYe7UnBuX5DdANdpzPvXu46jvKZHPb97As"
    private val http = Http.strict.newBuilder().callTimeout(25, TimeUnit.SECONDS).build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var host: String? = null
    private var discovering: Deferred<String>? = null
    private var active = 0
    private var activeBackground = 0
    private val coreWaiters = ArrayDeque<Continuation<Unit>>()
    private val backgroundWaiters = ArrayDeque<Continuation<Unit>>()
    private var nextRequest = 0L
    private val cache = LinkedHashMap<String, Pair<Long, J>>()
    private var language = "en"
    private var token = ""
    private var generation = 0

    fun configure(token: String, language: String) {
        if (this.token == token && this.language == language) return
        this.token = token
        this.language = language
        generation++
        cache.clear()
    }
    fun clearCache() = cache.clear()

    private suspend fun acquire(background: Boolean) {
        if (active < 2 && coreWaiters.isEmpty() && (!background || activeBackground < 1)) {
            active++
            if (background) activeBackground++
        } else suspendCoroutine { (if (background) backgroundWaiters else coreWaiters).addLast(it) }
    }
    private fun release(background: Boolean) {
        active--
        if (background) activeBackground--
        if (coreWaiters.isNotEmpty()) {
            active++
            coreWaiters.removeFirst().resume(Unit)
        } else if (activeBackground < 1 && backgroundWaiters.isNotEmpty()) {
            active++
            activeBackground++
            backgroundWaiters.removeFirst().resume(Unit)
        }
    }

    /**
     * 30nama answers a search with an apostrophe in it with a server error, and finds names by any part of them.
     * So it is asked for the longest part without one: "s Speech" finds The King's Speech.
     */
    private fun searchable(query: String): String {
        val parts = query.split(*"'’‘ʼ`´\"“”".toCharArray()).map { it.trim() }
        if (parts.size < 2) return query
        // Of two equal parts the later one says more: "Speech" rather than "King".
        return parts.reversed().maxBy { it.replace(Regex("^(the|an?)\\s+", RegexOption.IGNORE_CASE), "").length }.ifEmpty { query }
    }

    private fun form(fields: Map<String, String>): String {
        fun encode(text: String) = URLEncoder.encode(text, "UTF-8").replace("+", "%20").replace("*", "%2A").replace("%7E", "~")
        return fields.toSortedMap().entries.joinToString("&") { encode(it.key) + "=" + encode(it.value) }
    }

    private suspend fun raw(host: String, action: String, fields: Map<String, String>, token: String, language: String): J = withContext(Dispatchers.IO) {
        if (host !in hosts) throw ProviderError.Unavailable()
        val request = Request.Builder().url("$host/action/$action")
            .post(form(fields).toByteArray().toRequestBody("application/x-www-form-urlencoded".toMediaType()))
            .header("c-api-key", publicKey).header("c-token", token).header("c-version-number", "1.0.0").header("c-language", language).build()
        http.send(request).use { response ->
            when {
                response.code == 403 -> throw ProviderError.Blocked()
                response.code == 429 -> throw ProviderError.RateLimited(min(10.0, response.header("Retry-After")?.toDoubleOrNull() ?: 1.0))
                response.code >= 500 -> throw ProviderError.Server()
                response.code !in 200..299 -> throw ProviderError.InvalidResponse()
            }
            val envelope = J.parse(response.body.string()) ?: throw ProviderError.InvalidResponse()
            if (!envelope["success"].truth) {
                val message = envelope["msg"].text.lowercase()
                if (token.isNotEmpty() && ("login required" in message || "وارد حساب کاربری" in message)) throw ProviderError.Expired()
                throw ProviderError.Rejected()
            }
            envelope["result"]
        }
    }

    /** The first non-empty answer of several attempts made at the same time. */
    private suspend fun <A, B : Any> race(items: List<A>, work: suspend (A) -> B?): B? = coroutineScope {
        val answers = Channel<B?>(items.size)
        val jobs = items.map { item -> launch { answers.send(work(item)) } }
        var result: B? = null
        for (index in items.indices) { result = answers.receive(); if (result != null) break }
        jobs.forEach { it.cancel() }
        result
    }

    private suspend fun discover(language: String): String {
        val listed = race(discovery) { address ->
            attempt {
                withTimeoutOrNull(6000) { http.send(Request.Builder().url(address).build()).use { J.parse(it.body.string()) } }
                    ?.array?.map { it["host"].text }?.filter { it in hosts }?.ifEmpty { null }
            }
        }.orEmpty()
        var blocked = false
        return race((listed + hosts).distinct()) { candidate ->
            try { raw(candidate, "test", emptyMap(), "", language); candidate }
            catch (error: CancellationException) { throw error }
            catch (_: ProviderError.Blocked) { blocked = true; null }
            catch (_: Exception) { null }
        } ?: throw if (blocked) ProviderError.Blocked() else ProviderError.Unavailable()
    }

    private suspend fun endpoint(): String {
        host?.let { return it }
        val task = discovering ?: scope.async { discover(language) }.also { discovering = it }
        try { return task.await().also { host = it } } finally { if (task.isCompleted && discovering === task) discovering = null }
    }

    suspend fun request(action: String, fields: Map<String, String> = emptyMap(), ttl: Int = 0, retry: Boolean = true,
                        guest: Boolean = false, background: Boolean = false): J = withContext(Dispatchers.Main.immediate) {
        val fields = if (action == "search") fields.mapValues { if (it.key == "query") searchable(it.value) else it.value } else fields
        val epoch = generation
        val credential = if (guest) "" else token
        val language = language
        val key = (if (guest) "guest:" else "account:") + action + "?" + form(fields)
        if (ttl > 0) cache[key]?.let { if (System.currentTimeMillis() - it.first < ttl * 1000L) return@withContext it.second }
        val endpoint = endpoint()
        var attempt = 0
        while (true) {
            coroutineContext.ensureActive()
            acquire(background)
            var problem: Exception
            try {
                coroutineContext.ensureActive() // scrolled past while it waited: it takes no turn
                val start = max(nextRequest, System.currentTimeMillis())
                nextRequest = start + 100
                delay(max(0, start - System.currentTimeMillis()))
                if (generation != epoch) throw ProviderError.SessionChanged()
                val result = raw(endpoint, action, fields, credential, language)
                if (generation != epoch) throw ProviderError.SessionChanged()
                if (ttl > 0) {
                    if (cache.size >= 100) cache.minByOrNull { it.value.first }?.let { cache.remove(it.key) }
                    cache[key] = System.currentTimeMillis() to result
                }
                return@withContext result
            } catch (error: CancellationException) { throw error } catch (error: Exception) { problem = error } finally { release(background) }
            if (generation != epoch) throw ProviderError.SessionChanged()
            val wait = when (problem) {
                is ProviderError.RateLimited -> max(problem.wait, if (attempt == 0) 1.0 else 3.0)
                is ProviderError.Server, is IOException -> if (attempt == 0) 1.0 else 3.0
                else -> throw problem
            }
            if (problem is ProviderError.RateLimited) nextRequest = max(nextRequest, System.currentTimeMillis() + (wait * 1000).toLong())
            if (!retry || attempt >= 2) {
                if (retry && problem is IOException) host = null
                throw problem
            }
            nextRequest = max(nextRequest, System.currentTimeMillis() + (wait * 1000).toLong())
            delay((wait * 1000).toLong())
            attempt++
        }
        @Suppress("UNREACHABLE_CODE") throw ProviderError.Unavailable()
    }
}
