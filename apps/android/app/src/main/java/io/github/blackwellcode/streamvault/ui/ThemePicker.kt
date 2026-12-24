package io.github.blackwellcode.streamvault.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.absoluteValue
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Theme carousel: every theme shows the mark on its own glow.
 * Swiping recolours the app at once ([onSelect] fires when a card settles).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThemePickerSheet(
    current: AppTheme,
    onSelect: (AppTheme) -> Unit,
    onDismiss: () -> Unit,
    onLogout: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val themes = AppTheme.entries
    val pager = rememberPagerState(initialPage = themes.indexOf(current)) { themes.size }
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }
            .distinctUntilChanged()
            .collect { page ->
                val picked = themes[page]
                if (picked != Vault.theme) {
                    haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    onSelect(picked)
                }
            }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Vault.Surface,
        contentColor = Vault.Text,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(bottom = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Your look", color = Vault.Heading, fontSize = 22.sp, fontWeight = FontWeight.Black)
            Spacer(Modifier.height(4.dp))
            Text(
                "Swipe to recolour the app.",
                color = Vault.Text2,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 32.dp),
            )
            Spacer(Modifier.height(18.dp))
            // Fixed card width: otherwise a huge card on the unfolded foldable, neighbours stay visible.
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val side = ((maxWidth - CardWidth) / 2).coerceAtLeast(40.dp)
                HorizontalPager(
                    state = pager,
                    contentPadding = PaddingValues(horizontal = side),
                    pageSpacing = 14.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) { page ->
                    val theme = themes[page]
                    // Neighbouring cards smaller and paler, the middle one full.
                    val offset = ((pager.currentPage - page) + pager.currentPageOffsetFraction).absoluteValue.coerceIn(0f, 1f)
                    ThemeCard(
                        theme = theme,
                        active = theme == Vault.theme,
                        modifier = Modifier
                            .graphicsLayer {
                                val scale = 1f - 0.12f * offset
                                scaleX = scale
                                scaleY = scale
                                alpha = 1f - 0.45f * offset
                            }
                            .springClick(onClickLabel = "Select ${theme.label}") {
                                scope.launch { pager.animateScrollToPage(page) }
                            },
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                themes.forEachIndexed { index, theme ->
                    val selected = pager.currentPage == index
                    val width by animateDpAsState(if (selected) 24.dp else 8.dp, label = "dotWidth")
                    val color by animateColorAsState(
                        if (selected) theme.palette.accentBright else Vault.Border,
                        label = "dotColor",
                    )
                    Box(
                        modifier = Modifier
                            .size(width = width, height = 8.dp)
                            .clip(CircleShape)
                            .background(color),
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            // Rarely used, so here instead of in the bottom bar.
            TextButton(onClick = onLogout) {
                Icon(VaultIcons.Logout, contentDescription = null, tint = Vault.Text2, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Sign out", color = Vault.Text2, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun ThemeCard(theme: AppTheme, active: Boolean, modifier: Modifier = Modifier) {
    val p = theme.palette
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(
                Brush.verticalGradient(
                    listOf(p.bannerFallbackStart.copy(alpha = 0.85f), p.background, p.background),
                ),
            )
            .semantics(mergeDescendants = true) {
                contentDescription = "${theme.label}: ${theme.tagline}"
                stateDescription = if (active) "aktiv" else "not active"
            }
            .padding(vertical = 18.dp, horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Box(
                modifier = Modifier
                    .size(180.dp)
                    .background(
                        Brush.radialGradient(listOf(p.accent.copy(alpha = 0.55f), Color.Transparent)),
                        CircleShape,
                    ),
            )
            Image(
                painter = rememberLogoPainter(theme),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(170.dp),
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(theme.label, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Black)
            if (active) {
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(p.accent),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(VaultIcons.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                }
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(theme.tagline, color = p.text2, fontSize = 13.sp)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(p.accent, p.accentBright, p.progressFill, p.surfaceElevated).forEach { swatch ->
                Box(
                    modifier = Modifier
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(swatch),
                )
            }
        }
    }
}

private val CardWidth = 290.dp
