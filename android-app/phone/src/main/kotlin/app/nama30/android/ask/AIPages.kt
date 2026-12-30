package app.nama30.android.ask

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import app.nama30.android.R
import app.nama30.android.core.AppStore
import app.nama30.android.core.Post
import app.nama30.android.tv.PlayBadge
import app.nama30.android.tv.PlayOnTVIcon
import app.nama30.android.ui.Artwork
import app.nama30.android.ui.Busy
import app.nama30.android.ui.Card
import app.nama30.android.ui.Glyph
import app.nama30.android.ui.IconButton
import app.nama30.android.ui.Line
import app.nama30.android.ui.LocalStore
import app.nama30.android.ui.Nav
import app.nama30.android.ui.Note
import app.nama30.android.ui.Opens
import app.nama30.android.ui.Pill
import app.nama30.android.ui.PosterCard
import app.nama30.android.ui.Screen
import app.nama30.android.ui.Section
import app.nama30.android.ui.Theme
import app.nama30.android.ui.Toggle
import app.nama30.android.ui.Waiting
import app.nama30.android.ui.browse
import app.nama30.android.ui.fieldColors
import app.nama30.android.ui.held
import java.net.URI

@Composable
private fun Heading(text: String) = Text(text, color = Theme.quiet, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
@Composable
private fun Body(text: String) = Text(text, fontSize = 15.sp, lineHeight = 21.sp)
@Composable
private fun Small(text: String, modifier: Modifier = Modifier) = Text(text, modifier, Theme.quiet, fontSize = 13.sp, lineHeight = 18.sp)
private fun choosing(store: AppStore) = store.tr("Choosing titles… up to a minute", "در حال انتخاب… تا یک دقیقه")

// Picked by AI

/** The row on Home, right after Continue Watching. `filler`: popular titles, for the picture of somebody who has watched little so far. */
@Composable
fun PickRail(filler: List<Post> = emptyList()) {
    val store = LocalStore.current
    // What was watched or hidden since then is left out.
    val items = store.picks?.items.orEmpty().filter { !store.unwanted(it.post) && !store.isWatched(it.post.id) }.distinctBy { it.post.id }
    if (items.isEmpty() && !AskKey.saved) return
    val busy = PickMaker.busy
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Text(store.tr("Picked by AI", "انتخاب هوش مصنوعی"), fontSize = 21.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold)
                Glyph(R.drawable.ic_sparkles, size = 18.dp, tint = Theme.red)
                Box(Modifier.weight(1f))
                if (AskKey.saved && items.isNotEmpty()) {
                    if (busy) Box(Modifier.size(48.dp), Alignment.Center) { Busy(size = 20.dp) }
                    else IconButton(R.drawable.ic_refresh, store.tr("New AI Picks", "پیشنهادهای تازه"), 22.dp, Theme.red) { PickMaker.refresh(store) }
                }
            }
            store.picks?.about?.takeIf { items.isNotEmpty() && it.isNotEmpty() }?.let { Text(if (busy) choosing(store) else it, color = Theme.quiet, fontSize = 14.sp, lineHeight = 19.sp) }
            PickMaker.problem(store)?.let { Note(it) }
        }
        if (items.isEmpty()) First(filler)
        else LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(items, { it.post.id }) { PosterCard(it.post, Modifier.width(140.dp), note = it.reason) }
            // The last card: everything was looked at, so a new list is one tap away.
            if (AskKey.saved) item("more") {
                Column(Modifier.width(140.dp).clickable(!busy) { PickMaker.refresh(store) }, Arrangement.spacedBy(7.dp)) {
                    Box(Modifier.height(210.dp).clip(RoundedCornerShape(10.dp))) {
                        Fan(items.mapNotNull { it.post.poster }.takeLast(3))
                        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp).size(46.dp).background(Theme.red, CircleShape), Alignment.Center) {
                            if (busy) Busy(size = 22.dp) else Glyph(R.drawable.ic_refresh, size = 24.dp)
                        }
                    }
                    Text(store.tr("New Picks", "پیشنهادهای تازه"), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}
