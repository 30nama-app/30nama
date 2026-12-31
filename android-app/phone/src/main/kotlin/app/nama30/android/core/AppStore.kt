package app.nama30.android.core

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.nama30.android.ask.AIMine
import app.nama30.android.ask.PickList
import app.nama30.android.downloads.Downloads
import app.nama30.android.home.Discover
import app.nama30.android.player.Episode
import app.nama30.android.player.PlaybackCatalogue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlin.math.abs
import kotlin.math.floor

const val DAY = 86_400_000L

/** The signed-in account, what was watched, and what is liked. Main thread only. */
class AppStore(context: Context) {
    val provider = Provider()
    private val scopeOfWork = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val secrets = SecretStore(context)
    private val folder = File(context.filesDir, "Nama")
    var session by mutableStateOf<SessionRecord?>(null)
        private set
    var data by mutableStateOf(AccountData())
        private set
    var taste by mutableStateOf(TasteData())
        private set
    var picks by mutableStateOf<PickList?>(null)
        private set
    /** What else AI has for this profile, see AIMine. */
    var mine by mutableStateOf(AIMine())
        private set
    /** The title whose rating is saved here but did not reach 30nama's Favorites. */
    var listProblem by mutableStateOf<String?>(null)
        private set
    private var favoriteWork: Job? = null
    var loginPresented by mutableStateOf(false)
    /** Who is watching: empty for the account's own profile, whose lists live on 30nama. */
    var profileID by mutableStateOf("")
        private set
    private var book by mutableStateOf(ProfileBook())
    var choosingProfile by mutableStateOf(false)
    /** Somebody was chosen since the app started, so the question can be closed again. */
    var profileChosen = false
        private set
    var accountError by mutableStateOf<String?>(null)
    var persistenceError by mutableStateOf<String?>(null)
    private var reportTail: Job? = null
    private var reportCount = 0
    private var accountEpoch = 0
    private var sessionCheck: Deferred<Boolean>? = null

    init {
        session = secrets.load("provider-session-v1")?.let { try { AppJson.decodeFromString(SessionRecord.serializer(), it) } catch (_: Exception) { null } }
        configure()
        openBook()
        profileID = book.last.takeIf { last -> book.list.any { it.id == last } }.orEmpty()
        choosingProfile = signedIn && (book.list.isNotEmpty() || !book.seen)
        loadData()
    }
    var language: String
        get() = Prefs.language
        set(value) { Prefs.language = value; configure() }
    val fa get() = language == "fa"
    val signedIn get() = session != null
    val scope get() = session?.scope ?: "guest"
    /** The account and the profile. The account's own profile keeps the names used before there were profiles. */
    val viewer get() = viewer(scope, profileID)
    private fun viewer(scope: String, profile: String) = if (profile.isEmpty()) scope else "$scope-p-$profile"
    fun tr(en: String, fa: String) = if (this.fa) fa else en

    // Files

    private fun file(kind: String, viewer: String) = File(folder, "$kind-$viewer.json")
    /** Everything that is kept for one profile. */
    private data class Person(val data: AccountData, val taste: TasteData, val picks: PickList?, val mine: AIMine)
    private fun read(id: String): Person {
        Files.settle() // the last changes may still be on their way
        val name = viewer(scope, id)
        fun <T> open(kind: String, name: String, type: KSerializer<T>) = Files.read(file(kind, name), type)
        // Titles picked as a guest move along with the first sign-in.
        fun guest() = (if (signedIn && id.isEmpty()) open("taste", "guest", TasteData.serializer()) else null)?.let { TasteData(it.marks, it.asked, it.hide, it.titles, moved = it.moved) }
        var taste = open("taste", name, TasteData.serializer()) ?: guest() ?: TasteData(moved = true)
        if (!taste.moved) {
            // Once: a rating below 0 was "Don't Show This Title" then.
            val hidden = taste.marks.filterValues { it.rating < 0 }
            val rest = hidden.mapValues { (_, mark) -> mark.copy(rating = 0) }.filterValues { !it.empty }
            taste = taste.copy(marks = taste.marks - hidden.keys + rest, titles = taste.titles + hidden.mapValues { HiddenTitle(it.value.post, it.value.date) }, moved = true)
            Files.write(file("taste", name), TasteData.serializer(), taste)
        }
        return Person(open("account", name, AccountData.serializer()) ?: AccountData(), taste, open("picks", name, PickList.serializer()), open("ai", name, AIMine.serializer()) ?: AIMine())
    }
    private val shown get() = Person(data, taste, picks, mine)
    private fun loadData() {
        val person = read(profileID)
        data = person.data
        taste = person.taste
        picks = person.picks
        mine = person.mine
    }
    fun keep(list: PickList) {
        picks = list
        Files.write(file("picks", viewer), PickList.serializer(), list)
    }
    fun change(edit: (AIMine) -> AIMine) {
        mine = edit(mine).trimmed()
        Files.write(file("ai", viewer), AIMine.serializer(), mine)
    }
    private fun save(new: AccountData) {
        data = new
        Files.write(file("account", viewer), AccountData.serializer(), new) { persistenceError = tr("Unable to save local history.", "ذخیره تاریخچه ممکن نیست.") }
    }
    private fun save(new: TasteData) {
        taste = new
        Files.write(file("taste", viewer), TasteData.serializer(), new) { persistenceError = tr("Unable to save your taste.", "ذخیره سلیقه ممکن نیست.") }
    }

