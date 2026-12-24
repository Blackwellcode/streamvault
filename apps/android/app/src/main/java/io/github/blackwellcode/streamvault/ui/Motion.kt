package io.github.blackwellcode.streamvault.ui

import android.animation.ValueAnimator
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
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
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    onClick: () -> Unit,
): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "springClick",
    )
    val haptic = LocalHapticFeedback.current
    val clickModifier = if (onLongClick == null) {
        Modifier.clickable(
            interactionSource = source,
            indication = ripple(color = Vault.AccentBright),
            role = role,
            onClickLabel = onClickLabel,
        ) {
            haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
            onClick()
        }
    } else {
        Modifier.combinedClickable(
            interactionSource = source,
            indication = ripple(color = Vault.AccentBright),
            role = role,
            onClickLabel = onClickLabel,
            onLongClickLabel = onLongClickLabel,
            hapticFeedbackEnabled = false,
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
                onClick()
            },
            onLongClick = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onLongClick()
            },
        )
    }
    return this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .then(clickModifier)
}

/** May the library's continuous animations run? false while a full-screen player covers them. */
internal val LocalAmbientMotion = compositionLocalOf { true }

/**
 * Slowly drifting glow in theme colors behind the content: two soft light spots
 * (accent on top, progress color opposite) orbiting once every 18 s.
 *
 * Motion pauses when not visible: [active] off (e.g. under the fullscreen player),
 * in picture-in-picture, below STARTED (app in background), or when system “animations off” is set.
 */
@Composable
fun AmbientGlow(modifier: Modifier = Modifier, intensity: Float = 1f, active: Boolean = LocalAmbientMotion.current) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val lifecycle = activity?.lifecycle
    var started by remember(lifecycle) {
        mutableStateOf(lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) ?: true)
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> started = true
                Lifecycle.Event.ON_STOP -> started = false
                else -> Unit
            }
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }
    val inPip by rememberInPip(activity)
    // Read once during composition; if the user changes the scale, it applies on the next composition.
    val animationsEnabled = remember { ValueAnimator.areAnimatorsEnabled() }
    // Read the angle only while drawing, otherwise every frame would run through a recomposition.
    val angleState = if (active && started && !inPip && animationsEnabled) {
        val transition = rememberInfiniteTransition(label = "ambient")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = (2 * Math.PI).toFloat(),
            animationSpec = infiniteRepeatable(tween(18_000, easing = LinearEasing), RepeatMode.Restart),
            label = "ambientAngle",
        )
    } else {
        null
    }
    val accent = Vault.Accent
    val second = Vault.ProgressFill
    Canvas(modifier.fillMaxSize()) {
        val angle = angleState?.value ?: 0f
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
