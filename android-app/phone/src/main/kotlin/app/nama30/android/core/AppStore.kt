package app.nama30.android.core

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import java.io.File
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.floor

const val DAY = 86_400_000L

/** The signed-in account, what was watched, and what is liked. Main thread only. */
class AppStore(context: Context) {
    val provider = Provider()
    private val scopeOfWork = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val secrets = SecretStore(context)
    private val folder = File(context.filesDir, "Nama")
    var session by mutableStateOf<SessionRecord?>(null)
        private set
    var data by mutableStateOf(AccountData())
        private set
    var taste by mutableStateOf(TasteData())
        private set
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

    private fun dataFile(scope: String) = File(folder, "account-$scope.json")
    private fun tasteFile(scope: String) = File(folder, "taste-$scope.json")
    private fun loadData() {
        Files.settle() // the last changes may still be on their way
        data = Files.read(dataFile(viewer), AccountData.serializer()) ?: AccountData()
        fun read(scope: String) = Files.read(tasteFile(scope), TasteData.serializer())
        // Titles picked as a guest move along with the first sign-in.
        taste = read(viewer) ?: (if (signedIn && !onDeviceOnly) read("guest") else null) ?: TasteData()
    }
    private fun save(new: AccountData) {
        data = new
        Files.write(dataFile(viewer), AccountData.serializer(), new) { persistenceError = tr("Unable to save local history.", "ذخیره تاریخچه ممکن نیست.") }
    }
    private fun save(new: TasteData) {
        taste = new
        Files.write(tasteFile(viewer), TasteData.serializer(), new) { persistenceError = tr("Unable to save your taste.", "ذخیره سلیقه ممکن نیست.") }
    }

    // Profiles

    private fun bookFile(scope: String) = File(folder, "profiles-$scope.json")
    /** 30nama has one list per account. Any other profile keeps its own here and never reports to 30nama. */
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
    fun saveProfile(profile: Profile) {
        if (profile.id.isEmpty()) save(book.copy(main = profile))
        else if (book.list.any { it.id == profile.id }) save(book.copy(list = book.list.map { if (it.id == profile.id) profile else it }))
        else if (profiles.size < Profile.LIMIT) save(book.copy(list = book.list + profile))
    }
    fun removeProfile(id: String) {
        if (id.isEmpty()) return
        save(book.copy(list = book.list.filter { it.id != id }, last = if (book.last == id) "" else book.last))
        if (profileID == id) change("")
        Files.settle()
        for (file in listOf(dataFile(viewer(scope, id)), tasteFile(viewer(scope, id)))) Files.remove(file)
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
        if (onDeviceOnly) {
            val others = data.lists[group].orEmpty().filter { it.id != post.id }
            save(data.copy(lists = data.lists + (group to if (on) listOf(post) + others else others)))
        } else request("user_list", mapOf("action" to "add", "group" to group, "post_id" to post.id), retry = false) // the same call adds and removes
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
        }.sortedWith(compareByDescending<TasteMark> { it.rating > 0 || it.favorite }.thenByDescending { it.date }).map { it.post }

    private fun mark(post: Post, change: (TasteMark) -> TasteMark) {
        val old = taste.marks[post.id] ?: TasteMark(post)
        val new = change(old.copy(post = if (post.genreSlugs.isEmpty()) old.post else post, date = System.currentTimeMillis()))
        save(taste.copy(marks = if (new.empty) taste.marks - post.id else taste.marks + (post.id to new)))
    }
    /** 1 = like, -1 = hidden, 0 = no opinion. */
    fun rate(post: Post, value: Int) = mark(post) { it.copy(rating = value) }
    /** Hidden titles and genres leave every suggestion; Search and Browse show them dimmed. */
    fun hidden(post: Post): Hidden? {
        if ((taste.marks[post.id]?.rating ?: 0) < 0) return Hidden()
        if (taste.hide.isEmpty()) return null
        val index = post.genreSlugs.indexOfFirst { it in taste.hide }
        if (index < 0) return null
        return Hidden(if (post.genreSlugs.size == post.genres.size) post.genres[index] else taste.hide[post.genreSlugs[index]]?.name.orEmpty())
    }
    fun genreHidden(slug: String) = slug in taste.hide
    fun hideGenre(slug: String, name: String, on: Boolean) = save(taste.copy(hide = if (on) taste.hide + (slug to HiddenGenre(name)) else taste.hide - slug))
    /** Brings back a title, and its genres when one of those is hidden. */
    fun show(post: Post) {
        if ((taste.marks[post.id]?.rating ?: 0) < 0) rate(post, 0)
        post.genreSlugs.filter(::genreHidden).forEach { hideGenre(it, "", false) }
    }
    fun isWatched(id: String) = taste.marks[id]?.watched == true
    fun setWatched(post: Post, value: Boolean) {
        mark(post) { it.copy(watched = value) }
        if (value && resume(post.id) != null) dismiss(post)
    }
    fun noteList(post: Post, group: String, on: Boolean) = mark(post) { if (group == "favorite") it.copy(favorite = on) else it.copy(watchlist = on) }
    fun finishTastePicker(posts: List<Post>) {
        posts.forEach { rate(it, 1) }
        save(taste.copy(asked = true))
    }
    fun resetTaste() = save(TasteData(
        marks = taste.marks.filterValues { it.watched || it.rating < 0 }
            .mapValues { (_, mark) -> TasteMark(mark.post, rating = minOf(0, mark.rating), watched = mark.watched, date = mark.date) },
        asked = true, hide = taste.hide))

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
                        bring(dataFile(viewer(current.scope, id)), dataFile(viewer(new.scope, id)))
                        bring(tasteFile(viewer(current.scope, id)), tasteFile(viewer(new.scope, id)))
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

