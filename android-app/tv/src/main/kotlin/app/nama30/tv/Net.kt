package app.nama30.tv

import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Does the page's requests to other servers, which a web page itself is not allowed to read. */
class Net(private val agent: String, private val tell: (String, JSONObject) -> Unit) {
    private val open = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
    /** For 30nama: a redirect could carry the account to another server. */
    private val strict = open.newBuilder().followRedirects(false).followSslRedirects(false).build()
    /** OpenAI thinks for up to two minutes before it answers. */
    private val patient = strict.newBuilder().readTimeout(125, TimeUnit.SECONDS).build()
    private val calls = ConcurrentHashMap<String, Call>()
    private val answers = ConcurrentHashMap<String, Response>()
    private val timer = Executors.newSingleThreadScheduledExecutor()

    fun start(message: JSONObject) {
        val id = message.getString("id")
        fun fail(reason: String) = tell("answer", JSONObject().put("id", id).put("error", reason))
        val request = try {
            val headers = message.getJSONObject("headers")
            val body = if (message.isNull("body")) null else message.getString("body").toByteArray().toRequestBody()
            Request.Builder().url(message.getString("url")).method(message.getString("method"), body).header("User-Agent", agent)
                .apply { headers.keys().forEach { header(it, headers.getString(it)) } }.build()
        } catch (_: Exception) { return fail("Unreadable address") }
        if (!request.url.isHttps) return fail("Only secure addresses")
        val call = (if (request.url.host == "api.openai.com") patient else if (message.optBoolean("strict")) strict else open).newCall(request)
        calls[id] = call
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                calls.remove(id)
                fail("Network error")
            }
            override fun onResponse(call: Call, response: Response) {
                if (response.isRedirect) { response.close(); calls.remove(id); return fail("Redirected") }
                answers[id] = response
                if (call.isCanceled()) return cancel(id)
                val headers = JSONObject()
                response.headers.forEach { (name, value) -> headers.put(name.lowercase(), value) }
                tell("answer", JSONObject().put("id", id).put("status", response.code).put("url", response.request.url.toString()).put("headers", headers))
                // An answer that the page never reads must not keep its connection.
                timer.schedule({ answers.remove(id)?.let { it.close(); calls.remove(id) } }, 60, TimeUnit.SECONDS)
            }
        })
    }
    /** The content of an answer, once. */
    fun content(id: String): InputStream? = answers.remove(id)?.let { response ->
        calls.remove(id)
        response.body.byteStream()
    }
    fun cancel(id: String) {
        calls.remove(id)?.cancel()
        answers.remove(id)?.close()
    }
    fun close() {
        calls.values.forEach { it.cancel() }
        calls.clear()
        timer.shutdownNow()
    }
}
