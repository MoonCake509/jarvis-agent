package net.jarvis.agent.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Кнопка голоса: круг 96 в кольце 128. В покое — графитовая,
 * при разговоре загорается янтарём. Удержание запускает фразу.
 */
@Composable
fun VoiceOrb(
    listening: Boolean,
    onPressStart: () -> Unit,
    onPressEnd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ringColor = if (listening) JarvisColors.Tertiary else JarvisColors.Hairline
    val fill = if (listening) JarvisColors.Tertiary else JarvisColors.Surface
    val iconColor = if (listening) JarvisColors.Neutral else JarvisColors.Primary

    Box(
        modifier = modifier.size(JarvisSize.OrbRing),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(JarvisSize.OrbRing)
                .border(JarvisSize.Hairline, ringColor, CircleShape),
        )
        Box(
            modifier = Modifier
                .size(JarvisSize.Orb)
                .clip(CircleShape)
                .background(fill)
                .pointerInput(Unit) {
                    detectTapGestures(
                        onPress = {
                            onPressStart()
                            tryAwaitRelease()
                            onPressEnd()
                        },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            MicIcon(color = iconColor, size = JarvisSize.Icon)
        }
    }
}

/** Иконка микрофона: капсула, дуга и ножка, обводка 2. */
@Composable
private fun MicIcon(color: Color, size: Dp) {
    Canvas(modifier = Modifier.size(size)) {
        val stroke = 2.dp.toPx()
        val width = this.size.width
        val height = this.size.height
        drawRoundRect(
            color = color,
            topLeft = Offset(width * 0.34f, height * 0.08f),
            size = Size(width * 0.32f, height * 0.50f),
            cornerRadius = CornerRadius(width * 0.16f, width * 0.16f),
            style = Stroke(width = stroke),
        )
        drawArc(
            color = color,
            startAngle = 0f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(width * 0.14f, height * 0.20f),
            size = Size(width * 0.72f, height * 0.60f),
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
        drawLine(
            color = color,
            start = Offset(width / 2f, height * 0.80f),
            end = Offset(width / 2f, height * 0.96f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}