@Composable
private fun First(filler: List<Post>) {
    val store = LocalStore.current
    // Titles this person watched or liked, for the picture above the first button.
    val marks = store.taste.marks.values.filter { it.rating >= 0 && (it.favorite || it.rating > 0 || it.watched) }.sortedByDescending { it.date }.map { it.post }
    val recent = store.data.history.values.sortedByDescending { it.updated }.map { it.post }
    Card(Modifier.padding(horizontal = 16.dp)) {
        Box(Modifier.fillMaxWidth().height(170.dp).clip(RoundedCornerShape(10.dp))) { Fan((marks + recent + filler).distinctBy { it.id }.mapNotNull { it.poster }.take(3)) }
        Text(store.tr("ChatGPT picks titles from what you loved, liked, disliked and watched. A list costs a few cents and only changes when you ask.",
            "ChatGPT از روی آنچه دوست دارید، دوست ندارید یا دیده‌اید انتخاب می‌کند. هر فهرست چند سنت هزینه دارد و فقط وقتی بخواهید عوض می‌شود."), color = Theme.quiet, fontSize = 14.sp, lineHeight = 20.sp)
        Pill(if (PickMaker.busy) choosing(store) else store.tr("Get AI Picks", "گرفتن پیشنهاد"), red = true, busy = PickMaker.busy) { PickMaker.refresh(store) }
    }
}
/** Three posters fanned out like tickets, on a red glow. Without posters, a spark. */
@Composable
private fun Fan(pictures: List<String>) = CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
    BoxWithConstraints(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(Color(0xFF6B1A26), Theme.card))).clearAndSetSemantics {}, Alignment.Center) {
        val high = min(maxHeight * 0.72f, maxWidth * 0.95f)
        val wide = high * (2f / 3)
        if (pictures.isEmpty()) Glyph(R.drawable.ic_sparkles, size = 48.dp)
        for (place in pictures.indices.reversed()) {
            val side = if (place == 0) 0f else if (place == 1) -1f else 1f
            Box(Modifier.offset(wide * (side * 0.5f), if (place == 0) (-4).dp else 6.dp).size(wide, high)
                .graphicsLayer { rotationZ = side * 10; (if (place == 0) 1f else 0.88f).let { scaleX = it; scaleY = it }; shadowElevation = 10.dp.toPx(); shape = RoundedCornerShape(7.dp); clip = true }) {
                Artwork(pictures[place], "", Modifier.fillMaxSize())
            }
        }
    }
}

// Asking

