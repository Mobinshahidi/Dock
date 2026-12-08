package com.nousresearch.dock.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.nousresearch.dock.ui.theme.Dock
import com.nousresearch.dock.ui.theme.DockType
import java.util.Locale

/**
 * Full color picker: saturation/value square, hue bar, live hex, Cancel/OK.
 * Opens from every color-editing surface (design asked for hex input only —
 * Mobin wanted a real picker on top of it).
 */
@Composable
internal fun ColorPickerDialog(
    initial: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var hsv by remember(initial) {
        val rgb = parseHex(initial) ?: Dock.Accent
        val out = FloatArray(3)
        android.graphics.Color.colorToHSV(toArgbInt(rgb), out)
        mutableStateOf(out)
    }
    val current = remember(hsv) { Color(android.graphics.Color.HSVToColor(hsv)) }
    val currentHex = remember(hsv) {
        String.format(Locale.US, "#%06x", android.graphics.Color.HSVToColor(hsv))
    }

    // Reassign (never mutate in place) so Compose sees the change.
    fun applySquare(pos: Offset, width: Float, height: Float) {
        if (width <= 0f || height <= 0f) return
        val next = hsv.copyOf()
        next[1] = (pos.x / width).coerceIn(0f, 1f)
        next[2] = (1f - pos.y / height).coerceIn(0f, 1f)
        hsv = next
    }

    fun applyHue(pos: Offset, width: Float) {
        if (width <= 0f) return
        val next = hsv.copyOf()
        next[0] = (pos.x / width).coerceIn(0f, 1f) * 360f
        hsv = next
    }

    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Dock.Panel,
        shape = RoundedCornerShape(12.dp),
        title = {
            Text("Pick a color", style = DockType.titleLg, color = Dock.Ink)
        },
        confirmButton = {},
        dismissButton = {},
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // Saturation × value square
                val hueColor = Color(android.graphics.Color.HSVToColor(floatArrayOf(hsv[0], 1f, 1f)))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .border(1.dp, Dock.Rule2, RoundedCornerShape(4.dp))
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                applySquare(down.position, size.width.toFloat(), size.height.toFloat())
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull() ?: break
                                    if (!change.pressed) break
                                    applySquare(change.position, size.width.toFloat(), size.height.toFloat())
                                }
                            }
                        },
                ) {
                    Canvas(Modifier.matchParentSize()) {
                        drawRect(Brush.horizontalGradient(listOf(Color.White, hueColor)))
                        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
                        val cx = hsv[1] * size.width
                        val cy = (1f - hsv[2]) * size.height
                        drawCircle(Color.White, radius = 10.dp.toPx(), center = Offset(cx, cy))
                        drawCircle(Color.Black, radius = 13.dp.toPx(), center = Offset(cx, cy))
                        drawCircle(Color.White, radius = 7.dp.toPx(), center = Offset(cx, cy))
                    }
                }

                // Hue bar
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(28.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .border(1.dp, Dock.Rule2, RoundedCornerShape(4.dp))
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                applyHue(down.position, size.width.toFloat())
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull() ?: break
                                    if (!change.pressed) break
                                    applyHue(change.position, size.width.toFloat())
                                }
                            }
                        },
                ) {
                    Canvas(Modifier.matchParentSize()) {
                        val hues = listOf(
                            Color.Red, Color.Yellow, Color.Green,
                            Color.Cyan, Color.Blue, Color.Magenta, Color.Red,
                        )
                        drawRect(Brush.horizontalGradient(hues))
                        val x = (hsv[0] / 360f) * size.width
                        drawCircle(Color.White, radius = 10.dp.toPx(), center = Offset(x, size.height / 2))
                        drawCircle(Color.Black, radius = 13.dp.toPx(), center = Offset(x, size.height / 2))
                        drawCircle(Color.White, radius = 7.dp.toPx(), center = Offset(x, size.height / 2))
                    }
                }

                // Current hex + actions
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(28.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(current)
                                .border(1.dp, Dock.Rule2, RoundedCornerShape(4.dp)),
                        )
                        Text(currentHex.uppercase(Locale.getDefault()), style = DockType.monoSm, color = Dock.Mid)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DialogAction(label = "Cancel", filled = false, onClick = onDismiss)
                        Box(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(Dock.Accent)
                                .clickable { onConfirm(currentHex) }
                                .padding(horizontal = 16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("OK", style = DockType.labelMd, color = Dock.OnAccent)
                        }
                    }
                }
            }
        },
    )
}

private fun toArgbInt(color: Color): Int =
    android.graphics.Color.argb(
        (color.alpha * 255).toInt(),
        (color.red * 255).toInt(),
        (color.green * 255).toInt(),
        (color.blue * 255).toInt(),
    )
