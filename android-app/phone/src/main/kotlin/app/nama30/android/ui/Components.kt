package app.nama30.android.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Button
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nama30.android.R
import app.nama30.android.core.AppStore
import app.nama30.android.core.Post
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import kotlinx.coroutines.delay

val LocalStore = staticCompositionLocalOf<AppStore> { error("No account store") }

object Theme {
    val background = Color(0xFF0B0B0E)
    val card = Color(0xFF1C1C21)
    val red = Color(0xFFED1729)
    val quiet = Color(0xFF9E9EA6)
    val green = Color(0xFF3FCB6B)
}

@Composable
fun Glyph(@DrawableRes icon: Int, description: String? = null, size: Dp = 24.dp, tint: Color = Color.White, modifier: Modifier = Modifier) =
    Icon(painterResource(icon), description, modifier.size(size), tint)

@Composable
fun IconButton(@DrawableRes icon: Int, description: String, size: Dp = 24.dp, tint: Color = Color.White, enabled: Boolean = true, onClick: () -> Unit) =
    androidx.compose.material3.IconButton(onClick, enabled = enabled) { Glyph(icon, description, size, if (enabled) tint else tint.copy(alpha = 0.4f)) }

@Composable
fun Busy(modifier: Modifier = Modifier, size: Dp = 32.dp) = CircularProgressIndicator(modifier.size(size), color = Color.White, strokeWidth = 3.dp)

@Composable
fun Loading(padding: Dp = 32.dp) = Box(Modifier.fillMaxWidth().padding(padding), Alignment.Center) { Busy() }

@Composable
fun Progress(value: Double, modifier: Modifier = Modifier) =
    LinearProgressIndicator({ value.toFloat() }, modifier.fillMaxWidth(), color = Theme.red, trackColor = Color.White.copy(alpha = 0.2f), drawStopIndicator = {})

