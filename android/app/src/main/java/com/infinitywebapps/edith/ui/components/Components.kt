package com.infinitywebapps.edith.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.infinitywebapps.edith.oled.Framebuffer
import com.infinitywebapps.edith.ui.theme.Edith
import com.infinitywebapps.edith.ui.theme.Type

/** Void background with the cyan/champagne aurora and fine diagonal texture from the design. */
@Composable
fun EdithBackground(content: @Composable BoxScope.() -> Unit) {
    Box(
        Modifier.fillMaxSize().background(Edith.Void).drawBehind {
            drawRect(Brush.radialGradient(listOf(Edith.Cyan.copy(alpha = 0.20f), Color.Transparent), center = Offset(size.width * 0.95f, -40f), radius = size.width * 1.1f))
            drawRect(Brush.radialGradient(listOf(Edith.Champagne.copy(alpha = 0.09f), Color.Transparent), center = Offset(-40f, size.height * 0.45f), radius = size.width))
            var x = -size.height
            while (x < size.width) {
                drawLine(Color.White.copy(alpha = 0.012f), Offset(x, 0f), Offset(x + size.height, size.height), 1f)
                x += 12f
            }
        },
        content = content,
    )
}

@Composable
fun GlassCard(modifier: Modifier = Modifier, radius: Dp = 22.dp, padding: Dp = 16.dp, dashed: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(radius)
    Column(
        modifier.clip(shape)
            .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.055f), Color.White.copy(alpha = 0.02f))))
            .border(BorderStroke(1.dp, Color.White.copy(alpha = if (dashed) 0.16f else 0.08f)), shape)
            .padding(padding),
        content = content,
    )
}

@Composable
fun ScreenHeader(kicker: String, title: String, accent: String? = null, trailing: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f)) {
            Text(kicker.uppercase(), style = Type.kicker)
            Spacer(Modifier.height(4.dp))
            Text(buildAnnotatedString {
                append(title)
                if (accent != null) { append(" "); withStyle(SpanStyle(fontStyle = FontStyle.Italic, color = Edith.CyanSoft)) { append(accent) } }
            }, style = Type.title)
        }
        trailing?.invoke()
    }
}

enum class ChipKind { LIVE, SIMULATED, DISCONNECTED, ERROR, NEUTRAL }

@Composable
fun StatusChip(kind: ChipKind, text: String, modifier: Modifier = Modifier) {
    val (fg, bg) = when (kind) {
        ChipKind.LIVE -> Edith.CyanSoft to Edith.Cyan.copy(alpha = 0.12f)
        ChipKind.SIMULATED -> Edith.Amber to Edith.Amber.copy(alpha = 0.12f)
        ChipKind.ERROR -> Edith.Red to Edith.Red.copy(alpha = 0.12f)
        ChipKind.DISCONNECTED, ChipKind.NEUTRAL -> Edith.Muted to Color.White.copy(alpha = 0.04f)
    }
    Row(
        modifier.clip(RoundedCornerShape(13.dp)).background(bg).border(1.dp, fg.copy(alpha = 0.4f), RoundedCornerShape(13.dp))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(if (kind == ChipKind.DISCONNECTED) Color.Transparent else fg).border(1.dp, fg, CircleShape))
        Spacer(Modifier.width(6.dp))
        Text(text.uppercase(), style = Type.mono.copy(color = fg, letterSpacing = 1.2.sp))
    }
}


/**
 * Pixel-exact rendering of a 128x64 framebuffer inside the gunmetal bezel with the glass/scene treatment.
 * The pixels drawn here are exactly the bits the glasses receive (same renderer as the firmware).
 */
@Composable
fun OledBezel(fb: Framebuffer, modifier: Modifier = Modifier, showScene: Boolean = true, pixel: Color = Edith.Pixel, label: String = "EDITH display preview") {
    val bezel = RoundedCornerShape(24.dp)
    Box(
        modifier.clip(bezel)
            .background(Brush.linearGradient(listOf(Color(0xFF4A525C), Color(0xFF1A1E23), Color(0xFF0A0C0F), Color(0xFF15191E), Color(0xFF3A4149))))
            .border(1.dp, Color.White.copy(alpha = 0.10f), bezel)
            .padding(14.dp)
            .semantics { contentDescription = label },
    ) {
        Canvas(Modifier.fillMaxWidth().aspectRatio(2f).clip(RoundedCornerShape(8.dp))) {
            if (showScene) {
                drawRect(Brush.verticalGradient(listOf(Color(0xFF141920), Color(0xFF07090C))))
                drawRect(Brush.radialGradient(listOf(Color(0x3DFFB060), Color.Transparent), center = Offset(size.width * 0.16f, size.height * 0.28f), radius = size.width * 0.35f))
                drawRect(Brush.radialGradient(listOf(Color(0x2E5A8CFF), Color.Transparent), center = Offset(size.width * 0.84f, size.height * 0.78f), radius = size.width * 0.4f))
            } else drawRect(Color.Black)
            val px = size.width / Framebuffer.W
            val glow = pixel.copy(alpha = 0.22f)
            for (y in 0 until Framebuffer.H) for (x in 0 until Framebuffer.W) {
                if (!fb.getPixel(x, y)) continue
                drawRect(glow, Offset(x * px - px * 0.4f, y * px - px * 0.4f), Size(px * 1.8f, px * 1.8f))
            }
            for (y in 0 until Framebuffer.H) for (x in 0 until Framebuffer.W) {
                if (fb.getPixel(x, y)) drawRect(pixel, Offset(x * px, y * px), Size(px * 0.86f, px * 0.86f))
            }
            drawRect(Brush.linearGradient(listOf(Color.White.copy(alpha = 0.09f), Color.Transparent, Color.Transparent, Color.White.copy(alpha = 0.04f)), start = Offset.Zero, end = Offset(size.width, size.height)))
        }
    }
}

