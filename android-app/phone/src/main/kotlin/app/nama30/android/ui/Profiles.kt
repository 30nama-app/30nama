package app.nama30.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nama30.android.R
import app.nama30.android.core.Profile
import java.util.UUID

/** The first characters. An emoji is never cut in half. */
private fun String.start(count: Int) = if (codePointCount(0, length) <= count) this else substring(0, offsetByCodePoints(0, count))

fun tint(hex: String) = Color(android.graphics.Color.parseColor(hex))

@Composable
fun ProfileFace(profile: Profile, size: Dp = 100.dp, modifier: Modifier = Modifier) =
    Box(modifier.size(size).clip(RoundedCornerShape(size * 0.18f)).background(tint(profile.color)).clearAndSetSemantics {}, Alignment.Center) {
        Text(profile.name.trim().start(1).uppercase(), color = Color.White, fontSize = (size.value * 0.46f).sp, fontWeight = FontWeight.Bold)
    }

/** Asked after signing in, when the app starts with more than one profile, and from Home or Settings. */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun ProfilesPage() {
    val store = LocalStore.current
    var managing by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Profile?>(null) }
    BackHandler(managing || store.profileChosen) { if (managing) managing = false else store.choosingProfile = false }
    @Composable
    fun tile(name: String, onLong: (() -> Unit)? = null, onClick: () -> Unit, face: @Composable () -> Unit) =
        Column(Modifier.width(120.dp).clip(RoundedCornerShape(18.dp)).combinedClickable(onLongClick = onLong, onClick = onClick).padding(vertical = 10.dp),
            Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
            face()
            Text(name, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    val open = editing
    if (open != null) ProfileEditor(open) { editing = null }
    else Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 48.dp),
        Arrangement.spacedBy(32.dp), Alignment.CenterHorizontally) {
        Text(if (managing) store.tr("Edit Profiles", "ویرایش پروفایل‌ها") else store.tr("Who Is Watching?", "چه کسی تماشا می‌کند؟"), fontSize = 28.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        FlowRow(Modifier.widthIn(max = 520.dp), Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally), Arrangement.spacedBy(16.dp)) {
            for (profile in store.profiles) tile(profile.name, { editing = profile }, { if (managing) editing = profile else store.use(profile.id) }) {
                Box(contentAlignment = Alignment.Center) {
                    ProfileFace(profile)
                    if (managing) {
                        Box(Modifier.size(100.dp).clip(RoundedCornerShape(18.dp)).background(Color.Black.copy(alpha = 0.5f)))
                        Glyph(R.drawable.ic_edit, size = 32.dp)
                    }
                }
            }
            if (store.profiles.size < Profile.LIMIT) tile(store.tr("Add Profile", "پروفایل جدید"), null, { editing = Profile(UUID.randomUUID().toString(), "", store.freeProfileColor) }) {
                Box(Modifier.size(100.dp).clip(RoundedCornerShape(18.dp)).background(Color.White.copy(alpha = 0.1f)), Alignment.Center) { Glyph(R.drawable.ic_add, size = 40.dp, tint = Theme.quiet) }
            }
        }
        QuietButton(if (managing) store.tr("Done", "انجام شد") else store.tr("Edit Profiles", "ویرایش پروفایل‌ها")) { managing = !managing }
        Text(store.tr("Everyone gets their own suggestions, lists and Continue Watching.", "هر نفر پیشنهادها، فهرست‌ها و ادامه تماشای خودش را دارد."), color = Theme.quiet, fontSize = 13.sp, textAlign = TextAlign.Center)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProfileEditor(initial: Profile, close: () -> Unit) {
    val store = LocalStore.current
    var profile by remember { mutableStateOf(initial) }
    var confirming by remember { mutableStateOf(false) }
    val isNew = store.profiles.none { it.id == initial.id }
    val name = profile.name.trim()
    BackHandler { close() }
    if (confirming) Confirm(store.tr("Delete this profile? Its likes, lists and history are deleted from this device, and from your TV the next time they sync.", "این پروفایل حذف شود؟ پسندها، فهرست‌ها و سابقهٔ آن از این دستگاه و در همگام‌سازی بعدی از تلویزیون شما پاک می‌شود."),
        store.tr("Delete Profile", "حذف پروفایل"), { confirming = false }) { store.removeProfile(initial.id); close() }
    Page(if (isNew) store.tr("New Profile", "پروفایل جدید") else store.tr("Edit Profile", "ویرایش پروفایل"), onClose = close) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), Arrangement.spacedBy(24.dp), Alignment.CenterHorizontally) {
            ProfileFace(profile)
            OutlinedTextField(profile.name, { profile = profile.copy(name = it.start(20)) }, Modifier.widthIn(max = 440.dp).fillMaxWidth(), label = { Text(store.tr("Name", "نام")) }, singleLine = true, shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Theme.card, unfocusedContainerColor = Theme.card, focusedBorderColor = Theme.red, unfocusedBorderColor = Color.Transparent))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Profile.COLORS.forEachIndexed { index, color ->
                    val on = color == profile.color
                    Box(Modifier.size(48.dp).padding(4.dp).clip(CircleShape).background(tint(color)).clickable { profile = profile.copy(color = color) }
                        .semantics { contentDescription = store.tr("Color", "رنگ") + " ${index + 1}"; selected = on }, Alignment.Center) { if (on) Glyph(R.drawable.ic_check, size = 22.dp) }
                }
            }
            Text(if (initial.id.isEmpty()) store.tr("This profile uses the lists of your 30nama account, so they are the same on your other devices.", "این پروفایل از فهرست‌های حساب ۳۰نمای شما استفاده می‌کند و در دستگاه‌های دیگرتان هم همان است.")
                else store.tr("The lists, likes and history of this profile are kept on this device and, after a sync, on your TV. They never go to 30nama.", "فهرست‌ها، پسندها و سابقهٔ این پروفایل در این دستگاه و بعد از همگام‌سازی در تلویزیون شما می‌ماند و به ۳۰نما فرستاده نمی‌شود."),
                Modifier.widthIn(max = 440.dp), Theme.quiet, fontSize = 13.sp, textAlign = TextAlign.Center)
            Button({ store.saveProfile(profile.copy(name = name)); close() }, Modifier.widthIn(max = 440.dp).fillMaxWidth(), enabled = name.isNotEmpty()) { Text(store.tr("Save", "ذخیره")) }
            if (initial.id.isNotEmpty() && !isNew) TextButton({ confirming = true }) { Text(store.tr("Delete Profile", "حذف پروفایل"), color = Theme.red) }
        }
    }
}
