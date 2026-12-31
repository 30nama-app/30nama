package app.nama30.android.tv

import android.annotation.SuppressLint
import android.os.SystemClock
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.nama30.android.App
import app.nama30.android.core.AppJson
import app.nama30.android.core.Http
import app.nama30.android.core.J
import app.nama30.android.core.Post
import app.nama30.android.core.Prefs
import app.nama30.android.core.attempt
import app.nama30.android.core.obj
import app.nama30.android.core.readable
import app.nama30.android.core.secureUrl
import app.nama30.android.player.Episode
import app.nama30.android.ui.Nav
import app.nama30.android.ui.Tab
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Where the TV app listens at home. The same address is in the code the TV shows. Kept encrypted on this device. */
@Serializable
data class TVAddress(
    val host: String, val port: Int,
    /** The TV's own random key: the address answers only with it. */
    val key: String,
    /** For turning the TV on: its Wi-Fi number, the permission it gave this phone, and the fingerprint of its certificate. */
    val mac: String? = null, val token: String? = null, val pin: String? = null,
) {
    companion object {
        private val form = Regex("""^(?:http://)?(\d{1,3}(?:\.\d{1,3}){3}):(\d{2,5})/([a-z2-9]{8})/?(?:#[a-z2-9]*)?$""")
        /** "192.168.1.20:8131/abcd2345", with or without http://. */
        fun from(text: String): TVAddress? {
            val part = form.find(text.trim().lowercase())?.groupValues ?: return null
            val port = part[2].toIntOrNull()?.takeIf { it in 1024..65535 } ?: return null
            return if (HomeNet.home(part[1])) TVAddress(part[1], port, part[3]) else null
        }
    }
}

private fun now() = SystemClock.elapsedRealtime()

/** What the TV shows and plays, as it tells it to a phone: names, pictures and positions. */
data class TVState(
    val open: Boolean, /** When the TV asked for a sync, in its own time. */ val sync: Double, val play: Film?, val last: Last?, val who: List<Person>, private val date: Long = now(),
) {
    /** How subtitles look on the TV: seconds later than the film, letter size, color and brightness. */
    data class Look(val later: Double, val size: Int, val color: String, val light: Double)
    data class Film(
        val id: String, val name: String, val sub: String, val picture: String?, val season: String, val episode: String, val time: Double, val paused: Boolean, val subtitle: String,
        val still: Boolean, val duration: Double, val loading: Boolean, val next: String, val subtitles: List<String>, val skip: String,
        /** Why no file of it plays, in the TV's own words. */
        val broken: String,
        /** Nothing when the TV's version cannot change it from a phone. */
        val look: Look?,
    )
    data class Last(val id: String, val name: String, val sub: String, val picture: String?, val left: Int)
    data class Person(val id: String, val name: String, val color: String)

    /** The second the film is at by now. */
    fun time(at: Long = now()): Double {
        if (play == null || play.duration <= 0) return 0.0
        return min(play.time + if (play.still || play.paused) 0.0 else max(0, at - date) / 1000.0, play.duration)
    }
    fun with(film: Film?) = copy(play = film, date = now())
    companion object {
        fun from(value: J): TVState {
            val film = value["play"]
            val old = value["last"]
            val look = film["look"]
            return TVState(value["open"].truth, value["sync"].double,
                film["id"].text.ifEmpty { null }?.let { id ->
                    Film(id, film["name"].text, film["sub"].text, film["pic"].text.secureUrl, film["s"].text, film["e"].text, film["t"].double, film["paused"].truth, film["cc"].text,
                        film["still"].truth, film["d"].double, film["load"].truth, film["next"].text, film["subs"].array.map { it.text }, film["skip"].text, film["bad"].text,
                        if (look["size"].int > 0) Look(look["off"].double, look["size"].int, look["color"].text, look["dim"].double) else null)
                },
                old["id"].text.ifEmpty { null }?.let { Last(it, old["name"].text, old["sub"].text, old["pic"].text.secureUrl, old["left"].int) },
                value["who"].array.map { Person(it["id"].text, it["name"].text, it["color"].text) })
        }
    }
}