@Composable
fun Retry(message: String, onRetry: () -> Unit) {
    val store = LocalStore.current
    Column(Modifier.fillMaxWidth().padding(30.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
        Glyph(R.drawable.ic_error, size = 40.dp, tint = Theme.quiet)
        Text(message, color = Theme.quiet, textAlign = TextAlign.Center)
        Button(onRetry) { Text(store.tr("Retry", "تلاش دوباره")) }
    }
}
@Composable
fun Empty(text: String, @DrawableRes icon: Int = R.drawable.ic_movie) {
    Column(Modifier.fillMaxWidth().padding(40.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
        Glyph(icon, size = 48.dp, tint = Theme.quiet)
        Text(text, fontSize = 18.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    }
}
@Composable
fun Confirm(title: String, action: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val store = LocalStore.current
    AlertDialog(onDismiss, containerColor = Theme.card, title = { Text(title, fontSize = 20.sp) },
        confirmButton = { TextButton({ onDismiss(); onConfirm() }) { Text(action, color = Theme.red) } },
        dismissButton = { TextButton(onDismiss) { Text(store.tr("Cancel", "انصراف"), color = Color.White) } })
}

@Composable
fun Artwork(url: String?, title: String, modifier: Modifier = Modifier, dim: Boolean = false) {
    var state by remember(url) { mutableStateOf<AsyncImagePainter.State?>(null) }
    Box(modifier.background(Theme.card), Alignment.Center) {
        if (state !is AsyncImagePainter.State.Success) Column(Modifier.padding(8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
            if (url != null && state !is AsyncImagePainter.State.Error) Busy(size = 22.dp) else Glyph(R.drawable.ic_movie, tint = Theme.quiet)
            if (title.isNotEmpty()) Text(title, fontSize = 12.sp, color = Theme.quiet, maxLines = 3, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis)
        }
        if (url != null) AsyncImage(url, null, Modifier.fillMaxSize().alpha(if (dim) 0.3f else 1f), onState = { state = it }, contentScale = ContentScale.Crop,
            colorFilter = if (dim) ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }) else null)
    }
}

/** Likes, "Don't Show" and "Watched": the long-press menu of a poster, and the menu on the title page. */
@Composable
fun MenuRow(text: String, @DrawableRes icon: Int, color: Color = Color.White, onClick: () -> Unit) =
    DropdownMenuItem({ Text(text, color = color) }, onClick, leadingIcon = { Glyph(icon, size = 20.dp, tint = color) })

@Composable
fun HideRows(post: Post, close: () -> Unit) {
    val store = LocalStore.current
    val hidden = (store.taste.marks[post.id]?.rating ?: 0) < 0
    MenuRow(if (hidden) store.tr("Show This Title Again", "این عنوان را دوباره نشان بده") else store.tr("Don't Show This Title", "این عنوان را نشان نده"),
        if (hidden) R.drawable.ic_undo else R.drawable.ic_block) { store.rate(post, if (hidden) 0 else -1); close() }
    if (post.genreSlugs.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    if (!open) MenuRow(store.tr("Don't Show a Genre", "یک ژانر را نشان نده"), R.drawable.ic_grid_view) { open = true }
    else post.genreSlugs.forEachIndexed { index, slug ->
        val name = if (post.genres.size == post.genreSlugs.size) post.genres[index] else slug
        val off = store.genreHidden(slug)
        MenuRow(if (off) store.tr("Show $name Again", "$name دوباره نشان داده شود") else store.tr("Hide All $name", "همهٔ $name را پنهان کن"),
            if (off) R.drawable.ic_undo else R.drawable.ic_block) { store.hideGenre(slug, name, !off); close() }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PosterCard(post: Post, modifier: Modifier = Modifier, progress: Double? = null, own: Boolean = false, note: String? = null, onRemove: ((Post) -> Unit)? = null) {
    val store = LocalStore.current
    // Your own lists (My List, Continue Watching) are never dimmed.
    val hidden = if (own) null else store.hidden(post)
    val watched = store.isWatched(post.id)
    var menu by remember { mutableStateOf(false) }
    // The word shows for a moment after marking; the eye stays.
    var wording by remember { mutableStateOf(false) }
    var before by remember { mutableStateOf(watched) }
    LaunchedEffect(watched) {
        if (watched && !before) { wording = true; delay(2000); wording = false }
        before = watched
    }
    val title = post.title.value(store.fa)
    Column(modifier.combinedClickable(role = Role.Button, onLongClick = { menu = true }) { Nav.open(Screen.Title(post)) }.semantics { contentDescription = title }, Arrangement.spacedBy(7.dp)) {
        Box(Modifier.aspectRatio(2f / 3).clip(RoundedCornerShape(10.dp))) {
            Artwork(post.poster, title, Modifier.fillMaxSize(), dim = hidden != null)
            if (hidden != null) Column(Modifier.align(Alignment.Center).padding(8.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
                Glyph(R.drawable.ic_block)
                Text(hidden.note(store), fontSize = 11.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 3)
            }
            if (post.comingSoon || post.freeStream) Badge(Modifier.align(Alignment.TopEnd)) {
                Text(if (post.comingSoon) store.tr("Soon", "به‌زودی") else store.tr("Free", "رایگان"), fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
            if (watched) Badge(Modifier.align(Alignment.BottomEnd).padding(bottom = if (progress != null) 10.dp else 0.dp)) {
                Glyph(R.drawable.ic_visibility_fill, store.tr("Watched", "دیده شده"), 14.dp)
                if (wording) Text(store.tr("Watched", "دیده شده"), fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
            if (progress != null) Box(Modifier.align(Alignment.BottomCenter).background(Color.Black.copy(alpha = 0.55f)).padding(5.dp)) { Progress(progress) }
            if (onRemove != null) Box(Modifier.align(Alignment.TopStart).clickable { onRemove(post) }.padding(6.dp)) {
                Box(Modifier.size(28.dp).background(Color.Black.copy(alpha = 0.7f), CircleShape), Alignment.Center) {
                    Glyph(R.drawable.ic_close, store.tr("Remove from Continue Watching", "حذف از ادامه تماشا"), 16.dp)
                }
            }
            DropdownMenu(menu, { menu = false }, containerColor = Theme.card) {
                val liked = (store.taste.marks[post.id]?.rating ?: 0) > 0
                MenuRow(if (liked) store.tr("Remove Like", "حذف پسند") else store.tr("I Like This", "دوستش دارم"), if (liked) R.drawable.ic_undo else R.drawable.ic_thumb_up) {
                    menu = false; store.rate(post, if (liked) 0 else 1)
                }
                HideRows(post) { menu = false }
                MenuRow(if (watched) store.tr("Mark as Not Watched", "دیده نشده") else store.tr("Mark as Watched", "دیده شده"),
                    if (watched) R.drawable.ic_visibility_off else R.drawable.ic_visibility) {
                    menu = false
                    store.setWatched(post, !watched)
                    if (!watched && progress != null) onRemove?.invoke(post)
                }
                if (onRemove != null) MenuRow(store.tr("Remove from Continue Watching", "حذف از ادامه تماشا"), R.drawable.ic_close, Theme.red) { menu = false; onRemove(post) }
            }
        }
        Text(title, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, maxLines = 2, minLines = 1, overflow = TextOverflow.Ellipsis, color = if (hidden == null) Color.White else Theme.quiet)
        if (note != null) Text(note, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 4, overflow = TextOverflow.Ellipsis, color = Theme.quiet)
    }
}
@Composable
private fun Badge(modifier: Modifier, content: @Composable RowScope.() -> Unit) = Row(
    modifier.padding(6.dp).background(Color.Black.copy(alpha = 0.8f), CircleShape).padding(horizontal = 7.dp, vertical = 4.dp),
    Arrangement.spacedBy(4.dp), Alignment.CenterVertically, content)

@Composable
fun PosterRail(title: String, posts: List<Post>, progress: Map<String, Double> = emptyMap(), own: Boolean = false, more: Screen? = null, onRemove: ((Post) -> Unit)? = null) {
    if (posts.isEmpty()) return
    val store = LocalStore.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), fontSize = 21.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold)
            if (more != null) Text(store.tr("See All", "همه"), Modifier.clickable { Nav.open(more) }.padding(start = 12.dp, top = 6.dp, bottom = 6.dp), Theme.red, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(posts.distinctBy { it.id }, { it.id }) { PosterCard(it, Modifier.width(126.dp), progress[it.id], own, onRemove = onRemove) }
        }
    }
}

/** Posters in columns, with whatever belongs above and below them. */
@Composable
fun PosterGrid(posts: List<Post>, state: LazyGridState, own: Boolean = false, notes: Map<String, List<String>> = emptyMap(), header: LazyGridScope.() -> Unit = {}, footer: @Composable ColumnScope.() -> Unit = {}) {
    LazyVerticalGrid(GridCells.Adaptive(112.dp), Modifier.fillMaxSize(), state, PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        header()
        items(posts.distinctBy { it.id }, { it.id }) { PosterCard(it, own = own, note = notes[it.id]?.joinToString("\n")) }
        wide { Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, content = footer) }
    }
}
fun LazyGridScope.wide(content: @Composable () -> Unit) = item(span = { GridItemSpan(maxLineSpan) }) { content() }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> Segments(choices: List<Pair<T, String>>, selected: T, modifier: Modifier = Modifier, onSelect: (T) -> Unit) {
    SingleChoiceSegmentedButtonRow(modifier.fillMaxWidth()) {
        choices.forEachIndexed { index, (value, label) ->
            SegmentedButton(value == selected, { onSelect(value) }, SegmentedButtonDefaults.itemShape(index, choices.size), icon = {},
                colors = SegmentedButtonDefaults.colors(activeContainerColor = Color.White.copy(alpha = 0.18f), activeContentColor = Color.White,
                    inactiveContainerColor = Theme.card, inactiveContentColor = Theme.quiet, activeBorderColor = Color.Transparent, inactiveBorderColor = Color.Transparent)) {
                Text(label, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

// Rows of a settings-like page

@Composable
fun Section(title: String? = null, footer: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        if (title != null) Text(title, Modifier.padding(start = 4.dp, bottom = 8.dp), Theme.quiet, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Theme.card), content = content)
        if (footer != null) Text(footer, Modifier.padding(start = 4.dp, top = 8.dp), Theme.quiet, fontSize = 13.sp, lineHeight = 18.sp)
    }
}
@Composable
fun Line(text: String, modifier: Modifier = Modifier, value: String? = null, @DrawableRes icon: Int? = null, color: Color = Color.White, detail: String? = null,
         onClick: (() -> Unit)? = null, trailing: @Composable (() -> Unit)? = null) {
    Row(modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).heightIn(min = 50.dp).padding(horizontal = 14.dp, vertical = 8.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        if (icon != null) Glyph(icon, size = 22.dp, tint = color)
        Column(Modifier.weight(1f)) {
            Text(text, color = color, fontSize = 16.sp)
            if (detail != null) Text(detail, color = Theme.quiet, fontSize = 13.sp)
        }
        if (value != null) Text(value, Modifier.weight(1f, fill = false), Theme.quiet, fontSize = 15.sp, textAlign = TextAlign.End)
        trailing?.invoke()
    }
}
@Composable
fun Opens(text: String, @DrawableRes icon: Int? = null, screen: Screen) =
    Line(text, icon = icon, onClick = { Nav.open(screen) }) { Glyph(R.drawable.ic_chevron_right, size = 20.dp, tint = Theme.quiet) }
@Composable
fun Toggle(text: String, on: Boolean, onChange: (Boolean) -> Unit) = Line(text, onClick = { onChange(!on) }) { Switch(on, onChange) }
@Composable
fun Stepper(text: String, onLess: () -> Unit, onMore: () -> Unit) = Line(text) {
    IconButton(R.drawable.ic_remove, "−", onClick = onLess)
    IconButton(R.drawable.ic_add, "+", onClick = onMore)
}
@Composable
fun <T> Picker(text: String, choices: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Line(text, value = choices.firstOrNull { it.first == selected }?.second.orEmpty(), onClick = { open = true })
        Box(Modifier.align(Alignment.BottomEnd)) { Choices(open, choices, selected, { open = false }, onSelect) }
    }
}
@Composable
fun <T> Choices(open: Boolean, choices: List<Pair<T, String>>, selected: T, close: () -> Unit, onSelect: (T) -> Unit) =
    DropdownMenu(open, close, Modifier.heightIn(max = 420.dp), containerColor = Theme.card) {
        for ((value, label) in choices) DropdownMenuItem({ Text(label, color = Color.White) }, { close(); onSelect(value) },
            trailingIcon = { if (value == selected) Glyph(R.drawable.ic_check, size = 20.dp, tint = Theme.red) })
    }
@Composable
fun Check(text: String, selected: Boolean, onClick: () -> Unit) = Line(text, onClick = onClick) { if (selected) Glyph(R.drawable.ic_check, tint = Theme.red) }

@Composable
fun QuietButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) = OutlinedButton(onClick, modifier) { Text(text, color = Color.White) }