    // Profiles

    private fun bookFile(scope: String) = file("profiles", scope)
    /** 30nama has one list per account. Any other profile keeps its own here and on the TV, and never reports to 30nama. */
    val onDeviceOnly get() = profileID.isNotEmpty()
    val profiles get() = listOf(book.main ?: Profile(name = session?.account?.name.orEmpty().ifEmpty { tr("Me", "من") })) + book.list
    val profile get() = profiles.firstOrNull { it.id == profileID } ?: profiles[0]
    /** A colour nobody has yet. */
    val freeProfileColor get() = profiles.map { it.color }.let { used -> Profile.COLORS.firstOrNull { it !in used } ?: Profile.COLORS[0] }
    private fun openBook() {
        Files.settle()
        book = (if (signedIn) Files.read(bookFile(scope), ProfileBook.serializer()) else null) ?: ProfileBook()
    }
    private fun save(new: ProfileBook) {
        book = new
        Files.write(bookFile(scope), ProfileBook.serializer(), new) { persistenceError = tr("Unable to save profiles.", "ذخیره پروفایل‌ها ممکن نیست.") }
    }
    private fun change(id: String) {
        if (id == profileID) return
        profileID = id
        loadData()
        Discover.profileChanged()
    }
    fun use(id: String) {
        change(id)
        save(book.copy(last = id, seen = true))
        profileChosen = true
        choosingProfile = false
    }
    fun saveProfile(edited: Profile) {
        val profile = edited.copy(changed = System.currentTimeMillis())
        if (profile.id.isEmpty()) save(book.copy(main = profile))
        else if (book.list.any { it.id == profile.id }) save(book.copy(list = book.list.map { if (it.id == profile.id) profile else it }))
        else if (profiles.size < Profile.LIMIT) save(book.copy(list = book.list + profile))
    }
    /** `at`: when it was deleted, if that was on the TV. */
    fun removeProfile(id: String, at: Long = System.currentTimeMillis()) {
        if (id.isEmpty()) return
        val gone = book.list.firstOrNull { it.id == id }?.let { mapOf(it.mark to at) }.orEmpty()
        save(book.copy(list = book.list.filter { it.id != id }, last = if (book.last == id) "" else book.last, gone = book.gone + gone))
        if (profileID == id) change("")
        Files.settle()
        for (kind in listOf("account", "taste", "picks", "ai")) Files.remove(file(kind, viewer(scope, id)))
    }
    /** Which lists hold this title: watchlist, favorites. Nothing when 30nama did not answer. */
    suspend fun membership(id: String): Pair<Boolean, Boolean>? {
        if (onDeviceOnly) {
            fun has(group: String) = data.lists[group].orEmpty().any { it.id == id }
            return has("watchlist") to has("favorite")
        }
        if (!signedIn) return null
        val list = attempt { request("user_mylist", retry = false) } ?: return null
        fun has(group: String) = list[group]["post"].array.any { it.text == id }
        return has("watchlist") to has("favorite")
    }
    suspend fun setListed(post: Post, group: String, on: Boolean) {
        if (onDeviceOnly) save(data.keepListed(post, group, on))
        else request("user_list", mapOf("action" to "add", "group" to group, "post_id" to post.id), retry = false) // the same call adds and removes
        noteList(post, group, on)
    }
    /** 30nama moves its own list on to the next episode. Here a series whose last seen episode is finished stays, so the next one can start. */
    fun readyForNext(id: String): ProgressRecord? =
        data.history[id]?.takeIf { onDeviceOnly && it.finished && it.post.isSeries && !isWatched(id) && id !in data.dismissed }

    // Taste

    /** Finished or marked as watched: the ones you liked first, then the latest. A rewatch in progress is under Continue Watching. */
    val watchAgain: List<Post>
        get() = taste.marks.values.filter { mark ->
            if (!mark.watched || mark.rating < 0) return@filter false
            val current = resume(mark.post.id)
            if (mark.post.id in data.dismissed || current == null) return@filter true
            current.updated < mark.date || System.currentTimeMillis() - current.updated > 14 * DAY
        }.sortedWith(compareByDescending<TasteMark> { if (it.opinion == Opinion.LOVE) 2 else if (it.opinion == Opinion.LIKE) 1 else 0 }.thenByDescending { it.date }).map { it.post }

