package io.github.blackwellcode.streamvault.ui

import androidx.compose.ui.graphics.Shape
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

/**
 * Tappable with spring feedback: shrinks slightly when pressed and springs back,
 * with a brief haptic pulse. Replaces `clickable` on cards and buttons.
 */
@Composable
fun Modifier.springClick(
    role: Role = Role.Button,
    onClickLabel: String? = null,
    pressedScale: Float = 0.96f,
    /** Shape of the hover surface; null = square. */
    shape: Shape? = null,
    onClick: () -> Unit,
): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val hovered by source.collectIsHoveredAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else if (hovered) 1.02f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "springClick",
    )
    return this
        .pointerHoverIcon(PointerIcon.Hand)
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
            if (shape != null) {
                this.shape = shape
                clip = true
            }
        }
        .clickable(
            interactionSource = source,
            indication = ripple(color = Vault.AccentBright),
            role = role,
            onClickLabel = onClickLabel,
        ) {
            onClick()
        }
}

/**
 * Value running endlessly from 0 to [end] (linear, [periodMs] per round). While the window
 * has no focus ([LocalWindowFocused]), it stands still and continues afterwards at the same point
 * instead of computing frames in the background.
 */
@Composable
fun rememberLoopingValue(end: Float, periodMs: Int): State<Float> {
    val running = LocalWindowFocused.current
    val value = remember { Animatable(0f) }
    LaunchedEffect(running, end, periodMs) {
        if (!running) return@LaunchedEffect
        while (true) {
            // Reports the loop as an endless animation; UI tests stop it here instead of waiting forever.
            withInfiniteAnimationFrameMillis { }
            val restMs = ((end - value.value) / end * periodMs).toInt().coerceAtLeast(1)
            value.animateTo(end, tween(restMs, easing = LinearEasing))
            value.snapTo(0f)
        }
    }
    return value.asState()
}

/**
 * Slowly drifting glow in theme colours behind the content: two soft patches of light
 * (accent at the top, progress colour opposite), circling once every 18 s.
 */
@Composable
fun AmbientGlow(modifier: Modifier = Modifier, intensity: Float = 1f) {
    val angle by rememberLoopingValue(end = (2 * Math.PI).toFloat(), periodMs = 18_000)
    val accent = Vault.Accent
    val second = Vault.ProgressFill
    Canvas(modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val r = maxOf(w, h * 0.5f) * 0.75f
        val c1 = Offset(w * (0.5f + 0.25f * cos(angle)), h * 0.05f + 40f * sin(angle))
        val c2 = Offset(w * (0.5f - 0.3f * cos(angle)), h * 0.32f + 60f * sin(angle * 2))
        drawCircle(
            brush = Brush.radialGradient(
                listOf(accent.copy(alpha = 0.30f * intensity), Color.Transparent),
                center = c1,
                radius = r,
            ),
            radius = r,
            center = c1,
        )
        drawCircle(
            brush = Brush.radialGradient(
                listOf(second.copy(alpha = 0.14f * intensity), Color.Transparent),
                center = c2,
                radius = r * 0.8f,
            ),
            radius = r * 0.8f,
            center = c2,
        )
    }
}

/**
 * Rotating colored ring around an avatar (accent → light → accent gradient). Live channels spin
 * faster and in live red so they stand out immediately in the bar.
 */
fun Modifier.glowRing(colors: List<Color>, rotation: () -> Float, width: Dp = 3.dp): Modifier = drawBehind {
    val stroke = width.toPx()
    // Read the angle only during draw so the rotation only redraws without triggering recomposition.
    rotate(rotation()) {
        drawCircle(
            brush = Brush.sweepGradient(colors, center = center),
            radius = size.minDimension / 2f - stroke / 2f,
            center = center,
            style = Stroke(stroke),
        )
    }
}
