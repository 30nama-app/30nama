package app.nama30.android.ask

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.nama30.android.App
import app.nama30.android.core.AppStore
import app.nama30.android.core.DAY
import app.nama30.android.core.Http
import app.nama30.android.core.J
import app.nama30.android.core.Opinion
import app.nama30.android.core.Post
import app.nama30.android.core.Prefs
import app.nama30.android.core.ProgressRecord
import app.nama30.android.core.TasteMark
import app.nama30.android.core.json
import app.nama30.android.core.obj
import app.nama30.android.core.readable
import app.nama30.android.core.send
import app.nama30.android.home.Discover
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.concurrent.TimeUnit

/**
 * The viewer's own OpenAI key. It is typed or pasted in this app, stays encrypted on this device and is sent to OpenAI only.
 * It is never shown again, never written to a log, and never passed to the TV or 30nama.
 */
object AskKey {
    private const val STORE = "openai-key-v1"
    private var known by mutableStateOf<Boolean?>(null)
    internal val value: String? get() = App.store.secrets.load(STORE)
    val saved: Boolean get() = known ?: (value != null).also { known = it }
    fun save(text: String): Boolean {
        val key = text.trim()
        if (!Regex("^sk-[A-Za-z0-9_-]{20,300}$").matches(key)) return false
        try { App.store.secrets.save(STORE, key) } catch (_: Exception) { return false }
        known = true
        return true
    }
    fun remove() { App.store.secrets.remove(STORE); known = false }
}

sealed class AskError(en: String, fa: String) : Exception(if (Prefs.language == "fa") fa else en) {
    class NoKey : AskError("Add your OpenAI key first.", "اول کلید OpenAI خود را اضافه کنید.")
    class BadKey : AskError("OpenAI did not accept this key. Replace it in Settings, AI.", "OpenAI این کلید را نپذیرفت. آن را در تنظیمات عوض کنید.")
    class NoCredit : AskError("This OpenAI key has no credit left, or reached its monthly limit.", "اعتبار این کلید OpenAI تمام شده یا به سقف ماهانه رسیده است.")
    class Busy : AskError("OpenAI is busy. Try again in a moment.", "OpenAI الان شلوغ است. کمی بعد دوباره امتحان کنید.")
    class Offline : AskError("Could not reach OpenAI. Check your internet connection.", "به OpenAI وصل نشد. اینترنت را بررسی کنید.")
    class Unclear : AskError("The answer was not usable. Try asking another way.", "جواب قابل استفاده نبود. جور دیگری بپرسید.")
    class None : AskError("30nama has none of the titles that fit.", "30nama هیچ‌کدام از عنوان‌های مناسب را ندارد.")
    class Unchecked : AskError("Could not check what 30nama has. Try again in a moment.", "بررسی 30nama انجام نشد. کمی بعد دوباره امتحان کنید.")
    class NoTaste : AskError("Like or watch a few titles first, so there is something to go by.", "اول چند عنوان را بپسندید یا ببینید تا سلیقه‌تان معلوم شود.")
    class TasteOff : AskError("Turn on Use My Taste first: Settings, AI, OpenAI Key.", "اول «استفاده از سلیقهٔ من» را روشن کنید: تنظیمات، هوش مصنوعی، کلید OpenAI.")
}

/** Everything that goes to OpenAI goes through here. It gets names of titles, never the account, a profile's name or a date. */
object AskOpenAI {
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    /** What AI is told. Taken from the iPhone app when this app is built, so the words are the same everywhere. */
    private var rules = J.Null
    fun open(context: Context) { rules = J.parse(context.assets.open("Rules.json").use { it.readBytes().decodeToString() }) ?: J.Null }

    /** Each profile has its own answer, shared with the TV. */
    val usesTaste get() = App.store.mine.taste?.on ?: true
    /** Sol chooses titles, where a better answer matters most. Luna, which costs a small part of that, describes a title and a taste. */
    const val SOL = "gpt-6.2-sol"
    const val LUNA = "gpt-6-luna"
    // The key must not follow a redirect to another address.
    private val http by lazy { Http.strict.newBuilder().readTimeout(120, TimeUnit.SECONDS).build() }

    class Idea(val listed: Discover.Listed, val reason: String)
    class Answer(val value: J, /** The pages it was looked up on. */ val sources: List<String>)
    fun user(text: String) = obj("role" to "user", "content" to text)
    val text = obj("type" to "string")
    val texts = obj("type" to "array", "items" to obj("type" to "string"))