    private fun mark(post: Post, change: (TasteMark) -> TasteMark) {
        val old = taste.marks[post.id]
        val off = taste.off[post.id] ?: 0
        val times = old?.times ?: TasteMark.Times(off, off, off)
        val now = System.currentTimeMillis()
        val new = change((old ?: TasteMark(post)).let { it.copy(post = if (post.genreSlugs.isEmpty()) it.post else post, date = now) }).let { new ->
            new.copy(rated = if (new.rating != (old?.rating ?: 0) || new.favorite != (old?.favorite ?: false)) now else times.opinion,
                watchedOn = if (new.watched != (old?.watched ?: false)) now else times.watched, listedOn = if (new.watchlist != (old?.watchlist ?: false)) now else times.watchlist)
        }
        save(if (new.empty) taste.copy(marks = taste.marks - post.id, off = taste.off + (post.id to now)) else taste.copy(marks = taste.marks + (post.id to new), off = taste.off - post.id))
    }
    /** The one opinion about a title, or nothing to take it back. Love is also 30nama's own Favorites list, which follows in the background. */
    fun rate(post: Post, opinion: Opinion?) {
        val loved = opinion(post.id, listed = Discover.favorites(this).any { it.id == post.id }) == Opinion.LOVE
        mark(post) { it.copy(rating = if (opinion == Opinion.DISLIKE) -1 else if (opinion == Opinion.LIKE) 1 else 0, favorite = opinion == Opinion.LOVE) }
        if (opinion != Opinion.LOVE) Discover.forget(post.id, "favorites", this)
        listProblem = null
        followFavorites(listOf(post), telling = opinion == Opinion.LOVE || loved)
    }
    /** Makes 30nama's Favorites say the same as the opinions about these titles. After a sync nothing is added: whoever loved a title has
     *  done that already, and it may have been taken off on 30nama's own site since. */
    private fun followFavorites(posts: List<Post>, adding: Boolean = true, telling: Boolean = false) {
        if (onDeviceOnly) return save(posts.fold(data) { data, post -> data.follow(taste.marks[post.id], post) })
        if (!signedIn || posts.isEmpty()) return
        val viewer = viewer
        val before = favoriteWork
        favoriteWork = scopeOfWork.launch {
            before?.join() // one 30nama call both adds and removes, so two must never overlap
            if (viewer != this@AppStore.viewer) return@launch
            val list = attempt { request("user_mylist", retry = false) }
            val listed = list?.get("favorite")?.get("post")?.array?.map { it.text }?.toSet()
            for (post in posts) {
                if (viewer != this@AppStore.viewer) return@launch
                val love = opinion(post.id) == Opinion.LOVE
                if (love && !adding || listed != null && post.id in listed == love) continue
                val done = listed != null && attempt { request("user_list", mapOf("action" to "add", "group" to "favorite", "post_id" to post.id), retry = false) } != null
                if (!done && telling && viewer == this@AppStore.viewer) listProblem = post.id
            }
        }
    }
    /** What the viewer thinks of a title. `listed`: it is in 30nama's Favorites, perhaps from another app. */
    fun opinion(id: String, listed: Boolean = false) = taste.marks[id]?.opinion ?: if (listed) Opinion.LOVE else null
    /** Hidden titles and genres leave every suggestion. A hidden title is then only found by searching, dimmed; a hidden genre stays in Browse, dimmed. */
    fun hidden(post: Post): Hidden? {
        if (titleHidden(post.id)) return Hidden()
        if (taste.hide.isEmpty()) return null
        val index = post.genreSlugs.indexOfFirst { it in taste.hide }
        if (index < 0) return null
        return Hidden(if (post.genreSlugs.size == post.genres.size) post.genres[index] else taste.hide[post.genreSlugs[index]]?.name.orEmpty())
    }
    fun titleHidden(id: String) = id in taste.titles
    /** Not for a list of picks: hidden, or disliked. Other lists still show what is only disliked. */
    fun unwanted(post: Post) = hidden(post) != null || opinion(post.id) == Opinion.DISLIKE
    fun hideTitle(post: Post, on: Boolean) = ("t:" + post.id).let { key ->
        save(if (on) taste.copy(titles = taste.titles + (post.id to HiddenTitle(post)), off = taste.off - key)
            else taste.copy(titles = taste.titles - post.id, off = taste.off + (key to System.currentTimeMillis())))
    }
    fun genreHidden(slug: String) = slug in taste.hide
    fun hideGenre(slug: String, name: String, on: Boolean) = "g:$slug".let { key ->
        save(if (on) taste.copy(hide = taste.hide + (slug to HiddenGenre(name)), off = taste.off - key)
            else taste.copy(hide = taste.hide - slug, off = taste.off + (key to System.currentTimeMillis())))
    }
    /** Brings back a title, and its genres when one of those is hidden. */
    fun show(post: Post) {
        if (titleHidden(post.id)) hideTitle(post, false)
        post.genreSlugs.filter(::genreHidden).forEach { hideGenre(it, "", false) }
    }
    fun isWatched(id: String) = taste.marks[id]?.watched == true
    fun setWatched(post: Post, value: Boolean) {
        mark(post) { it.copy(watched = value) }
        if (value && resume(post.id) != null) dismiss(post)
    }
    /** Finished before, but it could not be told that nothing follows: a downloaded last episode, for example. A mark that was taken off since stays off. */
    fun noteFinished(post: Post, catalogue: PlaybackCatalogue) {
        val record = data.history[post.id] ?: return
        val last = catalogue.episodes.lastOrNull() ?: return
        if (isWatched(post.id) || catalogue.partial || !record.finished || post.isSeries && !last.matches(record) ||
            record.updated <= (taste.marks[post.id]?.times?.watched ?: taste.off[post.id] ?: 0)) return
        setWatched(post, true)
    }
    fun noteList(post: Post, group: String, on: Boolean) {
        mark(post) { if (group == "favorite") it.copy(favorite = on) else it.copy(watchlist = on) }
        if (!on) Discover.forget(post.id, if (group == "favorite") "favorites" else "watchlist", this)
    }
    fun finishTastePicker(posts: List<Post>) {
        for (post in posts) mark(post) { it.copy(rating = 1) }
        save(taste.copy(asked = true))
    }
    fun resetTaste() {
        // Newer than what the TV has, or the next sync would bring the likes back.
        val now = System.currentTimeMillis()
        val marks = taste.marks.toMutableMap()
        val off = taste.off.toMutableMap()
        for ((id, mark) in taste.marks) if (mark.rating > 0 || mark.favorite || mark.watchlist) {
            if (mark.watched || mark.rating < 0) marks[id] = TasteMark(mark.post, minOf(0, mark.rating), mark.watched, date = now,
                rated = if (mark.rating < 0) mark.times.opinion else now, watchedOn = mark.times.watched, listedOn = now)
            else { marks -= id; off[id] = now }
        }
        save(taste.copy(marks = marks, asked = true, off = off))
    }