    fun rememberSearch(query: String) = save(data.copy(recentSearches = (listOf(query) + data.recentSearches.filter { !it.equals(query, ignoreCase = true) }).take(20)))
    fun clearSearches() = save(data.copy(recentSearches = emptyList()))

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
    fun resume(id: String): ProgressRecord? {
        val local = data.history[id]
        val server = data.serverProgress[id]
        if (local != null && local.updated >= (server?.updated ?: 0)) return local.takeIf { !it.finished }
        return server?.takeIf { !it.finished }
    }
    /** Removes a title from Continue Watching. It disappears at once; 30nama is told right after, and again later if that fails. */
    fun dismiss(post: Post) {
        val last = listOfNotNull(data.serverProgress[post.id], data.history[post.id]).maxByOrNull { it.updated }
        save(data.copy(dismissed = data.dismissed + post.id,
            dismissedAt = if (last == null) data.dismissedAt else data.dismissedAt + (post.id to DismissedPosition(last.fileID, last.time)),
            pendingDismissals = if (signedIn && !onDeviceOnly) data.pendingDismissals + post.id else data.pendingDismissals))
        val viewer = viewer
        scopeOfWork.launch {
            val epoch = accountEpoch
            // Let earlier reports finish first so a final heartbeat cannot revive the removed title.
            reportTail?.join()
            if (epoch != accountEpoch || viewer != this@AppStore.viewer || post.id !in data.dismissed) return@launch
            // A finished title keeps its place in History and in what the app knows about your taste.
            save(data.copy(history = if (data.history[post.id]?.finished == true) data.history else data.history - post.id,
                serverProgress = data.serverProgress - post.id))
            sendDismissals()
        }
    }
    suspend fun sendDismissals() {
        if (!signedIn || onDeviceOnly) return
        val epoch = accountEpoch
        val viewer = viewer
        for (id in data.pendingDismissals) {
            attempt { request("continue_watching_dismiss", mapOf("id" to id), retry = false) } ?: return
            if (epoch != accountEpoch || viewer != this.viewer) return
            save(data.copy(pendingDismissals = data.pendingDismissals - id))
        }
    }
    fun report(post: Post, episode: Episode, time: Double, duration: Double, final: Boolean, offline: Boolean = false, last: Boolean = false) {
        if (!time.isFinite() || !duration.isFinite() || time < 1 || duration <= 0) return
        val record = ProgressRecord(post, episode.fileID, episode.season, episode.number, floor(time), floor(duration), System.currentTimeMillis())
        save(data.copy(history = trimmed(data.history + (post.id to record)), dismissed = data.dismissed - post.id,
            dismissedAt = data.dismissedAt - post.id, pendingDismissals = data.pendingDismissals - post.id))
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
                val old = data.dismissedAt[post.id]
                if (post.id in data.pendingDismissals || old == null || file.isEmpty() ||
                    file == old.fileID && abs(position.first("time", "position").double - old.time) <= 90) continue
                save(data.copy(dismissed = data.dismissed - post.id, dismissedAt = data.dismissedAt - post.id)) // Watched further on another device.
            }
            observeServer(post, position)
            resume(post.id)?.let { records += it }
        }
        return (records + localProgress(seen).filter { onDeviceOnly || System.currentTimeMillis() - it.updated < 14 * DAY }).distinctBy { it.id }.sortedByDescending { it.updated }
    }
    /** 30nama had this position, so a title it leaves out was removed or finished there. Otherwise the report got lost and the title stays. */
    private fun reached(record: ProgressRecord) = data.serverProgress[record.id].let { it != null && it.fileID == record.fileID && abs(it.time - record.time) <= 90 }
    /** Started on this device, and left out by 30nama without having had the position. */
    fun localProgress(seen: Set<String> = emptySet()) = data.history.values.filter {
        it.id !in seen && !reached(it) && (!it.finished || readyForNext(it.id) != null) && it.id !in data.dismissed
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