sealed class TVError(en: String, fa: String) : Exception(if (Prefs.language == "fa") fa else en) {
    class NotConnected : TVError("No TV is connected yet. Open TV in the menu.", "هنوز تلویزیونی وصل نیست. در منو، تلویزیون را باز کنید.")
    class Away : TVError("The TV does not answer. Turn it on, and check that this phone is on the same Wi-Fi.", "تلویزیون جواب نمی‌دهد. روشنش کنید و ببینید گوشی به همان وای‌فای وصل است.")
    class Closed : TVError("30nama is closed on the TV.", "30nama در تلویزیون بسته است.")
    class Starting : TVError("The TV is still starting. Try again in a moment.", "تلویزیون هنوز در حال روشن شدن است. کمی بعد دوباره امتحان کنید.")
    class NeedsPermission : TVError("The TV has not allowed this phone yet. Turn it on with its own remote, then tap Allow This Phone under TV in the menu.",
        "تلویزیون به این گوشی اجازه نداده است. با کنترل روشنش کنید و در بخش تلویزیون «اجازه گرفتن از تلویزیون» را بزنید.")
    class Denied : TVError("The TV did not allow it. Try again and choose Allow on the TV.", "تلویزیون اجازه نداد. دوباره امتحان کنید و در تلویزیون «اجازه» را بزنید.")
    class OtherAccount : TVError("The TV is signed in to another account. Sign in to the same one on both to sync.", "تلویزیون با حساب دیگری وارد شده است. برای همگام‌سازی، در هر دو با یک حساب وارد شوید.")
    class OtherProfile : TVError("This profile is not on the TV: it was deleted there, or the TV has no room for another one.", "این پروفایل در تلویزیون نیست: آنجا حذف شده یا تلویزیون جای پروفایل دیگری ندارد.")
    class NotStarted : TVError("It has not started on the TV yet. Have a look at the TV.", "هنوز در تلویزیون شروع نشده است. به صفحهٔ تلویزیون نگاه کنید.")
    class Failed : TVError("That did not work. Try again.", "انجام نشد. دوباره امتحان کنید.")
}

/**
 * The 30nama app on the TV, reached over the home Wi-Fi: the same door the phone page uses (tizen-app/service/phone.js), and the same rules as
 * ios-app/Nama/TV/TVLink.swift. Titles, positions and orders pass here. The account and the OpenAI key never do.
 */
object TVLink {
    private const val STORE = "tv-address-v1"
    private const val APP = "Nama30TvAp.Nama30TV"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val store get() = App.store
    private fun tr(en: String, fa: String) = store.tr(en, fa)

    var address by mutableStateOf<TVAddress?>(null)
        private set
    var state by mutableStateOf<TVState?>(null)
        private set
    /** What is being done for the viewer right now, and what went wrong with it. */
    var step by mutableStateOf<String?>(null)
        private set
    var problem by mutableStateOf<String?>(null)
    /** A sync from the logo: whether it runs, and what it says. */
    var pressed by mutableStateOf(false)
        private set
    var said by mutableStateOf<String?>(null)
        private set
    /** The remote is on the screen. */
    var remote by mutableStateOf(false)
        private set
    /** Whether the TV itself is on, asked only while the remote is open. Nothing until it is known. */
    var power by mutableStateOf<Boolean?>(null)
        private set
    /** A TV from a link that the viewer has not agreed to yet. */
    var offered by mutableStateOf<TVAddress?>(null)
    /** When the histories of both were last the same. */
    var synced by mutableStateOf<Long?>(null)
        private set
    var syncProblem by mutableStateOf<String?>(null)
        private set

    private var active = false
    private var poll: Job? = null
    private var job: Job? = null
    private var misses = 0
    private var syncing = false
    private var asked = 0.0
    private var tried = 0L
    /** A chance to sync: this app, the remote or the TV's app was just opened, or something was watched there. */
    private var due = true
    /** The profile that was synced last, and when all of them were. */
    private var viewer: String? = null
    private var allSynced = 0L
    private var orders = 0
    /** Where the film was sent to. The TV needs a moment to get there, and until then it still tells the old second. */
    private class Aim(val id: String, val time: Double, val until: Long = now() + 8000)
    private var aim: Aim? = null
    private var jump: Job? = null
    private var dress: Job? = null
    private var dressed: TVState.Look? = null
    /** Samsung's remote channel stays open while the remote is, so that every button answers at once. */
    private class Line(val socket: WebSocket, val host: String) { @Volatile var open = true }
    private var channel: Line? = null
    private var typed: Job? = null
    private var typing = 0
    /** Just turned off: its helper answers for some seconds more, as if nothing had happened. */
    private var dozing = 0L