    /** `rule`: ask, pick, title or know. */
    suspend fun raw(model: String, rule: String, input: List<JsonObject>, name: String, properties: Map<String, JsonObject>, effort: String, limit: Int, web: Boolean = false, persian: Boolean): Answer {
        val key = AskKey.value ?: throw AskError.NoKey()
        val schema = obj("type" to "object", "additionalProperties" to false, "required" to properties.keys.sorted(), "properties" to properties)
        val body = mutableMapOf<String, Any?>("model" to model, "store" to false, "instructions" to rules[rule].text.replace("%LANG%", if (persian) "Persian" else "English"), "input" to input,
            "reasoning" to obj("effort" to effort), "max_output_tokens" to limit,
            "text" to obj("format" to obj("type" to "json_schema", "name" to name, "strict" to true, "schema" to schema)))
        if (web) {
            body["tools"] = listOf(obj("type" to "web_search", "search_context_size" to "low"))
            body["max_tool_calls"] = 3
            body["include"] = listOf("web_search_call.action.sources")
        }
        val request = Request.Builder().url("https://api.openai.com/v1/responses").header("Authorization", "Bearer $key")
            .post(json(body).toString().toRequestBody("application/json".toMediaType())).build()
        val (code, value) = try {
            withContext(Dispatchers.IO) { http.send(request).use { it.code to (J.parse(it.body.string()) ?: J.Null) } }
        } catch (_: IOException) { throw AskError.Offline() }
        // OpenAI's own error texts can repeat part of the key, so they are never shown.
        when {
            code == 200 -> {}
            code == 401 || code == 403 -> throw AskError.BadKey()
            code == 429 -> throw if (value["error"]["code"].text == "insufficient_quota") AskError.NoCredit() else AskError.Busy()
            code >= 500 -> throw AskError.Busy()
            else -> throw AskError.Unclear()
        }
        val parts = value["output"].array.flatMap { it["content"].array }.filter { it["type"].text == "output_text" }
        val found = J.parse(parts.joinToString("") { it["text"].text })?.takeIf { it.fields.isNotEmpty() } ?: throw AskError.Unclear()
        val cited = parts.flatMap { it["annotations"].array }.map { it["url"].text }
        val read = value["output"].array.flatMap { it["action"]["sources"].array }.map { it["url"].text }
        return Answer(found, AIMine.links(if (cited.any { it.isNotEmpty() }) cited else read))
    }
    suspend fun send(rule: String, input: List<JsonObject>, extra: Pair<String, JsonObject>, effort: String, limit: Int, persian: Boolean): Pair<J, List<Idea>> {
        val title = obj("type" to "object", "additionalProperties" to false, "required" to listOf("title", "year", "series", "reason"),
            "properties" to obj("title" to text, "year" to obj("type" to "integer"), "series" to obj("type" to "boolean"), "reason" to text))
        val list = raw(SOL, rule, input, "titles", mapOf(extra, "titles" to obj("type" to "array", "items" to title)), effort, limit, persian = persian).value
        val ideas = list["titles"].array.filter { it["title"].text.isNotEmpty() }.map { Idea(Discover.Listed(it["title"].text, it["year"].int, it["series"].truth, ""), it["reason"].text.take(240)) }
        if (ideas.isEmpty()) throw AskError.Unclear()
        return list to ideas
    }