@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, icon: ImageVector? = null) {
    Button(onClick, modifier.heightIn(min = 48.dp), enabled = enabled, shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Edith.CyanSoft, contentColor = Edith.OnCyan, disabledContainerColor = Color.White.copy(alpha = 0.08f))) {
        if (icon != null) { Icon(icon, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)) }
        Text(text, style = Type.bodyStrong.copy(color = if (enabled) Edith.OnCyan else Edith.Muted))
    }
}

@Composable
fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, danger: Boolean = false, icon: ImageVector? = null) {
    OutlinedButton(onClick, modifier.heightIn(min = 48.dp), enabled = enabled, shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, if (danger) Edith.Red.copy(alpha = 0.5f) else Color.White.copy(alpha = 0.12f)),
        colors = ButtonDefaults.outlinedButtonColors(containerColor = Color.White.copy(alpha = 0.03f), contentColor = if (danger) Edith.Red else Edith.Text)) {
        if (icon != null) { Icon(icon, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)) }
        Text(text, style = Type.body.copy(color = if (danger) Edith.Red else if (enabled) Edith.Text else Edith.Muted))
    }
}

@Composable
fun IconAction(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, highlighted: Boolean = false, size: Dp = 48.dp, enabled: Boolean = true) {
    Box(
        modifier.size(size).clip(CircleShape)
            .background(if (highlighted) Edith.CyanSoft else Color.White.copy(alpha = 0.05f))
            .border(1.dp, Color.White.copy(alpha = if (highlighted) 0f else 0.1f), CircleShape)
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = if (highlighted) Edith.OnCyan else if (enabled) Edith.Text else Edith.Muted, modifier = Modifier.size(size * 0.42f)) }
}

@Composable
fun SettingSwitch(title: String, subtitle: String? = null, checked: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean = true) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(enabled = enabled) { onChange(!checked) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.body.copy(color = if (enabled) Edith.Text else Edith.Muted))
            if (subtitle != null) Text(subtitle, style = Type.small)
        }
        Switch(checked, onChange, enabled = enabled, colors = SwitchDefaults.colors(checkedThumbColor = Edith.OnCyan, checkedTrackColor = Edith.CyanSoft, uncheckedTrackColor = Color.White.copy(alpha = 0.08f)))
    }
}

@Composable
fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, enabled: (Int) -> Boolean = { true }) {
    Row(modifier.clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.05f)).padding(3.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        options.forEachIndexed { i, o ->
            val on = i == selected
            Box(
                Modifier.weight(1f).heightIn(min = 40.dp).clip(RoundedCornerShape(9.dp))
                    .background(if (on) Color.White.copy(alpha = 0.12f) else Color.Transparent)
                    .clickable(enabled = enabled(i)) { onSelect(i) },
                contentAlignment = Alignment.Center,
            ) { Text(o, style = Type.small.copy(color = when { !enabled(i) -> Edith.Muted.copy(alpha = 0.4f); on -> Edith.Text; else -> Edith.Muted })) }
        }
    }
}

@Composable
fun MetricTile(value: String, label: String, modifier: Modifier = Modifier, color: Color = Edith.CyanSoft) {
    GlassCard(modifier, radius = 18.dp, padding = 12.dp) {
        Text(value, style = Type.metric.copy(color = color), maxLines = 1)
        Text(label, style = Type.small)
    }
}

@Composable
fun KeyValue(key: String, value: String, valueColor: Color = Edith.Text, modifier: Modifier = Modifier) {
    Column(modifier.clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.04f)).padding(horizontal = 10.dp, vertical = 8.dp)) {
        Text(key, style = Type.small)
        Text(value, style = Type.mono.copy(color = valueColor), maxLines = 1)
    }
}

@Composable
fun SectionLabel(text: String) = Text(text.uppercase(), style = Type.kicker.copy(color = Edith.Muted), modifier = Modifier.padding(top = 4.dp, bottom = 2.dp))

@Composable
fun RowScope.Grow() = Spacer(Modifier.weight(1f))