/** The way in from Search. */
@Composable
fun AskCard(modifier: Modifier = Modifier, text: String = "") {
    val store = LocalStore.current
    Line(store.tr("Ask in Your Own Words", "با زبان خودتان بپرسید"), modifier.clip(RoundedCornerShape(12.dp)).background(Theme.card), icon = R.drawable.ic_sparkles,
        detail = if (text.isEmpty()) store.tr("“A short funny film for tonight”", "«یک فیلم کوتاه و خنده‌دار برای امشب»") else store.tr("Ask for “$text”", "بپرسید: «$text»"),
        onClick = { Nav.open(Screen.Ask(text)) }) { Glyph(R.drawable.ic_chevron_right, size = 20.dp, tint = Theme.quiet) }
}
@Composable
fun AskPage(initial: String) {
    val store = LocalStore.current
    val text = held("text") { mutableStateOf(initial) }
    val began = held("began") { mutableStateOf(false) }
    val typing = remember { FocusRequester() }
    LaunchedEffect(AskKey.saved) {
        AskModel.open(store)
        if (began.value || !AskKey.saved) return@LaunchedEffect
        began.value = true
        if (text.value.isNotEmpty()) { val question = text.value; text.value = ""; AskModel.restart(store); AskModel.ask(question, store) }
        else if (AskModel.asked.isEmpty()) try { typing.requestFocus() } catch (_: IllegalStateException) {}
    }
    Column(Modifier.fillMaxSize().verticalScroll(held("scroll") { androidx.compose.foundation.ScrollState(0) }).padding(16.dp)) { AskPanel(text.value, { text.value = it }, typing) }
}
/** The question and its answer: on the Ask page, and in the TV remote, where every title has a play button for the TV. */
@Composable
fun AskPanel(text: String, onText: (String) -> Unit, typing: FocusRequester = remember { FocusRequester() }, remote: Boolean = false) {
    val store = LocalStore.current
    val focus = LocalFocusManager.current
    LaunchedEffect(store.viewer, store.mine.chat?.date) { AskModel.open(store) }
    fun ask(question: String) { focus.clearFocus(); onText(""); AskModel.ask(question, store) }
    val asked = AskModel.asked
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        if (!AskKey.saved) Card { AskKeyForm() }
        else {
            OutlinedTextField(text, { new -> if ('\n' in new) ask(new.replace("\n", " ")) else onText(new) }, Modifier.fillMaxWidth().focusRequester(typing),
                placeholder = { Text(if (asked.isEmpty()) store.tr("What do you feel like watching?", "دوست دارید چه ببینید؟") else store.tr("Change it: shorter, older, no horror…", "تغییرش دهید: کوتاه‌تر، قدیمی‌تر…"), color = Theme.quiet) },
                trailingIcon = {
                    val ready = text.isNotBlank() && !AskModel.thinking
                    Box(Modifier.padding(end = 6.dp).size(38.dp).alpha(if (ready) 1f else 0.4f).clip(CircleShape).background(Theme.red).clickable(ready) { ask(text) }, Alignment.Center) { Glyph(R.drawable.ic_arrow_upward, store.tr("Ask", "بپرس"), 20.dp) }
                },
                maxLines = 5, shape = RoundedCornerShape(24.dp), colors = fieldColors(), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { ask(text) }))
            if (asked.isEmpty()) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Heading(store.tr("For example", "برای نمونه"))
                val examples = if (store.fa) listOf("یک فیلم کوتاه و خنده‌دار برای امشب", "شبیه Interstellar ولی آرام‌تر", "سریال جنایی که در اسکاندیناوی می‌گذرد", "همان فیلمی که مردی هر روز را دوباره زندگی می‌کند", "برای دیدن با بچه‌ها، بدون صحنهٔ ترسناک")
                    else listOf("A short funny film for tonight", "Like Interstellar, but calmer", "A crime series set in Scandinavia", "The one where a man lives the same day again", "For the whole family, nothing scary")
                for (example in examples) Text(example, Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.08f)).clickable { ask(example) }.padding(horizontal = 14.dp, vertical = 11.dp), fontSize = 14.sp)
                Small(store.tr("To speak, tap the microphone on the keyboard.", "برای گفتن، میکروفون صفحه‌کلید را بزنید."), Modifier.padding(top = 6.dp))
            }
            else Row(verticalAlignment = Alignment.CenterVertically) {
                Text(asked, Modifier.weight(1f), fontSize = 19.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold)
                TextButton({ AskModel.restart(store); onText(""); try { typing.requestFocus() } catch (_: IllegalStateException) {} }) { Text(store.tr("New", "تازه"), color = Theme.red) }
            }
        }
        if (AskModel.thinking) Waiting(store.tr("Thinking of titles…", "در حال فکر کردن…"))
        for (idea in AskModel.ideas) Idea(idea, remote)
        if (AskModel.looking) Waiting(store.tr("Checking what 30nama has…", "در حال بررسی 30nama…"))
        AskModel.error?.let { Note(it) }
    }
}
@Composable
private fun Idea(idea: PickList.Item, remote: Boolean) {
    val store = LocalStore.current
    val post = idea.post
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Row(Modifier.weight(1f).clickable { Nav.open(Screen.Title(post)) }, Arrangement.spacedBy(14.dp)) {
            Artwork(post.poster, "", Modifier.size(72.dp, 108.dp).clip(RoundedCornerShape(8.dp)))
            Column(Modifier.weight(1f), Arrangement.spacedBy(5.dp)) {
                Text(if (store.fa) post.title.value(true) else post.bareTitle, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Small(listOf(post.year.take(9), if (post.imdb.isEmpty()) "" else "IMDb " + post.imdb).filter { it.isNotEmpty() }.joinToString(" · "))
                Text(idea.reason, color = Theme.quiet, fontSize = 14.sp, lineHeight = 19.sp)
                if (store.isWatched(post.id)) Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) { Glyph(R.drawable.ic_visibility_fill, size = 14.dp, tint = Theme.quiet); Small(store.tr("Watched", "دیده شده")) }
            }
        }
        if (remote) PlayBadge(post, 44.dp) else PlayOnTVIcon(post)
    }
}

// The key