    // Account

    private fun configure() = provider.configure(session?.token.orEmpty(), language)
    suspend fun request(action: String, fields: Map<String, String> = emptyMap(), ttl: Int = 0, retry: Boolean = true,
                        guest: Boolean = false, background: Boolean = false): J {
        // What 30nama keeps belongs to the account's own profile.
        val personal = action in setOf("user_mylist", "user_list", "continue_watching", "continue_watching_dismiss")
        if (personal && onDeviceOnly) return J.Null
        val viewer = viewer
        val epoch = accountEpoch
        val token = session?.token
        configure()
        try {
            val value = provider.request(action, fields, ttl, retry, guest, background)
            if (epoch != accountEpoch || personal && viewer != this.viewer) throw ProviderError.SessionChanged()
            return value
        } catch (error: ProviderError.Expired) {
            if (token == null || epoch != accountEpoch || guest) throw ProviderError.SessionChanged()
            // A stream may require a subscription; confirm token invalidation with the profile.
            if (action == "user") { clearSession(); throw error }
            if (confirmExpired(epoch) && epoch == accountEpoch) { clearSession(); throw error }
            throw ProviderError.AccessRequired()
        }
    }
    private suspend fun confirmExpired(epoch: Int): Boolean {
        val check = sessionCheck ?: scopeOfWork.async {
            try { provider.request("user", retry = false, background = true); false }
            catch (_: ProviderError.Expired) { true }
            catch (error: CancellationException) { throw error }
            catch (_: Exception) { false }
        }.also { sessionCheck = it }
        val expired = check.await()
        if (epoch == accountEpoch) sessionCheck = null
        return expired
    }
    private fun digest(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    private fun keep(record: SessionRecord) = secrets.save("provider-session-v1", AppJson.encodeToString(SessionRecord.serializer(), record))
    private fun newEpoch() {
        accountEpoch++
        sessionCheck?.cancel()
        sessionCheck = null
    }
    fun signIn(response: J) {
        val user = if (response["user"].isNull) response else response["user"]
        val token = user.first("user_session", "token").text.ifEmpty { response["token"].text }.ifEmpty { throw ProviderError.InvalidResponse() }
        val account = Account.from(user)
        val record = SessionRecord(token, account, digest(account.id.ifEmpty { token }))
        keep(record)
        newEpoch()
        choosingProfile = true
        profileChosen = false
        profileID = ""
        session = record
        openBook()
        loadData()
        configure()
        loginPresented = false
        validateAccount()
    }
    fun validateAccount() { scopeOfWork.launch { validate() } }
    private fun attemptCopy(old: File, new: File) { try { old.copyTo(new) } catch (_: java.io.IOException) {} }
    private suspend fun validate() {
        val current = session ?: return
        try {
            val profile = Account.from(request("user", retry = false, background = true))
            if (session?.token != current.token) return
            if (profile.id.isNotEmpty()) {
                val new = current.copy(account = profile, scope = digest(profile.id))
                keep(new)
                if (new.scope != current.scope) {
                    Downloads.migrateScope(current.scope, new.scope)
                    Files.settle()
                    val known = book.list
                    fun bring(old: File, new: File) { if (!new.exists() && old.exists()) attemptCopy(old, new) }
                    bring(bookFile(current.scope), bookFile(new.scope))
                    for (id in listOf("") + known.map { it.id }) {
                        for (kind in listOf("account", "taste", "picks", "ai")) bring(file(kind, viewer(current.scope, id)), file(kind, viewer(new.scope, id)))
                    }
                    session = new
                    openBook()
                    if (book.list.none { it.id == profileID }) profileID = ""
                    if (known.isEmpty() && book.list.isNotEmpty()) choosingProfile = true
                    loadData()
                } else session = new
            }
            Downloads.resumeAfterSignIn(scope)
            accountError = null
        } catch (error: CancellationException) { throw error } catch (error: Exception) { if (session != null) accountError = error.readable }
    }
    fun logout() {
        scopeOfWork.launch {
            val old = session?.token
            attempt { request("logout", retry = false) }
            if (session?.token == old) clearSession()
        }
    }
    private fun clearSession() {
        session?.scope?.let(Downloads::pauseAll)
        secrets.remove("provider-session-v1")
        newEpoch()
        session = null
        profileID = ""
        choosingProfile = false
        openBook()
        loadData()
        configure()
    }

    // Searches

    fun rememberSearch(query: String) {
        val terms = (listOf(query) + data.recentSearches.filter { !it.equals(query, ignoreCase = true) }).take(20)
        val keys = terms.map { it.lowercase() }.toSet()
        save(data.copy(recentSearches = terms, searchedOn = (data.searchedOn + (query.lowercase() to System.currentTimeMillis())).filterKeys { it in keys }, clearedOn = data.clearedOn - query.lowercase()))
    }
    fun clearSearches() {
        val now = System.currentTimeMillis()
        save(data.copy(recentSearches = emptyList(), searchedOn = emptyMap(), clearedOn = data.clearedOn + data.recentSearches.associate { it.lowercase() to now }))
    }

    // Watching

    private fun trimmed(records: Map<String, ProgressRecord>) = if (records.size > 300) records - records.minBy { it.value.updated }.key else records

    fun observeServer(post: Post, value: J, observedAt: Long = System.currentTimeMillis()) {
        if (onDeviceOnly) return
        val info = value["info"]
        val file = value["file_id"].text.ifEmpty { info["file_id"].text }
        val time = value.first("time", "position").double
        val duration = value["duration"].double
        if (file.isEmpty() || time < 0 || duration <= 0) return
        val old = data.serverProgress[post.id]
        if (old != null && old.fileID == file && abs(old.time - time) < 1) return
        val local = data.history[post.id]
        val matchesLocal = local != null && local.fileID == file && abs(local.time - time) < 2
        val record = ProgressRecord(post, file, value["season"].text.ifEmpty { info["season"].text }, value["episode"].text.ifEmpty { info["episode"].text },
            time, duration, if (matchesLocal) local.updated else if (old == null) 0 else observedAt)
        save(data.copy(serverProgress = trimmed(data.serverProgress + (post.id to record))))
    }
    /** What 30nama says about a removed title is still its old place, and nobody watched further on another device. */
    private fun removed(id: String, file: String, time: Double): Boolean {
        if (id !in data.dismissed) return false
        val old = data.dismissedAt[id]
        return id in data.pendingDismissals || old == null || file.isEmpty() || file == old.fileID && abs(time - old.time) <= 90
    }
    fun resume(id: String): ProgressRecord? {
        // Right after a removal the record is still there, until the last report has gone out.
        val local = if (id in data.dismissed) null else data.history[id]
        val server = data.serverProgress[id]
        if (local != null && local.updated >= (server?.updated ?: 0)) return local.takeIf { !it.finished }
        return server?.takeIf { !it.finished && !removed(id, it.fileID, it.time) }
    }
    /** For one title: tells of an episode how far it was watched, or null when it was never opened. */
    fun marks(post: Post): (Episode) -> EpisodeMark? {
        val own = data.episodes[post.id].orEmpty()
        val last = lastPlayed(post.id)
        return { episode ->
            val mark = own[episode.key]
            // Played before episodes had their own place, or on another device: only the last one is known.
            if (last == null || mark != null && last.updated <= mark.updated + 1000 || !episode.matches(last)) mark
            else EpisodeMark(last.time, last.duration, last.updated, mark?.watched == true || last.finished, mark?.said ?: 0)
        }
    }
    private fun lastPlayed(id: String) = resume(id) ?: data.history[id]?.takeIf { id !in data.dismissed }
    /** The second at which this film or episode goes on. */
    fun place(post: Post, episode: Episode): Double =
        if (post.isSeries && episode.key.isNotEmpty()) marks(post)(episode)?.place ?: 0.0 else resume(post.id)?.takeIf(episode::matches)?.time ?: 0.0
    /** Where a title goes on, as the index of the episode and the second: what was played last, or the episode after it when that one is done. Null: from the start. */
    fun goesOn(post: Post, episodes: List<Episode>): Pair<Int, Double>? {
        val last = lastPlayed(post.id) ?: return null
        val index = episodes.indexOfFirst { it.matches(last) }
        if (index < 0) return null
        val mark = if (post.isSeries) marks(post)(episodes[index]) else null
        // Without a place it was marked as watched by hand.
        if (!last.finished && !(mark != null && mark.watched && mark.time == 0.0)) return index to last.time
        if (!post.isSeries) return null
        return episodes.getOrNull(index + 1)?.let { index + 1 to place(post, it) }
    }
    fun setWatched(post: Post, episode: Episode, value: Boolean) {
        if (episode.key.isEmpty()) return
        val now = System.currentTimeMillis()
        save(data.keepEpisode(post.id, episode.key, EpisodeMark(0.0, marks(post)(episode)?.duration ?: 0.0, now, value, now)))
    }
    /** Whether the title is in Continue Watching. */
    fun started(id: String) = resume(id) != null || readyForNext(id) != null
    /** Removes a title from Continue Watching, as if it was never played: also from History, and from what the suggestions and the AI read.
     *  What was rated or marked as watched stays. It disappears at once; 30nama is told right after, and again later if that fails. */
    fun dismiss(post: Post) {
        val last = listOfNotNull(data.serverProgress[post.id], data.history[post.id]).maxByOrNull { it.updated }
        save(data.copy(dismissed = data.dismissed + post.id, dismissedOn = data.dismissedOn + (post.id to System.currentTimeMillis()),
            dismissedAt = if (last == null) data.dismissedAt else data.dismissedAt + (post.id to DismissedPosition(last.fileID, last.time)),
            pendingDismissals = if (signedIn && !onDeviceOnly) data.pendingDismissals + post.id else data.pendingDismissals))
        val viewer = viewer
        scopeOfWork.launch {
            val epoch = accountEpoch
            // Let earlier reports finish first so a final heartbeat cannot revive the removed title.
            reportTail?.join()
            if (epoch != accountEpoch || viewer != this@AppStore.viewer || post.id !in data.dismissed) return@launch
            // A title marked as watched keeps its place in History.
            save(data.copy(history = if (data.history[post.id]?.finished == true && isWatched(post.id)) data.history else data.history - post.id,
                serverProgress = data.serverProgress - post.id))
            Discover.tasteChanged(this@AppStore, J.Null)
            sendDismissals()
        }
    }
    suspend fun sendDismissals() {
        if (!signedIn || onDeviceOnly) return
        val epoch = accountEpoch
        val viewer = viewer
        for (id in data.pendingDismissals) {
            try { request("continue_watching_dismiss", mapOf("id" to id), retry = false) }
            catch (error: CancellationException) { throw error } catch (_: ProviderError.Rejected) {
                // 30nama refuses a title that is not on its list, and then there is nothing to remove. Left waiting, the title could
                // never return here after it was watched on another device. One that is on the list is tried again later.
                val list = attempt { request("continue_watching", retry = false) } ?: return
                if (list.posts.any { it.id == id }) continue
            } catch (_: Exception) { return }
            if (epoch != accountEpoch || viewer != this.viewer) return
            save(data.copy(pendingDismissals = data.pendingDismissals - id))
        }
    }
    fun report(post: Post, episode: Episode, time: Double, duration: Double, final: Boolean, offline: Boolean = false, last: Boolean = false) {
        if (!time.isFinite() || !duration.isFinite() || time < 1 || duration <= 0) return
        val record = ProgressRecord(post, episode.fileID, episode.season, episode.number, floor(time), floor(duration), System.currentTimeMillis())
        val old = data.episodes[post.id]?.get(episode.key)
        val marked = if (!post.isSeries || episode.key.isEmpty()) data else data.keepEpisode(post.id, episode.key,
            EpisodeMark(record.time, record.duration, record.updated, record.finished || old?.watched == true, if (record.finished) record.updated else old?.said ?: 0))
        save(marked.copy(history = trimmed(data.history + (post.id to record)), dismissed = data.dismissed - post.id,
            dismissedAt = data.dismissedAt - post.id, dismissedOn = data.dismissedOn - post.id, pendingDismissals = data.pendingDismissals - post.id))
        if (last && record.finished && !isWatched(post.id)) setWatched(post, true)
        val session = session ?: return
        if (offline || onDeviceOnly || episode.fileID.isEmpty() || session.account.id.isEmpty() || (!final && reportCount > 0)) return
        val previous = reportTail
        val epoch = accountEpoch
        reportCount++
        reportTail = scopeOfWork.launch {
            try {
                previous?.join()
                if (accountEpoch != epoch) return@launch
                attempt { request("stream", mapOf("post_id" to post.id, "free_stream" to "0"), retry = false, background = true) }?.let {
                    if (accountEpoch == epoch) observeServer(post, it["continue_watching"], record.updated - 1)
                }
                if (accountEpoch != epoch) return@launch
                attempt {
                    request("observer", mapOf("post_id" to episode.postID.ifEmpty { post.id }, "file_id" to episode.fileID, "user_id" to session.account.id,
                        "time" to record.time.toInt().toString(), "duration" to record.duration.toInt().toString(), "token" to episode.reportToken),
                        retry = false, background = true)
                }
            } finally { reportCount-- }
        }
    }
    fun continueWatching(result: J): List<ProgressRecord> {
        val records = mutableListOf<ProgressRecord>()
        val seen = mutableSetOf<String>()
        for (raw in result.entries) {
            val post = Post.from(if (raw["post"].isNull) raw else raw["post"]) ?: continue
            seen += post.id
            val position = if (raw["continue_watching"].isNull) raw else raw["continue_watching"]
            if (post.id in data.dismissed) {
                val file = position["file_id"].text.ifEmpty { position["info"]["file_id"].text }
                if (removed(post.id, file, position.first("time", "position").double)) continue
                save(data.copy(dismissed = data.dismissed - post.id, dismissedAt = data.dismissedAt - post.id)) // Watched further on another device.
            }
            observeServer(post, position)
            if (post.id !in data.dismissed) resume(post.id)?.let { records += it }
        }
        return (records + localProgress(seen).filter { onDeviceOnly || System.currentTimeMillis() - it.updated < 14 * DAY }).distinctBy { it.id }.sortedByDescending { it.updated }
    }
    /** 30nama had this position, so a title it leaves out was removed or finished there. Otherwise the report got lost and the title stays. */
    private fun reached(record: ProgressRecord) = data.serverProgress[record.id].let { it != null && it.fileID == record.fileID && abs(it.time - record.time) <= 90 }
    /** Started on this device, and left out by 30nama without having had the position. */
    fun localProgress(seen: Set<String> = emptySet()) = data.history.values.filter {
        it.id !in seen && !reached(it) && (!it.finished || readyForNext(it.id) != null) && it.id !in data.dismissed
    }

    // Sync with the TV

    /** The same number as on the TV for the same account behind the same code. It does not say whose account it is. */
    private fun accountMark(key: String): String {
        val hash = (key + ":" + session?.account?.id.orEmpty()).toByteArray().fold(2166136261u) { hash, byte -> (hash xor (byte.toInt() and 255).toUInt()) * 16777619u }
        return hash.toString(16)
    }
    /** The profile in use, then the others. */
    val everyone get() = listOf(profileID) + profiles.map { it.id }.filter { it != profileID }
    /** The profiles of this device, for a TV that puts them together with its own (`P.meet` in tizen-app/js/profiles.js). */
    suspend fun peopleOut(key: String): JsonObject {
        val book = book
        val own = profileID to shown
        val known = withContext(Dispatchers.IO) { book.list.associate { it.id to if (it.id == own.first) own.second else read(it.id) } }
        // When something last happened in a profile: what was used after it was deleted elsewhere stays.
        fun last(profile: Profile) = known.getValue(profile.id).let { person ->
            listOf(profile.changed, person.data.history.values.maxOfOrNull { it.updated } ?: 0, person.taste.marks.values.maxOfOrNull { it.date } ?: 0,
                person.taste.titles.values.maxOfOrNull { it.date } ?: 0, person.taste.hide.values.maxOfOrNull { it.date } ?: 0).max()
        }
        return obj("now" to System.currentTimeMillis(), "acct" to accountMark(key), "people" to obj(
            "main" to book.main?.let { obj("name" to it.name, "color" to it.color, "t" to it.changed) },
            "list" to book.list.map { obj("k" to it.mark, "name" to it.name, "color" to it.color, "t" to it.changed, "last" to last(it)) }, "gone" to book.gone))
    }
    /** Takes over what is newer among the TV's profiles, as the TV just did with the ones from here. Returns how many changed. */
    fun meet(value: J): Int {
        val on = Sync.clock(value)
        val people = value["people"]
        var count = 0
        for ((mark, date) in people["gone"].fields) {
            val at = on(date)
            val own = book.list.firstOrNull { it.mark == mark }
            // Somebody who is watching is not thrown out. What was used since stays, and the TV has taken it back already.
            if (own == null) book = book.copy(gone = book.gone + (mark to maxOf(at, book.gone[mark] ?: 0)))
            else if (own.id != profileID) { removeProfile(own.id, at); count++ }
        }
        fun take(own: Profile, item: J): Profile {
            val at = on(item["t"])
            val name = item["name"].text.trim().take(20)
            val color = item["color"].text.takeIf { it in Profile.COLORS } ?: own.color
            if (name.isEmpty() || at <= own.changed && own.name.isNotEmpty()) return own
            if (own.name != name || own.color != color) count++
            return own.copy(name = name, color = color, changed = at)
        }
        var main = book.main
        if (!people["main"].isNull) main = take(main ?: Profile(), people["main"]).takeIf { it.name.isNotEmpty() } ?: main
        val list = book.list.toMutableList()
        val gone = book.gone.toMutableMap()
        val met = mutableSetOf<String>()
        val rest = mutableListOf<J>()
        for (item in people["list"].array.take(10)) {
            val mark = item["k"].text
            if (mark.isEmpty() || item["name"].text.isBlank()) continue
            val removed = gone[mark]
            if (removed != null) {
                if (maxOf(on(item["t"]), on(item["last"])) <= removed) continue
                gone -= mark
            }
            val index = list.indexOfFirst { it.mark == mark }
            if (index < 0) rest += item else { met += list[index].id; list[index] = take(list[index], item) }
        }
        for (item in rest) {
            val mark = item["k"].text
            val name = item["name"].text.trim()
            // Made on both before they met: the same name is the same person.
            val index = list.indexOfFirst { it.id !in met && it.name.trim().equals(name, ignoreCase = true) }
            if (index >= 0) {
                met += list[index].id
                list[index] = take(if (mark < list[index].mark) list[index].copy(key = mark) else list[index], item)
            } else if (list.size + 1 < Profile.LIMIT) {
                val used = (list + listOfNotNull(main)).map { it.color }
                val color = item["color"].text.takeIf { it in Profile.COLORS } ?: Profile.COLORS.firstOrNull { it !in used } ?: Profile.COLORS[0]
                list += Profile(UUID.randomUUID().toString(), name.take(20), color, mark, on(item["t"])).also { met += it.id }
                count++
            }
        }
        save(book.copy(main = main, list = list, gone = if (gone.size > 50) gone.entries.sortedByDescending { it.value }.take(50).associate { it.toPair() } else gone))
        return count
    }
    private suspend fun person(id: String) = if (id == profileID) shown else withContext(Dispatchers.IO) { read(id) }
    /** What this phone knows about a profile: where titles were left, marks, and what was taken back. See tizen-app/js/sync.js. */
    suspend fun syncOut(id: String, key: String, tap: Boolean): JsonObject {
        val person = person(id)
        val profile = profiles.firstOrNull { it.id == id } ?: profiles[0]
        val account = accountMark(key)
        return withContext(Dispatchers.Default) {
            JsonObject(Sync.out(person.data, person.taste, person.picks, person.mine) + obj("acct" to account, "tap" to tap, "make" to true,
                "who" to obj("main" to id.isEmpty(), "k" to profile.mark, "name" to profile.name, "color" to profile.color)))
        }
    }
    /** Takes over what is newer on the TV. Returns how many titles changed here. */
    suspend fun syncIn(value: J, id: String): Int {
        val name = viewer(scope, id)
        for (turn in 1..6) {
            if (name != viewer(scope, id) || id.isNotEmpty() && book.list.none { it.id == id }) return 0
            val current = id == profileID
            val person = person(id)
            fun merge() = Sync.merge(value, person.data, person.taste, person.picks, person.mine, kept = id.isNotEmpty())
            val new = if (turn == 6) merge() else withContext(Dispatchers.Default) { merge() }
            // Something was watched or rated here meanwhile, or somebody else is watching now: once more with that.
            if (name != viewer(scope, id) || current != (id == profileID) || current && person != shown) continue
            val picks = new.picks
            if (current) {
                save(new.data)
                if (new.taste != taste) save(new.taste)
                if (picks != null && picks != this.picks) keep(picks)
                if (new.mine != mine) change { new.mine }
                if (id.isEmpty()) followFavorites(new.hearts, adding = false)
            } else {
                val failed = { persistenceError = tr("Unable to save local history.", "ذخیره تاریخچه ممکن نیست.") }
                Files.write(file("account", name), AccountData.serializer(), new.data, failed)
                if (new.taste != person.taste) Files.write(file("taste", name), TasteData.serializer(), new.taste, failed)
                if (picks != null && picks != person.picks) Files.write(file("picks", name), PickList.serializer(), picks, failed)
                if (new.mine != person.mine) Files.write(file("ai", name), AIMine.serializer(), new.mine.trimmed(), failed)
            }
            return new.changed
        }
        return 0
    }

    // Playback

    suspend fun playback(post: Post): PlaybackCatalogue = coroutineScope {
        val free = if (signedIn) "0" else "1"
        fun ask(action: String, field: String, allowed: Boolean) = async {
            if (!allowed) return@async Result.success(J.Null)
            try { Result.success(request(action, mapOf("post_id" to post.id, field to free))) }
            catch (error: CancellationException) { throw error } catch (error: Exception) { Result.failure(error) }
        }
        val stream = ask("stream", "free_stream", signedIn || post.freeStream)
        val download = ask("download", "free_download", signedIn || post.freeDownload)
        val answers = listOf(stream.await(), download.await())
        // "Not offered for this title" is a normal answer. Only a failed request is worth retrying.
        val partial = answers.any { answer -> answer.exceptionOrNull().let { it != null && it !is ProviderError.Rejected && it !is ProviderError.AccessRequired } }
        val catalogue = PlaybackCatalogue.from(answers[0].getOrNull() ?: J.Null, answers[1].getOrNull() ?: J.Null, post.isSeries, partial)
        if (catalogue.episodes.isEmpty()) throw answers.firstNotNullOfOrNull { it.exceptionOrNull() } ?: ProviderError.NoPlaybackSources()
        observeServer(post, catalogue.serverProgress)
        catalogue
    }
}