    fun called(post: Post): String {
        if (post.bareTitle.isEmpty()) return ""
        val marks = listOf(post.year.take(4), if (post.isSeries) "series" else "").filter { it.isNotEmpty() }
        return post.bareTitle.take(80) + if (marks.isEmpty()) "" else marks.joinToString(", ", " (", ")")
    }
    /** Given up at the start, and not only since yesterday. */
    private fun early(record: ProgressRecord): Boolean {
        if (record.duration <= 0 || record.updated <= 0 || System.currentTimeMillis() - record.updated <= 14 * DAY) return false
        return if (record.post.isSeries) (record.season.toIntOrNull() ?: 1) <= 1 && (record.episode.toIntOrNull() ?: 1) <= 1 && record.fraction < 0.6 else record.fraction < 0.3
    }
    /** The same as `person` with what the viewer wrote. */
    fun known(store: AppStore, past: List<String> = emptyList()) =
        listOf(person(store, past), store.mine.words?.text?.takeIf { it.isNotEmpty() }?.let { "In their own words: $it" }.orEmpty()).filter { it.isNotEmpty() }.joinToString("\n")
    /** What is known about the viewer: names only, newest first and not too many of them, because every word is paid for. */
    fun person(store: AppStore, past: List<String> = emptyList()): String {
        val marks = store.taste.marks.values.sortedByDescending { it.date }
        // Also what 30nama knows from other devices. When that was watched may be unknown, so it comes last.
        val elsewhere = if (store.onDeviceOnly) emptyList() else store.data.serverProgress.values.filter { it.id !in store.data.history && (it.id !in store.data.dismissed || store.resume(it.id) != null) }
        val history = (store.data.history.values + elsewhere).sortedByDescending { it.updated }
        val used = mutableSetOf<String>()
        val lines = mutableListOf<String>()
        fun line(name: String, posts: List<Post>, limit: Int) {
            val names = mutableListOf<String>()
            for (post in posts) if (names.size < limit && post.id !in used) called(post).takeIf { it.isNotEmpty() }?.let { used += post.id; names += it }
            if (names.isNotEmpty()) lines += name + ": " + names.joinToString("; ")
        }
        fun done(record: ProgressRecord) = !record.post.isSeries && record.finished
        val ended = history.filter(::done).map { it.id }.toSet()
        val rated = marks.filter { it.opinion != null }.map { it.post.id }.toSet()
        // Turned down after watching it says more than turned down unseen.
        fun seen(mark: TasteMark) = mark.watched || mark.post.id in ended
        line("Loved", marks.filter { it.opinion == Opinion.LOVE }.map { it.post } + Discover.favorites(store).filter { it.id !in rated }, 50)
        line("Liked", marks.filter { it.opinion == Opinion.LIKE }.map { it.post }, 50)
        line("Watched and disliked", marks.filter { it.opinion == Opinion.DISLIKE && seen(it) }.map { it.post }, 30)
        line("Not interested in", marks.filter { it.opinion == Opinion.DISLIKE && !seen(it) }.map { it.post } +
            store.taste.titles.values.sortedByDescending { it.date }.map { it.post }.filter { it.id !in ended && !store.isWatched(it.id) }, 30)
        line("Watched to the end", marks.filter { it.watched }.map { it.post } + history.filter(::done).map { it.post }, 80)
        line("Watching now or watched in part", history.filter { !done(it) && !early(it) }.map { it.post }, 25)
        line("Stopped early", history.filter(::early).map { it.post }, 15)
        // Saved for later says little about taste, so alone it is not enough to choose by.
        if (lines.isNotEmpty()) line("On their watchlist, not seen yet", marks.filter { it.watchlist }.map { it.post } + Discover.saved(store), 25)
        val genres = store.taste.hide.values.map { it.name }.filter { it.isNotEmpty() }.sorted().take(20)
        if (genres.isNotEmpty()) lines += "Genres they do not want: " + genres.joinToString(", ")
        if (lines.isNotEmpty() && past.isNotEmpty()) lines += "Suggested before, do not repeat: " + past.take(80).joinToString("; ")
        return lines.joinToString("\n")
    }
    val aboutMe get() = if (usesTaste) known(App.store).takeIf { it.isNotEmpty() }?.let { user("What I have liked and watched:\n$it") } else null
}

/** Asks for a new list of picks. Only when the viewer taps for it. */
object PickMaker {
    var busy by mutableStateOf(false)
        private set
    /** What went wrong, and for whom. */
    private var failed by mutableStateOf<Pair<String, String>?>(null)
    fun problem(store: AppStore) = failed?.takeIf { it.first == store.viewer }?.second

