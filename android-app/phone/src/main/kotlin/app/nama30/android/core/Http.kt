package app.nama30.android.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** The result, or nothing when it failed. A cancelled job still stops. */
suspend fun <T> attempt(work: suspend () -> T): T? = try { work() } catch (error: CancellationException) { throw error } catch (_: Exception) { null }

suspend fun OkHttpClient.send(request: Request): Response = suspendCancellableCoroutine { continuation ->
    val call = newCall(request)
    continuation.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)
        override fun onResponse(call: Call, response: Response) = continuation.resume(response) { _, late, _ -> late.close() }
    })
}

object Http {
    /** For public lists (trending, JustWatch, Wikipedia). No account detail goes through it. */
    val open: OkHttpClient by lazy {
        OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).callTimeout(40, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().header("User-Agent", System.getProperty("http.agent") ?: "Mozilla/5.0 (Linux; Android)").build())
            }.build()
    }
    /** For 30nama and its files: a redirect could carry the account to another server. */
    val strict: OkHttpClient by lazy {
        OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS).build()
    }

    suspend fun json(request: Request, seconds: Long = 15): J = withContext(Dispatchers.IO) {
        val client = open.newBuilder().callTimeout(seconds, TimeUnit.SECONDS).build()
        client.send(request).use { response ->
            if (response.code != 200) throw IOException("HTTP ${response.code}")
            J.parse(response.body.string()) ?: throw IOException("Unreadable answer")
        }
    }
    suspend fun json(url: String, seconds: Long = 15): J = json(Request.Builder().url(url).build(), seconds)
}
