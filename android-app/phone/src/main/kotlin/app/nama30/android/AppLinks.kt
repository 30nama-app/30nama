package app.nama30.android

import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.nama30.android.core.AppStore
import app.nama30.android.core.Http
import app.nama30.android.core.J
import app.nama30.android.core.Post
import app.nama30.android.core.attempt
import app.nama30.android.home.Discover
import app.nama30.android.tv.TVAddress
import app.nama30.android.tv.TVLink
import app.nama30.android.ui.Screen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** What opens a page from outside: the TV's code, and a title shared from another app. */
object AppLinks {
    /** The page to open next, on the Home tab. */
    var page by mutableStateOf<Screen?>(null)
    /** Something to search for, on the Search tab. */
    var query by mutableStateOf<String?>(null)
    var looking by mutableStateOf<String?>(null)
        private set
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null

    fun follow(intent: Intent) {
        if (intent.action == Intent.ACTION_SEND) {
            val text = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty().take(2000)
            val link = Regex("""https?://\S+""").find(text)?.value.orEmpty()
            return find(link, intent.getStringExtra(Intent.EXTRA_SUBJECT)?.take(500)?.takeIf { it.isNotBlank() } ?: text)
        }
        val url = intent.data?.takeIf { intent.action == Intent.ACTION_VIEW && it.scheme == "nama30" && it.isHierarchical } ?: return
        fun value(name: String) = url.getQueryParameter(name).orEmpty().take(2000)
        when (url.host) {
            "tv" -> TVLink.offered = TVAddress.from(value("at")) // the viewer is asked first
            "share" -> find(value("url"), value("text"))
        }
    }
    /** A film page of IMDb or any other site: its title is looked up in 30nama, and its page opens here and on the TV. Nothing plays by itself. */
    private fun find(link: String, text: String) {
        val guess = SharedTitle(link, text)
        if (guess.imdb.isEmpty() && guess.name.isEmpty()) return
        job?.cancel()
        looking = guess.name.ifEmpty { "IMDb" }
        job = scope.launch {
            val post = guess.find(App.store)
            looking = null
            if (post == null) { query = guess.name.ifEmpty { null }; return@launch }
            page = Screen.Title(post)
            val state = TVLink.state
            if (state != null && state.open && state.play == null && state.who.isEmpty()) attempt { TVLink.send("do" to "open", "id" to post.id) }
        }
    }
}

/** The film or series a shared page is about, from its address and its headline. The same rules as in ios-app/Nama/Shared/AppLinks.swift. */
class SharedTitle(link: String, text: String) {
    val imdb = Regex("""tt\d{6,10}""").find("$link $text")?.value.orEmpty()
    val name: String
    private var year = 0
    private var series: Boolean? = null

    init {
        var line = text.replace(Regex("""https?://\S+"""), "").lines().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
        // "Half Man (TV Mini Series 2026) ⭐ 8.1 | Drama", "Project Hail Mary (2026) - IMDb", "Watch Half Man | Netflix"
        Regex("""\(([^()]*?)((?:19|20)\d\d)[^()]*\)""").find(line)?.let { found ->
            year = found.groupValues[2].toInt()
            if (found.groupValues[1].contains("series", ignoreCase = true)) series = true else if (found.groupValues[1].isNotEmpty()) series = false
            line = line.substringBefore(found.value)
        }
        fun drop(form: String) { line = line.replace(Regex(form, RegexOption.IGNORE_CASE), "") }
        drop("""\s*(\||•|⭐|★|\s[-–—]\s*(IMDb|Netflix|Rotten Tomatoes|Metacritic|Letterboxd|Wikipedia|JustWatch|Apple TV\+?|Prime Video|Disney\+|HBO Max|Max|Hulu|Trakt|TMDB|The Movie Database|YouTube|Google Search)|\sdirected by\s|\sofficial trailer).*$""")
        drop("""^(watch|stream)\s+""")
        drop("""\s+\((film|movie|tv series|miniseries|\d{4} film)\)$""")
        name = line.trim(' ', '"', '“', '”', '\'', '-', '–', ':').take(80)
    }
    suspend fun find(store: AppStore): Post? {
        if (imdb.isNotEmpty()) for (kind in if (series == true) listOf("series", "movie") else listOf("movie", "series")) {
            val meta = attempt { Http.json("https://v3-cinemeta.strem.io/meta/$kind/$imdb.json") }?.get("meta") ?: J.Null
            val known = meta["name"].text.ifEmpty { null } ?: continue
            val first = meta.first("year", "releaseInfo").text.take(4).toIntOrNull() ?: year
            attempt { Discover.lookup(Discover.Listed(known, first, kind == "series", imdb), store) }?.let { return it }
        }
        if (name.isEmpty()) return null
        for (kind in series?.let { listOf(it) } ?: listOf(false, true)) attempt { Discover.lookup(Discover.Listed(name, year, kind, ""), store) }?.let { return it }
        return null
    }
}