    fun refresh(store: AppStore) {
        if (busy) return
        busy = true
        failed = null
        val viewer = store.viewer
        AskOpenAI.scope.launch {
            try { choose(store, viewer) } catch (error: CancellationException) { throw error } catch (error: Exception) { failed = viewer to error.readable } finally { busy = false }
        }
    }
    private suspend fun choose(store: AppStore, viewer: String) {
        if (!AskOpenAI.usesTaste) throw AskError.TasteOff()
        val past = store.picks?.past.orEmpty()
        if (AskOpenAI.person(store).isEmpty()) throw AskError.NoTaste() // their own words alone are not a taste
        val (value, ideas) = AskOpenAI.send("pick", listOf(AskOpenAI.user(AskOpenAI.known(store, past))), "about" to AskOpenAI.text, "medium", 12000, store.fa)
        if (viewer != store.viewer) return
        val known = store.data.history.keys + (if (store.onDeviceOnly) emptySet() else store.data.serverProgress.keys) +
            store.taste.marks.filterValues { !it.empty }.keys + (Discover.favorites(store) + Discover.saved(store)).map { it.id }
        val items = mutableListOf<PickList.Item>()
        var failure = false
        // Four at a time, kept in the order of the answer.
        for (group in ideas.take(34).chunked(4)) {
            if (items.size >= 20) break
            val found = coroutineScope {
                group.map { idea ->
                    async { try { Discover.lookup(idea.listed, store) } catch (error: CancellationException) { throw error } catch (_: Exception) { failure = true; null } }
                }.awaitAll()
            }
            if (viewer != store.viewer) return
            for ((idea, post) in group.zip(found)) {
                if (post == null || items.size >= 20 || post.id in known || store.hidden(post) != null || items.any { it.post.id == post.id }) continue
                items += PickList.Item(post, idea.reason)
            }
        }
        if (items.size < 3) throw if (failure) AskError.Unchecked() else AskError.None()
        val names = items.map { AskOpenAI.called(it.post) }
        store.keep(PickList(System.currentTimeMillis(), value["about"].text.take(300), items, (names + past.filter { it !in names }).take(80)))
    }
}

/**
 * Finds titles from a description. The question goes out and, unless that is turned off, a short list of titles that show
 * the viewer's taste. Never the account, the profile's name, or when something was watched.
 * The last answer stays, also after the app was closed, until a new question is started.
 */
object AskModel {
    var ideas by mutableStateOf(emptyList<PickList.Item>())
        private set
    var thinking by mutableStateOf(false)
        private set
    var looking by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var asked by mutableStateOf("")
        private set
    /** Earlier questions of this screen, so that "something shorter" is understood. */
    private var talk = emptyList<AIMine.Turn>()
    private var task: Job? = null
    private var viewer: String? = null
    private var shown: Long? = null

    /** Shows what this profile asked last, here or on the TV. */
    fun open(store: AppStore) {
        val chat = store.mine.chat
        if (viewer == store.viewer && (shown == chat?.date || thinking || looking)) return
        reset()
        viewer = store.viewer
        shown = chat?.date
        if (chat == null || chat.items.isEmpty()) return
        asked = chat.question
        ideas = chat.items
        talk = chat.talk
    }
    fun ask(text: String, store: AppStore) {
        val question = text.trim().take(500)
        if (question.isEmpty()) return
        open(store)
        task?.cancel()
        ideas = emptyList()
        error = null
        asked = question
        thinking = true
        looking = false
        task = AskOpenAI.scope.launch {
            try {
                val (found, want) = suggest(question, store)
                talk = (talk + AIMine.Turn(question, found.map { it.listed.title })).takeLast(4)
                thinking = false
                looking = true
                // Only what 30nama has, in the same order. Each one shows as soon as it is found.
                var failure = false
                var known = 0
                for ((place, item) in found.withIndex()) {
                    val post = try { Discover.lookup(item.listed, store) } catch (error: CancellationException) { throw error } catch (_: Exception) { failure = true; null } ?: continue
                    // OpenAI gets only the latest titles, so the rest is checked here. Something hidden or disliked shows only when it was asked for by itself.
                    if (want == "new" && store.isWatched(post.id) || store.unwanted(post) && !(want == "one" && place == 0)) { known++; continue }
                    if (ideas.none { it.post.id == post.id }) ideas = ideas + PickList.Item(post, item.reason)
                }
                if (ideas.isEmpty()) error = if (failure) AskError.Unchecked().message
                    else if (known > 0) store.tr("You have watched or hidden everything that fits. Ask for something you have seen to get those too.", "هر چه مناسب بود را دیده یا پنهان کرده‌اید. برای دیدن آن‌ها، بگویید چیزی می‌خواهید که قبلاً دیده‌اید.")
                    else store.tr("30nama has none of the titles that fit. Try asking another way.", "30nama هیچ‌کدام از عنوان‌های مناسب را ندارد. جور دیگری بپرسید.")
            } catch (problem: CancellationException) { throw problem } catch (problem: Exception) { error = problem.readable }
            thinking = false
            looking = false
            if (viewer != store.viewer || ideas.isEmpty()) return@launch
            val now = System.currentTimeMillis()
            shown = now
            store.change { it.copy(chat = AIMine.Chat(question, ideas, talk, now)) }
        }
    }
    fun restart(store: AppStore) {
        reset()
        viewer = store.viewer
        val now = System.currentTimeMillis()
        shown = now
        store.change { it.copy(chat = AIMine.Chat("", emptyList(), emptyList(), now)) }
    }
    private fun reset() {
        task?.cancel()
        talk = emptyList()
        ideas = emptyList()
        error = null
        asked = ""
        thinking = false
        looking = false
    }
    private suspend fun suggest(question: String, store: AppStore): Pair<List<AskOpenAI.Idea>, String> {
        val input = listOfNotNull(AskOpenAI.aboutMe) + talk.flatMap { listOf(AskOpenAI.user(it.question), obj("role" to "assistant", "content" to "Suggested: " + it.titles.joinToString("; "))) } + AskOpenAI.user(question)
        val (value, ideas) = AskOpenAI.send("ask", input, "want" to obj("type" to "string", "enum" to listOf("new", "seen", "one")), "low", 6000, store.fa)
        return ideas.take(12) to value["want"].text
    }
}