/** Adding the key, on the Ask screen and in Settings. */
@Composable
fun AskKeyForm() {
    val store = LocalStore.current
    val context = LocalContext.current
    var text by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    fun save(key: String, pasted: Boolean = false) {
        wrong = !AskKey.save(key)
        text = ""
        if (!pasted || wrong) return
        // The key does not stay on the clipboard.
        val board = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        if (Build.VERSION.SDK_INT >= 28) board.clearPrimaryClip() else board.setPrimaryClip(ClipData.newPlainText("", ""))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Glyph(R.drawable.ic_key, size = 22.dp)
        Text(store.tr("Add your OpenAI key", "کلید OpenAI خود را اضافه کنید"), fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    }
    Small(store.tr("With your own key, ChatGPT answers what you ask in Search, and fills a row on Home with picks for you. It also says whether you would like a title. A question costs one or two cents, a list of picks a few, and Will I Like It less than one. The key stays encrypted on this device. OpenAI gets your question and names of titles you loved, liked, disliked or watched. You can turn the titles off here later.",
        "با کلید خود شما، ChatGPT به پرسش‌هایتان در جستجو جواب می‌دهد و یک ردیف پیشنهاد در خانه می‌سازد. همچنین می‌گوید از یک عنوان خوشتان می‌آید یا نه. هر سؤال یک تا دو سنت، هر فهرست پیشنهاد چند سنت و این یکی کمتر از یک سنت هزینه دارد. کلید رمزگذاری شده و فقط در همین دستگاه می‌ماند. سؤال شما و نام عنوان‌هایی که دوست دارید، دوست ندارید یا دیده‌اید برای OpenAI فرستاده می‌شود. فرستادن عنوان‌ها را بعداً می‌توانید همین‌جا خاموش کنید."))
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(text, { text = it.take(400) }, Modifier.weight(1f), placeholder = { Text("sk-…", color = Theme.quiet) }, singleLine = true, shape = RoundedCornerShape(10.dp), colors = fieldColors(Color.Black.copy(alpha = 0.35f)),
                visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { save(text) }))
            if (text.isEmpty()) Pill(store.tr("Paste", "چسباندن"), red = true) {
                val board = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                save(board.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty(), pasted = true)
            } else Pill(store.tr("Save", "ذخیره"), red = true) { save(text) }
        }
    }
    if (wrong) Text(store.tr("That is not an OpenAI key. It starts with sk-", "این کلید OpenAI نیست. با sk- شروع می‌شود."), color = Theme.red, fontSize = 13.sp)
    Small(store.tr("Create one at platform.openai.com, best with its own small monthly limit.", "در platform.openai.com بسازید، بهتر است با یک سقف ماهانهٔ کوچک."))
}
/** The key in Settings: saved, replaced or removed. Never shown. */
@Composable
fun AskKeyPage() {
    val store = LocalStore.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        if (AskKey.saved) Section(footer = store.tr("It is encrypted on this device and is used only to ask OpenAI. The TV and 30nama never get it; the TV can have its own.", "رمزگذاری شده در همین دستگاه است و فقط برای پرسیدن از OpenAI به کار می‌رود. تلویزیون و 30nama هرگز آن را نمی‌گیرند؛ تلویزیون می‌تواند کلید خودش را داشته باشد.")) {
            Line(store.tr("A key is saved on this device", "کلید در این دستگاه ذخیره شده است"), icon = R.drawable.ic_check_circle_fill, color = Theme.green)
            Line(store.tr("Remove Key", "حذف کلید"), color = Theme.red, onClick = { AskKey.remove() })
        } else Card(Modifier.padding(16.dp)) { AskKeyForm() }
        Section(footer = store.tr("Answers and the picks on Home then follow what this profile loved, liked, disliked and watched, on the TV too after a sync. Only names of titles are sent to OpenAI, never your account or profile name. Without it there are no new picks.",
            "پاسخ‌ها و پیشنهادهای خانه بر پایهٔ عنوان‌هایی است که این پروفایل دوست دارد، دوست ندارد یا دیده است، و بعد از همگام‌سازی، تلویزیون هم حساب می‌شود. فقط نام عنوان‌ها برای OpenAI فرستاده می‌شود، نه حساب یا نام پروفایل شما. بدون آن پیشنهاد تازه‌ای در خانه نیست.")) {
            Toggle(store.tr("Use My Taste", "استفاده از سلیقهٔ من"), AskOpenAI.usesTaste) { on -> store.change { it.copy(taste = AIMine.Choice(on, System.currentTimeMillis())) } }
        }
    }
}

// Will I like it?

