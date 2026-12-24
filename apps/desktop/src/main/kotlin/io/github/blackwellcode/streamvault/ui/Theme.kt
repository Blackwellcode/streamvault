package io.github.blackwellcode.streamvault.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.foundation.LocalContextMenuRepresentation
import androidx.compose.foundation.DefaultContextMenuRepresentation
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/** Colours of one theme. ThemeContrastTest checks the contrast ratios. */
@Immutable
data class VaultPalette(
    val background: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val thumbBackground: Color,
    val border: Color,
    val avatarBorder: Color,
    val text: Color,
    val text2: Color,
    val textMuted: Color,
    /** Fill colour for surfaces with white text (contrast at least 4.5). */
    val accent: Color,
    /** Bright accent for text and icons on dark surfaces (channel names, active icons). */
    val accentBright: Color,
    val progressFill: Color,
    val avatarRing: Color,
    val bannerFallbackStart: Color,
    val bannerFallbackEnd: Color,
    val noticeText: Color,
)

/** Colour schemes of the app. The mark is the same in every scheme and only takes on its accent colour. */
enum class AppTheme(
    val key: String,
    val label: String,
    val tagline: String,
    val palette: VaultPalette,
) {
    Vault(
        key = "vault",
        label = "Vault",
        tagline = "Graphite, teal and brass",
        palette = VaultPalette(
            background = Color(0xFF0E1112),
            surface = Color(0xFF161A1B),
            surfaceElevated = Color(0xFF1E2425),
            thumbBackground = Color(0xFF121617),
            border = Color(0xFF2E3739),
            avatarBorder = Color(0xFF465254),
            text = Color(0xFFF2F5F4),
            text2 = Color(0xFFA9B5B4),
            textMuted = Color(0xFF7F8C8B),
            accent = Color(0xFF0F7F73),
            accentBright = Color(0xFF5FD4C0),
            progressFill = Color(0xFF22A898),
            avatarRing = Color(0xFF0F7F73),
            bannerFallbackStart = Color(0xFF0E4A44),
            bannerFallbackEnd = Color(0xFF1C2324),
            noticeText = Color(0xFFD3E2DF),
        ),
    ),
    Copper(
        key = "copper",
        label = "Copper",
        tagline = "Warm metal on dark clay",
        palette = VaultPalette(
            background = Color(0xFF120F0D),
            surface = Color(0xFF1B1714),
            surfaceElevated = Color(0xFF25201C),
            thumbBackground = Color(0xFF15110F),
            border = Color(0xFF3B322B),
            avatarBorder = Color(0xFF574A40),
            text = Color(0xFFF5F1EE),
            text2 = Color(0xFFBDB1A8),
            textMuted = Color(0xFF8F8279),
            accent = Color(0xFFA8511F),
            accentBright = Color(0xFFF0A477),
            progressFill = Color(0xFFD9682F),
            avatarRing = Color(0xFFC4642E),
            bannerFallbackStart = Color(0xFF5E2F15),
            bannerFallbackEnd = Color(0xFF261F1A),
            noticeText = Color(0xFFE9DACF),
        ),
    ),
    Harbor(
        key = "harbor",
        label = "Harbor",
        tagline = "Steel blue, calm and cool",
        palette = VaultPalette(
            background = Color(0xFF0C1015),
            surface = Color(0xFF141A21),
            surfaceElevated = Color(0xFF1C242D),
            thumbBackground = Color(0xFF0F141A),
            border = Color(0xFF2C3844),
            avatarBorder = Color(0xFF445463),
            text = Color(0xFFF1F4F7),
            text2 = Color(0xFFA8B4C0),
            textMuted = Color(0xFF7C8A98),
            accent = Color(0xFF2C6CA8),
            accentBright = Color(0xFF8CC1F2),
            progressFill = Color(0xFF3F8FD6),
            avatarRing = Color(0xFF3A7FBF),
            bannerFallbackStart = Color(0xFF1A3F63),
            bannerFallbackEnd = Color(0xFF1B232C),
            noticeText = Color(0xFFD3E0EC),
        ),
    ),
    Orchid(
        key = "orchid",
        label = "Orchid",
        tagline = "Soft magenta on ink",
        palette = VaultPalette(
            background = Color(0xFF110D12),
            surface = Color(0xFF1A151C),
            surfaceElevated = Color(0xFF241E27),
            thumbBackground = Color(0xFF151117),
            border = Color(0xFF3A303E),
            avatarBorder = Color(0xFF56485C),
            text = Color(0xFFF4F0F5),
            text2 = Color(0xFFB9AEBD),
            textMuted = Color(0xFF8A7E8F),
            accent = Color(0xFF93479B),
            accentBright = Color(0xFFDDA3E3),
            progressFill = Color(0xFFB45FBD),
            avatarRing = Color(0xFFA555AF),
            bannerFallbackStart = Color(0xFF4E2553),
            bannerFallbackEnd = Color(0xFF251E28),
            noticeText = Color(0xFFE6D8E9),
        ),
    ),
    ;

    companion object {
        fun fromKey(key: String?): AppTheme = entries.firstOrNull { it.key == key } ?: Vault
    }
}