    fun open() { address = store.secrets.load(STORE)?.let { try { AppJson.decodeFromString(TVAddress.serializer(), it) } catch (_: Exception) { null } } }
    val connected get() = address != null
    /** The TV allowed this phone to be its remote. */
    val allowed get() = address?.token != null
    /** Only Samsung TVs tell their Wi-Fi number and take the buttons of a remote. */
    val samsung get() = allowed || address?.mac != null

    // Connecting

    fun connect(new: TVAddress) {
        // The key belongs to the TV, so a new address with the same key is the same TV.
        val old = address?.takeIf { it.key == new.key }
        save(if (old == null) new else new.copy(mac = old.mac, token = old.token, pin = old.pin))
        hangUp()
        state = null; power = null; aim = null; misses = 0; offered = null; problem = null; synced = null; syncProblem = null; tried = 0; asked = 0.0; due = true
        watch()
        scope.launch { info() }
    }
    fun disconnect() {
        store.secrets.remove(STORE)
        for (work in listOf(poll, job, jump, dress)) work?.cancel()
        jump = null; dress = null
        hangUp()
        address = null; state = null; power = null; step = null; problem = null
    }
    private fun save(new: TVAddress) {
        address = new
        try { store.secrets.save(STORE, AppJson.encodeToString(TVAddress.serializer(), new)) } catch (_: Exception) {}
    }

    /** Brings the viewer to the remote. */
    fun show() { Nav.home(Tab.TV) }
    /** The remote's page came or went. */
    fun remote(on: Boolean) {
        if (on == remote) return
        remote = on
        due = due || on
        watch()
        if (!on) hangUp()
    }

    // What the TV is doing

    /** Asks once a second while the remote is open or a film plays, seldom otherwise, and never in the background. */
    fun watch(on: Boolean = active) {
        if (on != active) {
            active = on
            if (on) due = true else leave()
        }
        poll?.cancel()
        if (!active || address == null) return hangUp()
        poll = scope.launch {
            while (true) {
                if (now() < dozing) { delay(1000); continue }
                refresh(if (remote) 2500 else 4000)
                if (remote && step == null) {
                    if (state?.open == true) power = true
                    else {
                        val on = info()?.let { it["device"]["PowerState"].text != "standby" } ?: (state != null)
                        if (step == null) power = on
                    }
                }
                delay(if (remote || state?.play != null) 1000 else 8000)
            }
        }
    }
    private suspend fun refresh(timeout: Long = 4000): Boolean {
        val from = address ?: return false
        val sent = orders
        val answer = attempt { HomeNet.call(from.host, from.port, "/${from.key}/state", timeout = timeout) }
        if (from.key != address?.key) return false
        val value = answer?.takeIf { it.code == 200 }?.let { J.parse(it.text) }
        if (value == null) {
            misses++
            if (misses > 1) state = null
            return false
        }
        misses = 0
        if (sent == orders) { // not when something was asked for meanwhile
            var new = TVState.from(value)
            val film = new.play
            val to = aim
            if (to != null && film != null && film.id == to.id && film.broken.isEmpty() && now() < to.until && (jump != null || abs(film.time - to.time) > 6)) new = new.with(film.copy(time = to.time, still = true))
            else aim = null
            val before = state?.play
            if (dress != null && before?.look != null && new.play?.id == before.id) new = new.copy(play = new.play.copy(look = before.look))
            if (new.open && state?.open != true || before != null && new.play?.id != before.id) due = true
            state = new
        }
        if (state?.open == true && remote) power = true
        syncIfDue()
        return true
    }

    // The same history on both

