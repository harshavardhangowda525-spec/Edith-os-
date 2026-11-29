package com.infinitywebapps.edith.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.infinitywebapps.edith.R

/** Tokens from the approved "premium direction" design (see docs/design.md). */
object Edith {
    val Void = Color(0xFF05070A)
    val Charcoal = Color(0xFF101317)
    val Card = Color(0xFF151A1F)
    val Line = Color(0x14FFFFFF)
    val Text = Color(0xFFEEF2F5)
    val Muted = Color(0xFFA9B3BD)
    val Cyan = Color(0xFF3CCFE6)
    val CyanSoft = Color(0xFF7FE3F2)
    val OnCyan = Color(0xFF04252B)
    val Champagne = Color(0xFFD9C29A)
    val Amber = Color(0xFFF0B44C)
    val Red = Color(0xFFF28B8B)
    val Pixel = Color(0xFFDFF7FF)
}

val Inter = FontFamily(Font(R.font.inter_400), Font(R.font.inter_500, FontWeight.Medium), Font(R.font.inter_600, FontWeight.SemiBold))
val Serif = FontFamily(Font(R.font.instrument_serif_400), Font(R.font.instrument_serif_400_italic, style = FontStyle.Italic))
val Mono = FontFamily(Font(R.font.jetbrains_mono_400), Font(R.font.jetbrains_mono_500, FontWeight.Medium))
val Dot = FontFamily(Font(R.font.doto_900, FontWeight.Black))

object Type {
    val kicker = TextStyle(fontFamily = Mono, fontSize = 11.sp, letterSpacing = 2.2.sp, color = Edith.Champagne)
    val title = TextStyle(fontFamily = Serif, fontSize = 36.sp, lineHeight = 40.sp, color = Edith.Text)
    val section = TextStyle(fontFamily = Serif, fontSize = 22.sp, color = Edith.Text)
    val body = TextStyle(fontFamily = Inter, fontSize = 14.sp, lineHeight = 20.sp, color = Edith.Text)
    val bodyStrong = body.copy(fontWeight = FontWeight.SemiBold)
    val small = TextStyle(fontFamily = Inter, fontSize = 12.sp, lineHeight = 16.sp, color = Edith.Muted)
    val mono = TextStyle(fontFamily = Mono, fontSize = 12.sp, color = Edith.Muted)
    val metric = TextStyle(fontFamily = Dot, fontWeight = FontWeight.Black, fontSize = 26.sp, color = Edith.CyanSoft)
}

@Composable
fun EdithTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Edith.Cyan, onPrimary = Edith.OnCyan, secondary = Edith.Champagne, background = Edith.Void,
            surface = Edith.Charcoal, onSurface = Edith.Text, onBackground = Edith.Text, surfaceVariant = Edith.Card,
            onSurfaceVariant = Edith.Muted, outline = Color(0x29FFFFFF), error = Edith.Red,
        ),
        typography = Typography(bodyMedium = Type.body, bodySmall = Type.small, labelLarge = Type.body.copy(fontWeight = FontWeight.Medium)),
        content = content,
    )
}