/**
 * Colours of the active theme. The values are getters on Compose state, so switching the theme
 * recolours every screen without callers passing anything along.
 */
object Vault {
    var theme: AppTheme by mutableStateOf(AppTheme.Vault)

    private val p: VaultPalette get() = theme.palette

    val Background: Color get() = p.background
    val Surface: Color get() = p.surface
    val SurfaceElevated: Color get() = p.surfaceElevated
    val ThumbBackground: Color get() = p.thumbBackground
    val Border: Color get() = p.border
    val AvatarBorder: Color get() = p.avatarBorder

    val Text: Color get() = p.text
    val Heading = Color(0xFFFFFFFF)
    val Text2: Color get() = p.text2
    val TextMuted: Color get() = p.textMuted

    val Accent: Color get() = p.accent
    val AccentBright: Color get() = p.accentBright
    val Live = Color(0xFFF04458)

    /** Parts of a recording that were already watched live. */
    val WatchedLive = Color(0xFFFFC24B)
    val ChannelName: Color get() = p.accentBright
    val Online = Color(0xFF48D6A2)

    /** Progress: white track at 22 %, filled with the theme colour. */
    val ProgressTrack = Color(0x38FFFFFF)
    val ProgressFill: Color get() = p.progressFill

    /** Channel header: ring around the large avatar, and the gradient shown without a banner. */
    val AvatarRing: Color get() = p.avatarRing
    val BannerFallbackStart: Color get() = p.bannerFallbackStart
    val BannerFallbackEnd: Color get() = p.bannerFallbackEnd
    val BannerScrimTop: Color get() = p.background.copy(alpha = 0.35f)
    val BannerScrimBottom: Color get() = p.background.copy(alpha = 0.9f)

    val NoticeText: Color get() = p.noticeText
    val Error = Color(0xFFFFB4AB)
}

@Composable
fun StreamVaultTheme(content: @Composable () -> Unit) {
    val theme = Vault.theme
    val colors = remember(theme) {
        val p = theme.palette
        darkColorScheme(
            primary = p.accent,
            onPrimary = Color.White,
            primaryContainer = p.accent,
            onPrimaryContainer = Color.White,
            background = p.background,
            onBackground = p.text,
            surface = p.surface,
            onSurface = p.text,
            surfaceVariant = p.surfaceElevated,
            onSurfaceVariant = p.text2,
            surfaceContainerLowest = p.background,
            surfaceContainerLow = p.surface,
            surfaceContainer = p.surface,
            surfaceContainerHigh = p.surfaceElevated,
            surfaceContainerHighest = p.surfaceElevated,
            // Selected filter chips: Material would otherwise fall back to a purple that fits no theme.
            secondaryContainer = p.accent.copy(alpha = 0.38f).compositeOver(p.surface),
            onSecondaryContainer = p.text,
            outline = p.border,
            outlineVariant = p.border,
            error = Vault.Live,
            onError = Color.White,
        )
    }
    val contextMenu = remember(theme) {
        DefaultContextMenuRepresentation(
            backgroundColor = theme.palette.surfaceElevated,
            textColor = theme.palette.text,
            itemHoverColor = theme.palette.accent.copy(alpha = 0.30f),
        )
    }
    MaterialTheme(colorScheme = colors) {
        CompositionLocalProvider(
            LocalContextMenuRepresentation provides contextMenu,
            // Mouse instead of touch: no 48 dp minimum size around switches and chips.
            LocalMinimumInteractiveComponentSize provides Dp.Unspecified,
            content = content,
        )
    }
}
