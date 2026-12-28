package app.nama30.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nama30.android.R
import app.nama30.android.core.Post
import app.nama30.android.core.ProviderError
import app.nama30.android.core.readable
import app.nama30.android.core.secureUrl
import app.nama30.android.home.TitleQuery
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.net.URI
import kotlin.math.max

/** Only 30nama's own sign-in page is ever opened. */
private fun signInPage(url: String, code: String): String {
    val uri = url.secureUrl?.let(::URI)
    return if (uri != null && uri.host.lowercase() == "30nama.com" && (uri.path == "/auth" || uri.path.startsWith("/auth/")) && (uri.port == -1 || uri.port == 443)) uri.toString()
        else "https://30nama.com/auth/" + java.net.URLEncoder.encode(code, "UTF-8").replace("+", "%20")
}

@Composable
fun LoginPage() {
    val store = LocalStore.current
    val context = LocalContext.current
    val close = { store.loginPresented = false }
    var code by remember { mutableStateOf("") }
    var link by remember { mutableStateOf<String?>(null) }
    var expires by remember { mutableLongStateOf(0) }
    var status by remember { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }
    var clock by remember { mutableLongStateOf(System.currentTimeMillis()) }
    BackHandler { close() }
    LaunchedEffect(Unit) { while (true) { clock = System.currentTimeMillis(); delay(1000) } }
    LaunchedEffect(refresh) {
        code = ""
        link = null
        status = store.tr("Requesting a sign-in code…", "دریافت کد ورود…")
        try {
            val result = store.request("qrlogin_code", retry = false, guest = true)
            code = result["code"].text.ifEmpty { throw ProviderError.InvalidResponse() }
            link = signInPage(result["url"].text, code)
            expires = System.currentTimeMillis() + 60_000
            status = store.tr("Waiting for authorization", "در انتظار تأیید")
            // The browser may cover this app for a while. The code's life is counted in real time.
            while (System.currentTimeMillis() < expires) {
                delay(5000)
                try {
                    store.signIn(store.request("qrlogin_login", mapOf("auth_code" to code), retry = false, guest = true))
                    return@LaunchedEffect
                } catch (_: ProviderError.Rejected) {} // Not confirmed yet.
                catch (problem: CancellationException) { throw problem } catch (problem: Exception) { status = problem.readable }
            }
            link = null
            status = store.tr("Code expired. Refresh to try again.", "کد منقضی شد. کد جدید دریافت کنید.")
        } catch (problem: CancellationException) { throw problem } catch (problem: Exception) { status = problem.readable }
    }
    Page("", onClose = close) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), Arrangement.spacedBy(20.dp), Alignment.CenterHorizontally) {
            Brand(112)
            Text(store.tr("Easy Login", "ورود آسان"), fontSize = 32.sp, fontWeight = FontWeight.Bold)
            Text(store.tr("Sign in on 30nama.com on this device, or scan the QR code with another device.", "در همین دستگاه وارد ۳۰نما شوید یا کد را با دستگاه دیگری اسکن کنید."),
                Modifier.widthIn(max = 440.dp), Theme.quiet, textAlign = TextAlign.Center)
            link?.let { page ->
                Code(page, store.tr("Sign-in QR code", "کد ورود"))
                SelectionContainer { Text(code, fontSize = 27.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold) }
                Text("${max(0, (expires - clock + 999) / 1000)} s", color = Theme.quiet)
                Button({ if (!browse(context, page)) status = store.tr("No browser found. Scan the QR code instead.", "مرورگری پیدا نشد. کد را اسکن کنید.") }, Modifier.widthIn(max = 440.dp).fillMaxWidth()) {
                    Glyph(R.drawable.ic_open_in_new, size = 20.dp)
                    Text(store.tr("Sign in on 30nama.com", "ورود در 30nama.com"), Modifier.padding(start = 8.dp))
                }
            }
            if (status.isNotEmpty()) Text(status, color = Theme.quiet, textAlign = TextAlign.Center)
            QuietButton(store.tr("Refresh Code", "کد جدید")) { refresh++ }
            TextButton(close) { Text(store.tr("Continue as Guest", "ادامه به عنوان مهمان"), color = Color.White) }
        }
    }
}
@Composable
private fun Code(text: String, label: String) {
    val code: BitMatrix = remember(text) { QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 0)) }
    Canvas(Modifier.background(Color.White, RoundedCornerShape(12.dp)).padding(14.dp).size(180.dp).semantics { contentDescription = label }) {
        val cell = size.width / code.width
        // A little overlap hides the hairlines between squares.
        for (y in 0 until code.height) for (x in 0 until code.width) if (code[x, y]) drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
    }
}

