package io.github.imnotify.app.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

/**
 * HyperOS / Miuix inspired color tokens.
 *
 * Light: background #F5F6F8, card #FFFFFF, accent #3482FF.
 * Dark: background #121214, card #1C1C1E, stroke #2C2C2E.
 * No blur / glass effects are used anywhere: hierarchy is expressed with color steps,
 * 1dp borders and tonal elevation only.
 */
@Immutable
data class HyperColors(
	val background: Color,
	val card: Color,
	val surfaceVariant: Color,
	val stroke: Color,
	val textPrimary: Color,
	val textSecondary: Color,
	val accent: Color,
	val onAccent: Color,
	val accentSoft: Color,
	val switchOff: Color,
	val fieldBg: Color,
	val warning: Color,
	val warningSoft: Color,
	val error: Color,
	val tabBar: Color,
	val scrim: Color,
)

private val HyperBlue = Color(0xFF3482FF)

private fun lightHyperColors(accent: Color = HyperBlue, onAccent: Color = Color.White) = HyperColors(
	background = Color(0xFFF5F6F8),
	card = Color(0xFFFFFFFF),
	surfaceVariant = Color(0xFFF0F2F5),
	stroke = Color(0xFFE6E8EC),
	textPrimary = Color(0xFF14161A),
	textSecondary = Color(0xFF6E7480),
	accent = accent,
	onAccent = onAccent,
	accentSoft = accent.copy(alpha = 0.12f),
	switchOff = Color(0xFFD9DCE2),
	fieldBg = Color(0xFFF5F6F8),
	warning = Color(0xFFFF9500),
	warningSoft = Color(0xFFFFF3E0),
	error = Color(0xFFFF3B30),
	tabBar = Color(0xF2FFFFFF),
	scrim = Color(0x66000000),
)

private fun darkHyperColors(accent: Color = HyperBlue, onAccent: Color = Color.White) = HyperColors(
	background = Color(0xFF121214),
	card = Color(0xFF1C1C1E),
	surfaceVariant = Color(0xFF26262A),
	stroke = Color(0xFF2C2C2E),
	textPrimary = Color(0xFFF5F5F7),
	textSecondary = Color(0xFF9A9AA3),
	accent = accent,
	onAccent = onAccent,
	accentSoft = accent.copy(alpha = 0.20f),
	switchOff = Color(0xFF3A3A3E),
	fieldBg = Color(0xFF26262A),
	warning = Color(0xFFFF9F0A),
	warningSoft = Color(0xFF3A2A12),
	error = Color(0xFFFF453A),
	tabBar = Color(0xF21C1C1E),
	scrim = Color(0x66000000),
)

val LocalHyperColors = staticCompositionLocalOf { lightHyperColors() }

object HyperTheme {
	val colors: HyperColors
		@Composable
		@ReadOnlyComposable
		get() = LocalHyperColors.current
}

@Composable
fun ImNotifyTheme(
	darkTheme: Boolean = isSystemInDarkTheme(),
	dynamicColor: Boolean = false,
	content: @Composable () -> Unit,
) {
	val context = LocalContext.current
	val canDynamic = dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
	val dynamicScheme = if (canDynamic) {
		if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
	} else null
	val accent = dynamicScheme?.primary ?: HyperBlue
	val onAccent = dynamicScheme?.onPrimary ?: Color.White
	val hyper = if (darkTheme) darkHyperColors(accent, onAccent) else lightHyperColors(accent, onAccent)
	val scheme = if (darkTheme) {
		darkColorScheme(
			primary = hyper.accent,
			onPrimary = hyper.onAccent,
			primaryContainer = hyper.accentSoft,
			onPrimaryContainer = hyper.accent,
			secondary = hyper.accent,
			onSecondary = hyper.onAccent,
			background = hyper.background,
			onBackground = hyper.textPrimary,
			surface = hyper.card,
			onSurface = hyper.textPrimary,
			surfaceVariant = hyper.surfaceVariant,
			onSurfaceVariant = hyper.textSecondary,
			outline = hyper.stroke,
			outlineVariant = hyper.stroke,
			error = hyper.error,
			onError = Color.White,
		)
	} else {
		lightColorScheme(
			primary = hyper.accent,
			onPrimary = hyper.onAccent,
			primaryContainer = hyper.accentSoft,
			onPrimaryContainer = hyper.accent,
			secondary = hyper.accent,
			onSecondary = hyper.onAccent,
			background = hyper.background,
			onBackground = hyper.textPrimary,
			surface = hyper.card,
			onSurface = hyper.textPrimary,
			surfaceVariant = hyper.surfaceVariant,
			onSurfaceVariant = hyper.textSecondary,
			outline = hyper.stroke,
			outlineVariant = hyper.stroke,
			error = hyper.error,
			onError = Color.White,
		)
	}
	CompositionLocalProvider(LocalHyperColors provides hyper) {
		MaterialTheme(colorScheme = scheme, content = content)
	}
}
