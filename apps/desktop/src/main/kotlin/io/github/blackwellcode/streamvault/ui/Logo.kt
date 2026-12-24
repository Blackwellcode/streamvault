package io.github.blackwellcode.streamvault.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.unit.dp

private val Brass = Color(0xFFE0B15A)

/** The StreamVault mark: a vault wheel around a play triangle. Same geometry as scripts/render_brand.py. */
fun vaultMark(ring: Color, play: Color = Brass): ImageVector =
    ImageVector.Builder("StreamVault", 48.dp, 48.dp, 48f, 48f)
        .path(stroke = SolidColor(ring), strokeLineWidth = 5f, strokeLineCap = StrokeCap.Round) {
            moveTo(34.61f, 34.61f); lineTo(38.5f, 38.5f)
            moveTo(13.39f, 34.61f); lineTo(9.5f, 38.5f)
            moveTo(13.39f, 13.39f); lineTo(9.5f, 9.5f)
            moveTo(34.61f, 13.39f); lineTo(38.5f, 9.5f)
        }
        .path(stroke = SolidColor(ring), strokeLineWidth = 4.4f) {
            moveTo(38f, 24f)
            arcTo(14f, 14f, 0f, isMoreThanHalf = true, isPositiveArc = true, 10f, 24f)
            arcTo(14f, 14f, 0f, isMoreThanHalf = true, isPositiveArc = true, 38f, 24f)
            close()
        }
        .path(fill = SolidColor(play), stroke = SolidColor(play), strokeLineWidth = 2f, strokeLineJoin = StrokeJoin.Round) {
            moveTo(20.6f, 18.2f); lineTo(30f, 24f); lineTo(20.6f, 29.8f); close()
        }
        .build()

/** The mark in the accent colour of [theme]. */
@Composable
fun rememberLogoPainter(theme: AppTheme): Painter =
    rememberVectorPainter(remember(theme) { vaultMark(theme.palette.accentBright) })
