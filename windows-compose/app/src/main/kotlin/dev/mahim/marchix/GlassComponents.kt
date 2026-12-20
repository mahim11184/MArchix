package dev.mahim.marchix

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

val GlassBase = Color(0xD9141820)
val GlassBorder = Color(0x26FFFFFF)
val GlassText = Color(0xFFF2F5F8)
val GlassMuted = Color(0xFF9CA9B8)
val GlassAccent = Color(0xFF69B8FF)

@Composable
fun GlassSurface(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.background(
            Brush.linearGradient(listOf(Color(0xE8171D27), GlassBase, Color(0xE8171D27))),
            RoundedCornerShape(16.dp)
        ).border(BorderStroke(1.dp, GlassBorder), RoundedCornerShape(16.dp)).padding(12.dp),
        content = content
    )
}

@Composable
fun GlassFileRow(
    entry: FileEntry,
    selected: Boolean,
    onClick: () -> Unit,
    onDoubleClick: () -> Unit,
    onContext: (androidx.compose.ui.geometry.Offset) -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val elevation by animateDpAsState(
        if (hovered) 5.dp else 0.dp,
        spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "rowElevation"
    )
    val scale by animateFloatAsState(
        if (hovered) 1.006f else 1f,
        spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "rowScale"
    )
    var lastTap by remember { mutableLongStateOf(0L) }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp).shadow(elevation, RoundedCornerShape(9.dp)).scale(scale)
            .background(
                if (selected) Color(0x443B8BD8) else if (hovered) Color(0x223F9DE8) else Color.Transparent,
                RoundedCornerShape(9.dp)
            )
            .border(
                if (hovered || selected) 1.dp else 0.dp,
                if (selected) GlassAccent.copy(alpha = .6f) else GlassBorder,
                RoundedCornerShape(9.dp)
            )
            .hoverable(interaction)
            .pointerInput(entry.path) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val press = currentEvent
                    if (press.buttons.isSecondaryPressed) {
                        onContext(down.position)
                        waitForUpOrCancellation()
                    } else {
                        val up = waitForUpOrCancellation()
                        if (up != null) {
                            val now = System.currentTimeMillis()
                            onClick()
                            if (now - lastTap < 330) onDoubleClick()
                            lastTap = now
                        }
                    }
                }
            }
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        androidx.compose.material.Text(
            if (entry.isDirectory) "▰" else "▤",
            color = if (entry.isDirectory) GlassAccent else GlassMuted,
            modifier = Modifier.width(28.dp)
        )
        androidx.compose.material.Text(entry.name, color = GlassText, modifier = Modifier.weight(1f), maxLines = 1)
        androidx.compose.material.Text(
            if (entry.isDirectory) "Folder" else entry.extension.uppercase().ifBlank { "File" },
            color = GlassMuted, modifier = Modifier.width(90.dp)
        )
        androidx.compose.material.Text(
            if (entry.modifiedMillis > 0) java.text.SimpleDateFormat("yyyy-MM-dd HH:mm").format(java.util.Date(entry.modifiedMillis)) else "—",
            color = GlassMuted, modifier = Modifier.width(135.dp)
        )
        androidx.compose.material.Text(
            if (entry.isDirectory) "—" else formatBytes(entry.size),
            color = GlassMuted, modifier = Modifier.width(90.dp)
        )
    }
}

fun formatBytes(bytes: Long): String {
    if (bytes < 0) return "—"
    val units = listOf("B", "KB", "MB", "GB", "TB")
    var size = bytes.toDouble()
    var index = 0
    while (size >= 1024 && index < units.lastIndex) { size /= 1024; index++ }
    return "%.1f %s".format(size, units[index])
}
