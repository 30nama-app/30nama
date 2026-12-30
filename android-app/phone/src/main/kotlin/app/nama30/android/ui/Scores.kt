package app.nama30.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nama30.android.core.Post

private fun percent(text: String) = text.toDoubleOrNull()?.toInt()?.takeIf { it > 0 }

/** IMDb, Rotten Tomatoes and Metacritic, with the same drawings as on the TV. */
@Composable
fun ScoreBadges(post: Post) {
    val tomatoes = percent(post.rottenTomatoes)
    val critics = percent(post.metacritic)
    if (post.imdb.isEmpty() && tomatoes == null && critics == null) return
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (post.imdb.isNotEmpty()) Badge("IMDb ${post.imdb}", post.imdb) { ScoreIcon(Drawing.IMDB) }
            // Rotten below 60%.
            if (tomatoes != null) Badge("Rotten Tomatoes $tomatoes%", "$tomatoes%") { ScoreIcon(if (tomatoes >= 60) Drawing.TOMATO else Drawing.SPLAT) }
            if (critics != null) Badge("Metacritic $critics", "$critics") { Text("Metacritic", fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.ExtraBold) }
        }
    }
}
@Composable
private fun Badge(label: String, value: String, icon: @Composable () -> Unit) =
    Row(Modifier.border(1.dp, Color.White.copy(alpha = 0.4f), RoundedCornerShape(5.dp)).padding(horizontal = 7.dp, vertical = 3.dp).clearAndSetSemantics { contentDescription = label },
        Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        icon()
        Text(value, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }

private enum class Drawing { IMDB, TOMATO, SPLAT }
@Composable
private fun ScoreIcon(kind: Drawing) {
    val box = if (kind == Drawing.IMDB) Size(44f, 20f) else Size(24f, 24f)
    val height = with(LocalDensity.current) { 13.sp.toDp() }
    // A layer of its own, so that the letters and the leaf can be cut out.
    Canvas(Modifier.size(height * (box.width / box.height), height).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
        scale(size.width / box.width, size.height / box.height, Offset.Zero) {
            val line = Stroke(2.4f, join = StrokeJoin.Round)
            when (kind) {
                Drawing.SPLAT -> drawPath(splat, Color.White)
                Drawing.IMDB -> {
                    drawRoundRect(Color.White, size = box, cornerRadius = CornerRadius(3.5f))
                    drawPath(letters, Color.Black, style = line, blendMode = BlendMode.DstOut)
                }
                Drawing.TOMATO -> {
                    drawOval(Color.White, Offset(2.5f, 5.9f), Size(19f, 16.6f))
                    drawPath(leaf, Color.Black, blendMode = BlendMode.DstOut)
                    drawPath(leaf, Color.Black, style = line, blendMode = BlendMode.DstOut)
                    drawPath(leaf, Color.White)
                    drawLine(Color.White, Offset(12f, 7.6f), Offset(12f, 3.2f), 1.8f)
                }
            }
        }
    }
}
private val letters = Path().apply {
    moveTo(6.5f, 5f); lineTo(6.5f, 15f)
    moveTo(11f, 15f); lineTo(11f, 5f); lineTo(14.5f, 12f); lineTo(18f, 5f); lineTo(18f, 15f)
    moveTo(22f, 5f); lineTo(22f, 15f); lineTo(24f, 15f)
    arcTo(Rect(19f, 5f, 29f, 15f), 90f, -180f, false)
    close()
    moveTo(32.5f, 4.5f); lineTo(32.5f, 15f)
    addOval(Rect(32.5f, 9f, 38.5f, 15f))
}
private val splat = Path().apply {
    moveTo(12f, 2.8f)
    for ((x, y) in listOf(1.7f to 4.1f, 3.6f to -2.4f, -0.7f to 4.3f, 4.4f to 0.2f, -3.2f to 3f, 3.4f to 2.7f, -4.3f to 0.8f, 1.2f to 4.2f, -3.9f to -2.1f, -2.2f to 3.8f,
        -2.2f to -3.8f, -3.9f to 2.1f, 1.2f to -4.2f, -4.3f to -0.8f, 3.4f to -2.7f, -3.2f to -3f, 4.4f to -0.2f, -0.7f to -4.3f, 3.6f to 2.4f)) relativeLineTo(x, y)
    close()
}
private val leaf = Path().apply {
    fun curve(a: Float, b: Float, c: Float, d: Float, e: Float, f: Float) = relativeCubicTo(a, b, c, d, e, f)
    moveTo(12f, 7.4f)
    curve(-1.3f, -1.7f, -3.5f, -2.3f, -5.4f, -1.6f); curve(1.3f, 0.4f, 2.3f, 1.2f, 2.8f, 2.2f); curve(-1.7f, -0.3f, -3.4f, 0.3f, -4.4f, 1.5f); curve(1.9f, -0.3f, 3.8f, 0.2f, 5.2f, 1.2f)
    lineTo(12f, 9.3f); lineTo(13.8f, 10.7f)
    curve(1.4f, -1f, 3.3f, -1.5f, 5.2f, -1.2f); curve(-1f, -1.2f, -2.7f, -1.8f, -4.4f, -1.5f); curve(0.5f, -1f, 1.5f, -1.8f, 2.8f, -2.2f); curve(-1.9f, -0.7f, -4.1f, -0.1f, -5.4f, 1.6f)
    close()
}