/** Under the description on a title's page. */
@Composable
fun TitleVerdict(post: Post) {
    val store = LocalStore.current
    val busy = AIReader.thinking(post.id, store)
    val verdict = store.mine.verdicts[post.id]
    if (!AskKey.saved && verdict == null) return
    DisposableEffect(post.id) { onDispose { AIReader.forget(post.id, store) } }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (verdict != null) Verdict(post, verdict, busy)
        else Pill(if (busy) store.tr("Thinking…", "در حال فکر کردن…") else store.tr("Will I Like It?", "خوشم می‌آید؟"), R.drawable.ic_sparkles, busy = busy, tint = Theme.red) { AIReader.judge(post, store) }
        AIReader.problem(post.id, store)?.let { Note(it) }
    }
}
@Composable
private fun Verdict(post: Post, verdict: AIMine.Verdict, busy: Boolean) = Card {
    val store = LocalStore.current
    val context = LocalContext.current
    var open by remember { mutableStateOf(true) }
    @Composable
    fun part(title: String, text: String) { if (text.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { Heading(title); Body(text) } }
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        if (verdict.score > 0) ScoreRing(verdict.score) else Glyph(R.drawable.ic_sparkles, size = 28.dp, tint = Theme.red)
        Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
            Heading(store.tr("For you", "برای شما"))
            Body(if (verdict.score > 0) verdict.why else if (AskOpenAI.usesTaste) store.tr("Rate or watch a few titles first, then ask again for a score.", "اول چند عنوان را ببینید یا نظر بدهید، بعد برای گرفتن نمره دوباره بپرسید.")
                else store.tr("No score, because Use My Taste is off.", "نمره ندارد، چون «استفاده از سلیقهٔ من» خاموش است."))
        }
    }
    if (open) {
        part(store.tr("How it feels", "حس و حال"), verdict.feel)
        part(store.tr("What it is really about", "در اصل دربارهٔ چیست"), verdict.story)
        part(store.tr("Time and place", "زمان و مکان"), verdict.world)
        part(store.tr("Who and when", "برای چه کسی و چه وقتی"), verdict.suits)
        if (!verdict.sure) Small(store.tr("AI does not know this title well yet, so take this with care.", "هوش مصنوعی هنوز این عنوان را خوب نمی‌شناسد؛ با احتیاط بخوانید."))
        if (verdict.sources.isNotEmpty()) Column {
            Heading(store.tr("Looked up online", "جستجو شده در"))
            for (link in verdict.sources) (try { URI(link).host } catch (_: Exception) { null })?.let { host ->
                Text(host.removePrefix("www."), Modifier.clickable { browse(context, link) }.padding(vertical = 6.dp), Theme.red, fontSize = 13.sp)
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(if (open) store.tr("Show Less", "کمتر") else store.tr("Show More", "بیشتر"), Modifier.clickable { open = !open }.padding(vertical = 8.dp), Theme.quiet, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Box(Modifier.weight(1f))
        if (busy) Busy(Modifier.padding(end = 8.dp), 16.dp)
        if (AskKey.saved) Text(store.tr("Ask Again", "دوباره بپرس"), Modifier.clickable(!busy) { AIReader.judge(post, store) }.padding(vertical = 8.dp), Theme.quiet, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}
@Composable
private fun ScoreRing(score: Int) = Box(Modifier.size(58.dp).clearAndSetSemantics { contentDescription = "$score / 10" }, Alignment.Center) {
    val color = if (score >= 7) Theme.green else if (score >= 4) Color(0xFFFFD60A) else Theme.quiet
    Canvas(Modifier.fillMaxSize().padding(3.dp)) {
        drawCircle(Color.White.copy(alpha = 0.12f), style = Stroke(5.dp.toPx()))
        drawArc(color, -90f, 36f * score, false, style = Stroke(5.dp.toPx(), cap = StrokeCap.Round))
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text("$score", fontSize = 19.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold)
        Text("/10", color = Theme.quiet, fontSize = 10.sp, lineHeight = 11.sp)
    }
}

// Everything AI does for the profile in use, in one place

@Composable
fun AIPage() {
    val store = LocalStore.current
    Column(Modifier.fillMaxSize().verticalScroll(held("scroll") { androidx.compose.foundation.ScrollState(0) }).padding(vertical = 16.dp), Arrangement.spacedBy(28.dp)) {
        val side = Modifier.padding(horizontal = 16.dp)
        if (AskKey.saved) AskCard(side) else Card(side) { AskKeyForm() }
        if (AskKey.saved || store.mine.portrait != null) Knows(side)
        Words(side)
        PickRail()
        Column(side.clip(RoundedCornerShape(14.dp)).background(Theme.card)) {
            Opens(store.tr("Your Taste", "سلیقه شما"), R.drawable.ic_thumb_up, Screen.Taste)
            if (AskKey.saved) Opens(store.tr("OpenAI Key and Use My Taste", "کلید OpenAI و استفاده از سلیقهٔ من"), R.drawable.ic_key, Screen.AskKey)
        }
    }
    DisposableEffect(Unit) { onDispose { AIReader.forget("know", store) } }
}
@Composable
private fun Knows(modifier: Modifier) = Card(modifier) {
    val store = LocalStore.current
    val busy = AIReader.thinking("know", store)
    val portrait = store.mine.portrait
    @Composable
    fun points(title: String, list: List<String>, icon: Int) {
        if (list.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Heading(title)
            for (text in list) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Glyph(icon, size = 14.dp, tint = Theme.red, modifier = Modifier.padding(top = 4.dp)); Body(text) }
        }
    }
    Text(store.tr("What AI Knows About You", "هوش مصنوعی از شما چه می‌داند"), fontSize = 19.sp, fontWeight = FontWeight.Bold)
    if (portrait != null) {
        if (portrait.headline.isNotEmpty()) Text(portrait.headline, color = Theme.red, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Body(portrait.summary)
        points(store.tr("You are drawn to", "به این‌ها کشش دارید"), portrait.likes, R.drawable.ic_favorite_fill)
        points(store.tr("You tend to avoid", "از این‌ها دوری می‌کنید"), portrait.avoids, R.drawable.ic_thumb_down_fill)
        if (portrait.surprise.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { Heading(store.tr("You may not have noticed", "شاید متوجه نشده باشید")); Body(portrait.surprise) }
    }
    Small(store.tr("Read only from what this profile loved, liked, disliked and watched. What you write below has no part in it.", "فقط از روی آنچه این پروفایل دوست دارد، دوست ندارد یا دیده است. نوشتهٔ پایین در آن نقشی ندارد."))
    if (AskKey.saved) Pill(if (busy) store.tr("Thinking…", "در حال فکر کردن…") else if (portrait == null) store.tr("Find Out", "ببینید") else store.tr("Look Again", "دوباره نگاه کن"), red = portrait == null, busy = busy) { AIReader.learn(store) }
    AIReader.problem("know", store)?.let { Note(it) }
}
@Composable
private fun Words(modifier: Modifier) = Card(modifier, 12.dp) {
    val store = LocalStore.current
    val focus = LocalFocusManager.current
    val kept = store.mine.words?.text.orEmpty()
    val state = held("words") { mutableStateOf(kept) }
    val before = held("words before") { mutableStateOf(kept) }
    var writing by remember { mutableStateOf(false) }
    // What is being written stays when the TV sends other words meanwhile.
    LaunchedEffect(kept) { if (!writing && state.value == before.value) state.value = kept; before.value = kept }
    Text(store.tr("What You Tell AI", "آنچه شما می‌گویید"), fontSize = 19.sp, fontWeight = FontWeight.Bold)
    OutlinedTextField(state.value, { state.value = it.take(600) }, Modifier.fillMaxWidth().onFocusChanged { writing = it.isFocused }, minLines = 3, maxLines = 10, shape = RoundedCornerShape(10.dp), colors = fieldColors(Color.Black.copy(alpha = 0.35f)),
        placeholder = { Text(store.tr("I like slow films with a clever ending. No horror. With the kids on weekends, something light.", "فیلم‌های آرام با پایان هوشمندانه دوست دارم. ترسناک نه. آخر هفته با بچه‌ها، چیزی سبک."), color = Theme.quiet) })
    if (state.value.trim() != kept) Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Pill(store.tr("Save", "ذخیره"), red = true) {
            focus.clearFocus()
            val words = state.value.trim()
            state.value = words
            store.change { it.copy(words = AIMine.Words(words, System.currentTimeMillis())) }
        }
        TextButton({ focus.clearFocus(); state.value = kept }) { Text(store.tr("Cancel", "لغو"), color = Theme.quiet) }
    }
    Small(store.tr("A hint for picks, questions and Will I Like It. What you rate and watch counts more. It is sent to OpenAI with your titles, and is kept for this profile only.",
        "راهنمایی برای پیشنهادها، پرسش‌ها و «خوشم می‌آید؟». نظرها و دیده‌های شما مهم‌ترند. همراه عنوان‌هایتان برای OpenAI فرستاده می‌شود و فقط برای همین پروفایل است."))
}