    /** When something last changed here that the TV should have too. */
    private val newest: Long
        get() {
            val taste = store.taste
            val data = store.data
            return listOfNotNull(store.picks?.date, store.mine.newest, data.history.values.maxOfOrNull { it.updated }, data.dismissedOn.values.maxOrNull(), data.searchedOn.values.maxOrNull(),
                data.clearedOn.values.maxOrNull(), data.episodes.values.maxOfOrNull { title -> title.values.maxOfOrNull { it.said } ?: 0 }, taste.marks.values.maxOfOrNull { it.date }, taste.off.values.maxOrNull(), taste.hide.values.maxOfOrNull { it.date }, taste.titles.values.maxOfOrNull { it.date }).max()
        }
    private val changed get() = newest > (synced ?: 0)
    /**
     * By itself, at every chance while both apps are open: see [due], when the TV asks, after a change here, when somebody else is watching, and every
     * five minutes. While a film plays here its place changes all the time, so then once a minute.
     */
    private fun syncIfDue() {
        val state = state ?: return
        if (!state.open || syncing || store.choosingProfile) return
        val time = System.currentTimeMillis()
        val other = viewer != store.viewer
        val wait = if (due || other) 10 else if (syncProblem != null) 60 else if (!changed) 300 else if (time - newest > 12_000) 15 else 60
        val since = time - tried
        if (since <= wait * 1000 && !(state.sync > asked && since > 2000)) return
        // The other profiles change seldom: they go along at every chance, but not after each change in this one.
        val all = due || other || state.sync > asked || time - allSynced > 300_000
        asked = max(asked, state.sync)
        scope.launch { attempt { sync(all = all) } }
    }
    /** This app is being left: what changed since the last sync still goes out. */
    private fun leave() {
        if (state?.open == true && changed && !syncing) scope.launch { attempt { sync(all = false, timeout = 5000) } }
    }
    /** Before something that needs both to be the same, for three seconds or so at most. Nothing fails when it does not work. */
    private suspend fun catchUp() {
        for (turn in 0 until 15) if (syncing) delay(200)
        if (due || changed || viewer != store.viewer) attempt { sync(all = false, timeout = 3000) }
    }
    /**
     * Both ways in one go: the TV gets what this phone knows and answers with what it knew. The newest of each stays.
     * [all]: first both get the same profiles, and after the one in use the others follow.
     */
    suspend fun sync(tap: Boolean = false, all: Boolean = true, timeout: Long = 15_000): Int {
        val to = address ?: throw TVError.NotConnected()
        if (syncing) return 0
        val account = store.session?.scope
        val started = System.currentTimeMillis()
        syncing = true; tried = started; viewer = store.viewer
        if (all) due = false
        suspend fun swap(order: JsonObject): J {
            val answer = try { HomeNet.call(to.host, to.port, "/${to.key}/sync", order.toString(), timeout) } catch (_: IOException) { throw TVError.Away() }
            if (answer.code == 409) throw TVError.Closed()
            val value = (if (answer.code == 200 && account == store.session?.scope) J.parse(answer.text) else null) ?: throw TVError.Failed()
            when (value["error"].text) {
                "" -> return value
                "account" -> throw TVError.OtherAccount()
                "profile" -> throw TVError.OtherProfile()
                else -> throw TVError.Failed()
            }
        }
        suspend fun share(profile: String, tap: Boolean): Int {
            val value = swap(store.syncOut(profile, to.key, tap))
            return store.syncIn(value, profile) + value["n"].int
        }
        try {
            var count = 0
            var met = false
            if (all && store.signedIn) try {
                val value = swap(store.peopleOut(to.key))
                if (!value["people"].isNull) { count = store.meet(value) + value["met"].int; met = true }
            } catch (_: TVError.OtherProfile) {} // a TV app from before this answers that it does not know the profile
            val everyone = store.everyone
            // The one in use can have been deleted on the TV. The others go on then.
            var missing: TVError? = null
            try { count += share(everyone[0], tap) } catch (error: TVError.OtherProfile) { if (met) missing = error else throw error }
            if (missing == null) { synced = started; syncProblem = null }
            if (met) for (profile in everyone.drop(1)) {
                // There is no room for it on the TV: the rest still goes on.
                try { count += share(profile, false) } catch (_: TVError.OtherProfile) { continue } catch (error: CancellationException) { throw error } catch (_: Exception) { return count }
            }
            if (all) allSynced = System.currentTimeMillis()
            if (missing != null) throw missing
            return count
        } catch (error: CancellationException) { throw error } catch (error: Exception) { syncProblem = error.readable; throw error } finally { syncing = false }
    }
    /** The logo was tapped. Says what happens, and for a moment how it ended. */
    fun syncNow() {
        if (pressed) return
        pressed = true
        said = tr("Syncing with the TV…", "همگام‌سازی با تلویزیون…")
        scope.launch {
            for (turn in 0 until 25) if (syncing) delay(200)
            said = try {
                if (sync(tap = true) == 0) tr("Phone and TV are the same", "گوشی و تلویزیون یکی هستند") else tr("Synced with the TV", "با تلویزیون همگام شد")
            } catch (error: CancellationException) { throw error } catch (error: Exception) { error.readable }
            pressed = false
            delay(4000)
            if (!pressed) said = null
        }
    }

