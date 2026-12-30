package net.jarvis.agent.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Токены DESIGN.md (вариант «Ореол»). Экраны берут цвет, размер и радиус
 * только отсюда: «сырых» hex в коде экранов нет.
 */
object JarvisColors {
    val Neutral = Color(0xFF0B0D10)
    val Surface = Color(0xFF14171C)
    val Hairline = Color(0xFF22272E)
    val Primary = Color(0xFFE8EAED)
    val Secondary = Color(0xFFA2A8AF)
    val Muted = Color(0xFF7C838B)
    val Tertiary = Color(0xFFE8B15A)
}

object JarvisType {
    val Display = TextStyle(
        fontSize = 28.sp,
        lineHeight = 34.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.28).sp,
    )
    val BodyLarge = TextStyle(fontSize = 17.sp, lineHeight = 24.sp)
    val Body = TextStyle(fontSize = 15.sp, lineHeight = 21.sp)
    val Caption = TextStyle(fontSize = 13.sp, lineHeight = 18.sp)
}

object JarvisSpace {
    val Xs = 4.dp
    val Sm = 8.dp
    val Md = 16.dp
    val Lg = 24.dp
    val Xl = 40.dp
}

object JarvisShape {
    val Sm = 10.dp
    val Md = 14.dp
    val Lg = 18.dp
}

object JarvisSize {
    val Orb = 96.dp
    val OrbRing = 128.dp
    val Control = 32.dp
    val Icon = 28.dp
    val Hairline = 1.dp
}