/** "What do you like?": three or more titles to start the suggestions with. */
@Composable
fun TastePicker() {
    val store = LocalStore.current
    var picked by remember { mutableStateOf(emptyList<Post>()) }
    var popular by remember { mutableStateOf(emptyList<Post>()) }
    var extra by remember { mutableStateOf(emptyList<Post>()) }
    var results by remember { mutableStateOf(emptyList<Post>()) }
    var query by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var searching by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    val term = query.trim()
    val shown = if (term.isNotEmpty()) results else (popular + extra).distinctBy { it.id }
    val finish = { posts: List<Post> -> store.finishTastePicker(posts); Nav.overlay = null }
    BackHandler { if (query.isNotEmpty()) query = "" else finish(emptyList()) }
    LaunchedEffect(refresh) {
        loading = true
        problem = null
        val lists = mutableListOf<List<Post>>()
        try {
            // A mix of kinds, so the answer says something about each of them.
            for (kind in listOf(TitleQuery("movie", score = 7.5), TitleQuery("series", score = 7.5), TitleQuery("anime", score = 8.0)))
                lists += kind.run(store, 1).filter { store.hidden(it) == null }.take(if (kind.kind == "anime") 8 else 24)
        } catch (error: CancellationException) { throw error } catch (error: Exception) { problem = error.readable }
        // Shown once all lists are in, so no title changes place.
        popular = (0 until 24).flatMap { index -> lists.mapNotNull { it.getOrNull(index) } }.distinctBy { it.id }
        loading = false
    }
    LaunchedEffect(term, refresh) {
        results = emptyList()
        searching = term.isNotEmpty()
        if (term.isEmpty()) return@LaunchedEffect
        delay(400)
        try { results = store.request("search", mapOf("query" to term.replace('ي', 'ی').replace('ك', 'ک'), "streamonly" to "false", "page" to "1"), ttl = 600).posts.distinctBy { it.id } }
        catch (error: CancellationException) { throw error } catch (error: Exception) { problem = error.readable }
        searching = false
    }
    val busy = if (term.isEmpty()) loading else searching
    Page(store.tr("What do you like?", "چه دوست دارید؟"), actions = {
        TextButton({ finish(emptyList()) }) { Text(if (store.taste.asked) store.tr("Cancel", "انصراف") else store.tr("Skip", "رد کردن"), color = Color.White) }
        Button({ finish(picked) }, enabled = picked.size >= 3) { Text(if (picked.size < 3) "${picked.size}/3" else store.tr("Done (${picked.size})", "تمام (${picked.size})")) }
    }, brand = false) {
        SearchField(query, store.tr("Search any title", "جستجوی هر عنوان"), Modifier.padding(horizontal = 16.dp)) { query = it }
        LazyVerticalGrid(GridCells.Adaptive(100.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            wide {
                Text(store.tr("Pick 3 or more movies or series you love. Home will suggest more like them, and it keeps learning as you watch and rate.",
                    "۳ فیلم یا سریال یا بیشتر که دوست دارید انتخاب کنید. خانه عنوان‌های مشابه پیشنهاد می‌دهد و با تماشا و امتیاز شما دقیق‌تر می‌شود."), color = Theme.quiet, fontSize = 14.sp, lineHeight = 20.sp)
            }
            if (shown.isEmpty() && !busy) problem?.let { wide { Retry(it) { refresh++ } } }
            items(shown, { it.id }) { post ->
                val on = picked.any { it.id == post.id }
                val title = post.title.value(store.fa)
                Column(Modifier.clickable {
                    picked = if (on) picked.filter { it.id != post.id } else picked + post
                    if (!on && term.isNotEmpty() && extra.none { it.id == post.id }) extra = extra + post
                }.semantics { selected = on }, Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.aspectRatio(2f / 3).clip(RoundedCornerShape(10.dp))) {
                        Artwork(post.poster, title, Modifier.fillMaxSize())
                        if (on) {
                            Box(Modifier.fillMaxSize().border(3.dp, Theme.red, RoundedCornerShape(10.dp)))
                            Box(Modifier.align(Alignment.BottomEnd).padding(7.dp).size(26.dp).background(Theme.red, CircleShape), Alignment.Center) { Glyph(R.drawable.ic_check, size = 18.dp) }
                        }
                    }
                    Text(title, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (busy && shown.isEmpty()) items(12) { Box(Modifier.aspectRatio(2f / 3).background(Theme.card, RoundedCornerShape(10.dp)), Alignment.Center) { Busy(size = 24.dp) } }
            if (term.isNotEmpty() && !busy && results.isEmpty() && problem == null) wide { Empty(store.tr("No matching titles", "عنوانی یافت نشد"), R.drawable.ic_search) }
        }
    }
}