    // Orders

    suspend fun send(vararg order: Pair<String, Any?>) {
        val to = address ?: throw TVError.NotConnected()
        orders++
        try {
            val answer = try { HomeNet.call(to.host, to.port, "/${to.key}", obj(*order).toString()) } catch (_: IOException) { throw TVError.Away() }
            if (answer.code == 409) throw TVError.Closed()
            if (answer.code != 200) throw TVError.Failed()
        } finally { orders++ }
    }
    /** A button of the remote. What it changes shows at once; the TV confirms it a moment later. */
    fun press(name: String, time: Double? = null, id: String? = null) {
        val old = state ?: return
        val order = listOfNotNull("do" to name, time?.let { "t" to it }, id?.let { "id" to it }).toTypedArray()
        val at = old.time()
        var film = old.play?.copy(time = if (name == "seek") time ?: at else at)
        if (name == "seek" && film != null) aim = Aim(film.id, film.time) else if (name != "sub") aim = null
        if (name == "toggle") film = film?.copy(paused = !film.paused)
        if (name == "sub" && id != null) film = film?.copy(subtitle = id)
        state = old.with(if (name == "stop") null else film)
        problem = null
        scope.launch {
            try {
                send(*order)
                delay(450)
                refresh()
            } catch (error: CancellationException) { throw error } catch (error: Exception) { problem = error.readable }
        }
    }
    /** Ten seconds on or back. Several taps in a row become one jump, or the TV would stop to load after each. */
    fun skip(seconds: Double) {
        val old = state ?: return
        val film = old.play?.takeIf { it.duration > 0 } ?: return
        val time = (old.time() + seconds).coerceIn(0.0, max(0.0, film.duration - 2))
        aim = Aim(film.id, time)
        state = old.with(film.copy(time = time, still = true))
        jump?.cancel()
        jump = scope.launch {
            delay(400)
            jump = null
            press("seek", Math.rint(time))
        }
    }
    /** Subtitles on the TV. Shows at once; several taps in a row are sent as one. */
    fun dress(change: (TVState.Look) -> TVState.Look) {
        val state = state ?: return
        val film = state.play ?: return
        val old = film.look ?: return
        val look = change(old)
        if (look == old) return
        if (dress == null) dressed = old
        this.state = state.with(film.copy(look = look, time = state.time()))
        dress?.cancel()
        dress = scope.launch {
            delay(300)
            val before = dressed
            try {
                if (look.later != before?.later) send("do" to "look", "id" to "off", "v" to look.later)
                if (look.size != before?.size) send("do" to "look", "id" to "size", "v" to look.size)
                if (look.color != before?.color) send("do" to "look", "id" to "color", "v" to look.color)
                if (look.light != before?.light) send("do" to "look", "id" to "dim", "v" to look.light)
                delay(450)
            } catch (error: CancellationException) { throw error } catch (error: Exception) { problem = error.readable }
            dress = null
            refresh()
        }
    }
    /** Longer work: shows what is happening on the remote, and what went wrong. */
    fun run(words: String, work: suspend () -> Unit) {
        job?.cancel()
        step = words
        problem = null
        job = scope.launch {
            try { work() } catch (error: CancellationException) { throw error } catch (error: Exception) { problem = error.readable }
            step = null
        }
    }
    /** Turns the TV on and opens 30nama when needed, then plays. Without a place, the TV starts where the title was left. */
    suspend fun play(id: String, season: String = "", episode: String = "", at: Double? = null) {
        bring()
        catchUp() // the TV starts where this phone left the title
        send(*listOfNotNull("do" to "play", "id" to id, if (episode.isEmpty()) null else "s" to season, if (episode.isEmpty()) null else "e" to episode, at?.let { "t" to floor(it) }).toTypedArray())
        if (!settle { it.play?.id == id }) throw TVError.NotStarted()
    }
    suspend fun resumeLast() {
        bring()
        catchUp()
        send("do" to "continue")
        if (!settle { it.play != null }) throw TVError.NotStarted()
    }
    /** Waits a little for what was asked to be seen on the TV. */
    private suspend fun settle(done: (TVState) -> Boolean): Boolean {
        repeat(12) {
            delay(500)
            if (refresh() && state?.let(done) == true) return true
        }
        return false
    }
    /** From a title in this app. Only a profile kept on this phone alone knows its place better than the TV. */
    fun playTitle(post: Post, episode: Episode? = null) {
        show()
        val place = if (store.onDeviceOnly) store.resume(post.id) else null
        val known = place?.takeIf { episode == null || episode.matches(it) }
        val name = post.title.value(store.fa)
        run(tr("Starting $name on the TV", "شروع «$name» در تلویزیون")) { play(post.id, episode?.season ?: known?.season.orEmpty(), episode?.number ?: known?.episode.orEmpty(), known?.time) }
    }