/** Asks about a title or about the viewer's taste. Only when they tap, and the answer is kept even when its page was left. */
object AIReader {
    private var busy by mutableStateOf(emptySet<String>())
    private var problems by mutableStateOf(emptyMap<String, String>())
    private fun id(what: String, store: AppStore) = store.viewer + "|" + what
    fun thinking(what: String, store: AppStore) = id(what, store) in busy
    fun problem(what: String, store: AppStore) = problems[id(what, store)]
    /** A problem was read once its page is left. */
    fun forget(what: String, store: AppStore) { problems = problems - id(what, store) }

    private fun run(what: String, store: AppStore, work: suspend () -> (AIMine) -> AIMine) {
        val viewer = store.viewer
        val id = id(what, store)
        if (id in busy) return
        busy = busy + id
        problems = problems - id
        AskOpenAI.scope.launch {
            try {
                val edit = work()
                if (viewer == store.viewer) store.change(edit)
            } catch (error: CancellationException) { throw error } catch (error: Exception) { problems = problems + (id to error.readable) } finally { busy = busy - id }
        }
    }
    fun judge(post: Post, store: AppStore) = run(post.id, store) {
        val about = AskOpenAI.aboutMe
        // A new title may be too new for the model to know, so it may look that one up.
        val recent = (post.year.take(4).toIntOrNull() ?: 9999) >= GregorianCalendar().get(Calendar.YEAR) - 1
        val answer = AskOpenAI.raw(AskOpenAI.LUNA, "title", listOfNotNull(about, AskOpenAI.user("The title:\n" + page(post))), "verdict",
            mapOf("sure" to obj("type" to "boolean"), "score" to obj("type" to "integer")) + listOf("why", "feel", "story", "world", "suits").associateWith { AskOpenAI.text },
            "medium", 8000, web = recent, persian = store.fa)
        val new = AIMine.verdict(answer.value, System.currentTimeMillis(), sources = answer.sources) ?: throw AskError.Unclear()
        val kept = if (about == null) new.copy(score = 0, why = "") else new
        ({ it.copy(verdicts = it.verdicts + (post.id to kept)) })
    }
    /** What the choices of this profile say. Never from what the viewer wrote. */
    fun learn(store: AppStore) = run("know", store) {
        if (!AskOpenAI.usesTaste) throw AskError.TasteOff()
        val about = AskOpenAI.person(store).ifEmpty { throw AskError.NoTaste() }
        val answer = AskOpenAI.raw(AskOpenAI.LUNA, "know", listOf(AskOpenAI.user(about)), "taste",
            mapOf("headline" to AskOpenAI.text, "summary" to AskOpenAI.text, "likes" to AskOpenAI.texts, "avoids" to AskOpenAI.texts, "surprise" to AskOpenAI.text), "medium", 8000, persian = store.fa)
        val new = AIMine.portrait(answer.value, System.currentTimeMillis()) ?: throw AskError.Unclear()
        ({ it.copy(portrait = new) })
    }
    /** What 30nama's page says about a title, in the same form as on the TV. */
    private fun page(post: Post): String {
        val lines = listOf("Kind" to if (post.isSeries) "series" else "film", "Genres" to post.genres.joinToString(", "), "Length" to post.runtime, "Age rating" to post.age, "IMDb" to post.imdb,
            "Cast" to post.cast.take(8).joinToString(", "), "Plot" to post.plot.value(false).take(1500))
        return (listOf(AskOpenAI.called(post).ifEmpty { post.title.value(false) }) + lines.filter { it.second.isNotEmpty() }.map { it.first + ": " + it.second }).joinToString("\n")
    }
}