    // Turning on and opening

    /** 30nama open on the TV, from any state the TV can be woken from. */
    suspend fun bring() {
        if (address == null) throw TVError.NotConnected()
        if (now() > dozing && refresh(2500) && state?.open == true) return choose()
        dozing = 0
        val end = now() + 23_000
        var asked = false
        var seen = false
        var woken = false
        var resting: Long? = null
        var launched = -100_000L
        while (now() < end) {
            val info = info()
            if (info != null) {
                seen = true
                if (info["device"]["PowerState"].text == "standby") {
                    if (step != null) step = tr("Turning on the TV", "روشن کردن تلویزیون")
                    // The power key switches, so it would turn off a TV that is already starting from the wake-up packet.
                    // That one gets a moment to finish; a TV that answers at once only needs the key.
                    val since = resting ?: now()
                    resting = since
                    if (!asked && (!woken || now() - since > 4000)) {
                        asked = true
                        if (!allowed) throw TVError.NeedsPermission()
                        key("KEY_POWER")
                    }
                } else if (now() - launched > 8000) {
                    if (step != null) step = tr("Opening 30nama on the TV", "باز کردن 30nama در تلویزیون")
                    launched = now()
                    address?.let { attempt { HomeNet.call(it.host, 8001, "/api/v2/applications/$APP", "", 3000) } }
                }
            } else {
                if (step != null) step = tr("Turning on the TV", "روشن کردن تلویزیون")
                address?.let { to -> to.mac?.let { HomeNet.wake(to.host, it) } }
                woken = true
            }
            delay(600)
            if (refresh(1500) && state?.open == true) return choose()
        }
        throw if (seen) TVError.Starting() else TVError.Away()
    }
    /** The TV asks who is watching: this phone's own profile, when the TV knows somebody by that name. */
    private suspend fun choose() {
        val name = store.profile.name.trim()
        val person = state?.who?.firstOrNull { it.name.trim().equals(name, ignoreCase = true) } ?: return
        attempt { send("do" to "who", "id" to person.id) }
    }
    /** The power key switches, so it is pressed only when the TV says that it is on. A film is closed first, which keeps its place. */
    suspend fun turnOff() {
        if (address == null) throw TVError.NotConnected()
        if (!allowed) throw TVError.NeedsPermission()
        val says = (info() ?: throw TVError.Away())["device"]["PowerState"].text
        if (says != "standby") {
            if (refresh(2000) && state?.open == true) {
                if (state?.play != null) {
                    attempt { send("do" to "stop") }
                    delay(900)
                    due = true
                }
                catchUp() // so that it can go on here
            }
            key("KEY_POWER")
            delay(400) // the press has to get out first
            hangUp()
            if (says.isNotEmpty()) { // older TVs do not tell
                var off = false
                for (turn in 0 until 12) {
                    delay(500)
                    off = info()?.let { it["device"]["PowerState"].text == "standby" } ?: true
                    if (off) break
                }
                if (!off) throw TVError.Failed()
            }
        }
        state = null; aim = null; power = false; dozing = now() + 8000
    }
    /** A button of the TV's own remote: volume, arrows, Back. They reach the TV in the order they were pressed. */
    fun button(name: String) {
        if (typing >= 6) return // held down while the TV does not answer
        typing++
        problem = null
        val before = typed
        typed = scope.launch {
            before?.join()
            try { key(name) } catch (error: CancellationException) { throw error } catch (error: Exception) { problem = error.readable } finally { typing-- }
        }
    }
    private fun hangUp() {
        channel?.socket?.cancel()
        channel = null
    }
    /** What the TV itself says about its power. Also remembers its Wi-Fi number, for when it is off. */
    private suspend fun info(): J? {
        val host = address?.host ?: return null
        val value = attempt { HomeNet.call(host, 8001, "/api/v2/", timeout = 2000) }?.takeIf { it.code == 200 }?.let { J.parse(it.text) } ?: return null
        val mac = value["device"]["wifiMac"].text
        address?.let { if (it.host == host && mac.isNotEmpty() && mac != it.mac) save(it.copy(mac = mac)) }
        return value
    }
    /** Once, while the TV is on: it asks there whether this phone may be a remote. */
    suspend fun allowPower() {
        if (address == null) throw TVError.NotConnected()
        if (info()?.get("device")?.get("TokenAuthSupport")?.truth != true) throw TVError.Away()
        val old = address ?: throw TVError.NotConnected()
        save(old.copy(token = null, pin = null))
        try { if (!key(null, 40_000)) throw TVError.Denied() } catch (error: Exception) {
            // A second try that fails does not take away the permission that worked.
            address?.let { if (it.key == old.key && it.token == null) save(it.copy(token = old.token, pin = old.pin)) }
            throw error
        }
    }
    /** Samsung's own remote channel. The TV signs it itself, so its certificate is remembered the first time and must stay the same. */
    private suspend fun key(name: String?, patience: Long = 6000): Boolean {
        val to = address ?: throw TVError.NotConnected()
        channel?.let { if (name != null) { if (it.host == to.host && it.open && it.socket.send(click(name))) return true; hangUp() } }
        val url = HttpUrl.Builder().scheme("https").host(to.host).port(8002).addPathSegments("api/v2/channels/samsung.remote.control")
            .addQueryParameter("name", Base64.encodeToString("30nama".toByteArray(), Base64.NO_WRAP)).apply { to.token?.let { addQueryParameter("token", it) } }.build()
        val trust = PinnedTrust(to.pin)
        val inbox = Channel<String>(Channel.UNLIMITED)
        lateinit var line: Line
        val socket = client(to.host, trust).newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) { inbox.trySend(text) }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); end() }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = end()
            private fun end() { inbox.close(); scope.launch { line.open = false } }
        })
        line = Line(socket, to.host)
        var kept = false
        try {
            val value = withTimeoutOrNull(patience) {
                for (text in inbox) {
                    val value = J.parse(text) ?: continue
                    when (value["event"].text) {
                        "ms.channel.connect" -> return@withTimeoutOrNull value
                        "ms.channel.unauthorized", "ms.channel.timeOut" -> throw TVError.Denied()
                    }
                }
                null
            } ?: throw if (name == null) TVError.Denied() else TVError.Away()
            address?.let { old ->
                if (old.host != to.host) return@let
                val new = old.copy(token = value["data"]["token"].text.ifEmpty { old.token }, pin = old.pin ?: trust.seen)
                if (new != old) save(new)
            }
            if (name != null) {
                if (!socket.send(click(name))) throw TVError.Away()
                if (remote && name != "KEY_POWER") { hangUp(); channel = line; kept = true } else delay(400)
            }
            return allowed
        } finally { if (!kept) socket.cancel() }
    }
    private fun click(name: String) =
        obj("method" to "ms.remote.control", "params" to obj("Cmd" to "Click", "DataOfCmd" to name, "Option" to "false", "TypeOfRemote" to "SendRemoteKey")).toString()
    private fun client(host: String, trust: PinnedTrust): OkHttpClient {
        val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), SecureRandom()) }
        // The name in a TV's certificate is never its address. The fingerprint is what counts.
        return Http.strict.newBuilder().sslSocketFactory(tls.socketFactory, trust).hostnameVerifier { name, _ -> name == host }.connectTimeout(5, TimeUnit.SECONDS).readTimeout(0, TimeUnit.SECONDS).build()
    }
}

/** Trusts one self-signed certificate of one address: the one seen first. */
@SuppressLint("CustomX509TrustManager")
private class PinnedTrust(private val pin: String?) : X509TrustManager {
    @Volatile var seen: String? = null
        private set
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = throw CertificateException()
    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        val leaf = chain?.firstOrNull() ?: throw CertificateException()
        val print = MessageDigest.getInstance("SHA-256").digest(leaf.encoded).joinToString("") { "%02x".format(it) }
        if (pin != null && pin != print) throw CertificateException("Another certificate")
        seen = print
    }
    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}
