package io.github.imnotify.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.imnotify.app.ui.theme.HyperTheme

@Composable
fun HyperPage(
	title: String,
	subtitle: String? = null,
	state: LazyListState = rememberLazyListState(),
	frozenHeader: Boolean = false,
	actions: (@Composable () -> Unit)? = null,
	content: LazyListScope.() -> Unit,
) {
	val c = HyperTheme.colors
	val listContentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 136.dp)
	if (frozenHeader) {
		Column(
			modifier = Modifier
				.fillMaxSize()
				.statusBarsPadding(),
		) {
			Column(
				modifier = Modifier
					.fillMaxWidth()
					.background(c.background),
			) {
				HyperHeader(
					title = title,
					subtitle = subtitle,
					modifier = Modifier.padding(horizontal = 16.dp),
					actions = actions,
				)
				Box(
					Modifier
						.fillMaxWidth()
						.padding(horizontal = 16.dp)
						.height(1.dp)
						.background(c.stroke),
				)
			}
			LazyColumn(
				state = state,
				modifier = Modifier
					.fillMaxWidth()
					.weight(1f),
				contentPadding = listContentPadding,
				verticalArrangement = Arrangement.spacedBy(14.dp),
			) {
				content()
			}
		}
		return
	}
	LazyColumn(
		state = state,
		modifier = Modifier
			.fillMaxSize()
			.statusBarsPadding(),
		contentPadding = listContentPadding,
		verticalArrangement = Arrangement.spacedBy(14.dp),
	) {
		item { HyperHeader(title, subtitle, actions = actions) }
		content()
	}
}

/** Finite flash animation (3 pulses) used when jumping to a searched feature. */
@Composable
fun rememberFlashAlpha(active: Boolean, tick: Int): Float {
	val alpha = remember { Animatable(0f) }
	LaunchedEffect(active, tick) {
		if (active) {
			alpha.snapTo(0f)
			repeat(3) {
				alpha.animateTo(1f, tween(130))
				alpha.animateTo(0f, tween(150))
			}
		} else {
			alpha.snapTo(0f)
		}
	}
	return alpha.value
}

@Composable
fun HyperHeader(
	title: String,
	subtitle: String? = null,
	modifier: Modifier = Modifier,
	actions: (@Composable () -> Unit)? = null,
) {
	val c = HyperTheme.colors
	Row(
		modifier = modifier
			.fillMaxWidth()
			.padding(start = 8.dp, end = 8.dp, top = 10.dp, bottom = 4.dp),
		verticalAlignment = Alignment.Top,
	) {
		Column(Modifier.weight(1f)) {
			Text(
				text = title,
				color = c.textPrimary,
				fontSize = 30.sp,
				fontWeight = FontWeight.Bold,
				lineHeight = 36.sp,
			)
			if (!subtitle.isNullOrBlank()) {
				Spacer(Modifier.height(4.dp))
				Text(
					text = subtitle,
					color = c.textSecondary,
					fontSize = 13.sp,
					lineHeight = 18.sp,
				)
			}
		}
		if (actions != null) {
			Spacer(Modifier.width(8.dp))
			Box(Modifier.padding(top = 2.dp)) { actions() }
		}
	}
}

@Composable
fun HyperSection(title: String? = null, content: @Composable () -> Unit) {
	val c = HyperTheme.colors
	Column(Modifier.fillMaxWidth()) {
		if (!title.isNullOrBlank()) {
			Text(
				text = title,
				color = c.textSecondary,
				fontSize = 13.sp,
				fontWeight = FontWeight.Medium,
				modifier = Modifier.padding(start = 8.dp, bottom = 7.dp),
			)
		}
		content()
	}
}

@Composable
fun HyperCard(
	modifier: Modifier = Modifier,
	contentPadding: PaddingValues = PaddingValues(0.dp),
	content: @Composable ColumnScope.() -> Unit,
) {
	val c = HyperTheme.colors
	val shape = RoundedCornerShape(24.dp)
	Column(
		modifier = modifier
			.fillMaxWidth()
			.clip(shape)
			.background(c.card)
			.border(1.dp, c.stroke, shape)
			.padding(contentPadding),
		content = content,
	)
}

@Composable
fun HyperDivider(startInset: Dp = 0.dp) {
	Box(
		Modifier
			.fillMaxWidth()
			.padding(start = startInset)
			.height(1.dp)
			.background(HyperTheme.colors.stroke),
	)
}

@Composable
fun HyperIconBox(
	icon: ImageVector,
	modifier: Modifier = Modifier.size(38.dp),
	tint: Color = HyperTheme.colors.accent,
	background: Color = HyperTheme.colors.accentSoft,
	iconSize: Dp = 20.dp,
) {
	Box(
		modifier = modifier
			.clip(RoundedCornerShape(12.dp))
			.background(background),
		contentAlignment = Alignment.Center,
	) {
		Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(iconSize))
	}
}

@Composable
fun HyperSwitch(
	checked: Boolean,
	onCheckedChange: (Boolean) -> Unit,
	enabled: Boolean = true,
) {
	val c = HyperTheme.colors
	val trackColor by animateColorAsState(
		targetValue = if (checked) c.accent else c.switchOff,
		animationSpec = tween(180),
		label = "switchTrack",
	)
	val thumbOffset by animateDpAsState(
		targetValue = if (checked) 20.dp else 0.dp,
		animationSpec = tween(180),
		label = "switchThumb",
	)
	val interaction = remember { MutableInteractionSource() }
	Box(
		modifier = Modifier
			.width(48.dp)
			.height(28.dp)
			.clip(RoundedCornerShape(14.dp))
			.background(trackColor)
			.clickable(
				enabled = enabled,
				interactionSource = interaction,
				indication = null,
			) { onCheckedChange(!checked) }
			.padding(2.dp),
		contentAlignment = Alignment.CenterStart,
	) {
		Box(
			Modifier
				.offset(x = thumbOffset)
				.size(24.dp)
				.clip(CircleShape)
				.background(Color.White),
		)
	}
}

@Composable
fun HyperToggleRow(
	title: String,
	subtitle: String,
	checked: Boolean,
	icon: ImageVector? = null,
	highRisk: Boolean = false,
	actionLabel: String? = null,
	onAction: (() -> Unit)? = null,
	rowPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
	modifier: Modifier = Modifier,
	highlighted: Boolean = false,
	highlightTick: Int = 0,
	onCheckedChange: (Boolean) -> Unit,
) {
	val c = HyperTheme.colors
	val flash = rememberFlashAlpha(highlighted, highlightTick)
	Row(
		modifier = modifier
			.fillMaxWidth()
			.background(c.accent.copy(alpha = 0.20f * flash))
			.clickable { onCheckedChange(!checked) }
			.padding(rowPadding),
		verticalAlignment = Alignment.CenterVertically,
	) {
		if (icon != null) {
			HyperIconBox(
				icon = icon,
				tint = if (highRisk) c.warning else c.accent,
				background = if (highRisk) c.warningSoft else c.accentSoft,
			)
			Spacer(Modifier.width(12.dp))
		}
		Column(Modifier.weight(1f)) {
			Text(
				text = if (highRisk) "⚠ $title" else title,
				color = c.textPrimary,
				fontSize = 15.sp,
				fontWeight = FontWeight.Medium,
				lineHeight = 20.sp,
			)
			Spacer(Modifier.height(2.dp))
			Text(
				text = if (highRisk) "高风险功能，请谨慎开启 · $subtitle" else subtitle,
				color = if (highRisk) c.warning else c.textSecondary,
				fontSize = 12.sp,
				lineHeight = 16.sp,
				maxLines = 3,
				overflow = TextOverflow.Ellipsis,
			)
		}
		if (onAction != null) {
			Spacer(Modifier.width(8.dp))
			Box(
				modifier = Modifier
					.clip(RoundedCornerShape(10.dp))
					.background(c.accentSoft)
					.clickable { onAction() }
					.padding(horizontal = 10.dp, vertical = 6.dp),
			) {
				Text(
					text = actionLabel ?: "配置",
					color = c.accent,
					fontSize = 12.sp,
					fontWeight = FontWeight.Medium,
				)
			}
		}
		Spacer(Modifier.width(10.dp))
		HyperSwitch(checked = checked, onCheckedChange = onCheckedChange)
	}
}

@Composable
fun HyperNavRow(
	title: String,
	subtitle: String,
	icon: ImageVector,
	onClick: () -> Unit,
	trailingText: String? = null,
	trailingActive: Boolean = false,
) {
	val c = HyperTheme.colors
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.clickable(onClick = onClick)
			.padding(horizontal = 16.dp, vertical = 13.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		HyperIconBox(icon = icon)
		Spacer(Modifier.width(12.dp))
		Column(Modifier.weight(1f)) {
			Text(
				text = title,
				color = c.textPrimary,
				fontSize = 15.sp,
				fontWeight = FontWeight.Medium,
				lineHeight = 20.sp,
			)
			if (subtitle.isNotBlank()) {
				Spacer(Modifier.height(2.dp))
				Text(
					text = subtitle,
					color = c.textSecondary,
					fontSize = 12.sp,
					lineHeight = 16.sp,
					maxLines = 2,
					overflow = TextOverflow.Ellipsis,
				)
			}
		}
		if (trailingText != null) {
			Spacer(Modifier.width(8.dp))
			HyperPill(
				text = trailingText,
				tone = if (trailingActive) c.accent else c.textSecondary,
				background = if (trailingActive) c.accentSoft else c.surfaceVariant,
			)
		}
		Spacer(Modifier.width(4.dp))
		Icon(
			Icons.AutoMirrored.Filled.KeyboardArrowRight,
			contentDescription = null,
			tint = c.textSecondary.copy(alpha = 0.65f),
			modifier = Modifier.size(20.dp),
		)
	}
}

@Composable
fun HyperPill(
	text: String,
	tone: Color = HyperTheme.colors.accent,
	background: Color = tone.copy(alpha = 0.12f),
) {
	Box(
		modifier = Modifier
			.clip(RoundedCornerShape(999.dp))
			.background(background)
			.padding(horizontal = 9.dp, vertical = 4.dp),
		contentAlignment = Alignment.Center,
	) {
		Text(
			text = text,
			color = tone,
			fontSize = 11.sp,
			fontWeight = FontWeight.Medium,
			maxLines = 1,
		)
	}
}

@Composable
fun HyperSegmented(
	options: List<String>,
	selectedIndex: Int,
	onSelect: (Int) -> Unit,
) {
	val c = HyperTheme.colors
	val shape = RoundedCornerShape(14.dp)
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.clip(shape)
			.background(c.surfaceVariant)
			.border(1.dp, c.stroke, shape)
			.padding(3.dp),
		horizontalArrangement = Arrangement.spacedBy(4.dp),
	) {
		options.forEachIndexed { index, label ->
			val selected = index == selectedIndex
			val bg by animateColorAsState(
				targetValue = if (selected) c.accent else Color.Transparent,
				animationSpec = tween(180),
				label = "segmentBg",
			)
			val fg by animateColorAsState(
				targetValue = if (selected) c.onAccent else c.textSecondary,
				animationSpec = tween(180),
				label = "segmentFg",
			)
			Box(
				modifier = Modifier
					.weight(1f)
					.height(38.dp)
					.clip(RoundedCornerShape(11.dp))
					.background(bg)
					.clickable { onSelect(index) },
				contentAlignment = Alignment.Center,
			) {
				Text(
					text = label,
					color = fg,
					fontSize = 13.sp,
					fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
				)
			}
		}
	}
}

@Composable
fun HyperSearchField(
	value: String,
	onValueChange: (String) -> Unit,
	placeholder: String,
	onFocusChanged: (Boolean) -> Unit = {},
	modifier: Modifier = Modifier,
) {
	val c = HyperTheme.colors
	var focused by remember { mutableStateOf(false) }
	BasicTextField(
		value = value,
		onValueChange = onValueChange,
		singleLine = true,
		textStyle = TextStyle(color = c.textPrimary, fontSize = 14.sp),
		cursorBrush = SolidColor(c.accent),
		modifier = modifier
			.fillMaxWidth()
			.onFocusChanged {
				focused = it.isFocused
				onFocusChanged(it.isFocused)
			},
		decorationBox = { inner ->
			Row(
				modifier = Modifier
					.fillMaxWidth()
					.clip(RoundedCornerShape(16.dp))
					.background(c.fieldBg)
					.border(1.dp, if (focused) c.accent else c.stroke, RoundedCornerShape(16.dp))
					.padding(start = 12.dp, end = 8.dp, top = 11.dp, bottom = 11.dp),
				verticalAlignment = Alignment.CenterVertically,
			) {
				Icon(
					Icons.Default.Search,
					contentDescription = null,
					tint = if (focused) c.accent else c.textSecondary,
					modifier = Modifier.size(18.dp),
				)
				Spacer(Modifier.width(8.dp))
				Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
					if (value.isEmpty()) {
						Text(
							text = placeholder,
							color = c.textSecondary.copy(alpha = 0.75f),
							fontSize = 14.sp,
							maxLines = 1,
							overflow = TextOverflow.Ellipsis,
						)
					}
					inner()
				}
				if (value.isNotEmpty()) {
					Box(
						modifier = Modifier
							.size(24.dp)
							.clip(CircleShape)
							.clickable { onValueChange("") },
						contentAlignment = Alignment.Center,
					) {
						Icon(
							Icons.Default.Close,
							contentDescription = "清空",
							tint = c.textSecondary,
							modifier = Modifier.size(16.dp),
						)
					}
				}
			}
		},
	)
}

@Composable
fun HyperTextField(
	value: String,
	onValueChange: (String) -> Unit,
	label: String? = null,
	placeholder: String? = null,
	modifier: Modifier = Modifier,
) {
	val c = HyperTheme.colors
	var focused by remember { mutableStateOf(false) }
	Column(modifier) {
		if (!label.isNullOrBlank()) {
			Text(
				text = label,
				color = c.textSecondary,
				fontSize = 12.sp,
				fontWeight = FontWeight.Medium,
				modifier = Modifier.padding(start = 4.dp),
			)
			Spacer(Modifier.height(6.dp))
		}
		BasicTextField(
			value = value,
			onValueChange = onValueChange,
			singleLine = true,
			textStyle = TextStyle(color = c.textPrimary, fontSize = 15.sp),
			cursorBrush = SolidColor(c.accent),
			modifier = Modifier
				.fillMaxWidth()
				.onFocusChanged { focused = it.isFocused },
			decorationBox = { inner ->
				Box(
					modifier = Modifier
						.fillMaxWidth()
						.clip(RoundedCornerShape(16.dp))
						.background(c.fieldBg)
						.border(1.dp, if (focused) c.accent else c.stroke, RoundedCornerShape(16.dp))
						.padding(horizontal = 14.dp, vertical = 13.dp),
					contentAlignment = Alignment.CenterStart,
				) {
					if (value.isEmpty() && !placeholder.isNullOrBlank()) {
						Text(
							text = placeholder,
							color = c.textSecondary.copy(alpha = 0.75f),
							fontSize = 15.sp,
							maxLines = 1,
							overflow = TextOverflow.Ellipsis,
						)
					}
					inner()
				}
			},
		)
	}
}

@Composable
fun HyperPrimaryButton(
	text: String,
	onClick: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val c = HyperTheme.colors
	Box(
		modifier = modifier
			.height(48.dp)
			.clip(RoundedCornerShape(16.dp))
			.background(c.accent)
			.clickable(onClick = onClick),
		contentAlignment = Alignment.Center,
	) {
		Text(text, color = c.onAccent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
	}
}

@Composable
fun HyperSecondaryButton(
	text: String,
	onClick: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val c = HyperTheme.colors
	Box(
		modifier = modifier
			.height(48.dp)
			.clip(RoundedCornerShape(16.dp))
			.background(c.surfaceVariant)
			.border(1.dp, c.stroke, RoundedCornerShape(16.dp))
			.clickable(onClick = onClick),
		contentAlignment = Alignment.Center,
	) {
		Text(text, color = c.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
	}
}

/**
 * In-tree modal panel: 40% black scrim + solid card panel with 28dp top corners and a 1dp border.
 * Placed as the last child of the root Box so it covers the bottom navigation as well.
 */
@Composable
fun HyperDialog(
	title: String,
	onDismiss: () -> Unit,
	content: @Composable ColumnScope.() -> Unit,
	actions: @Composable RowScope.() -> Unit,
) {
	val c = HyperTheme.colors
	val scrimInteraction = remember { MutableInteractionSource() }
	val panelInteraction = remember { MutableInteractionSource() }
	Box(Modifier.fillMaxSize()) {
		Box(
			modifier = Modifier
				.fillMaxSize()
				.background(c.scrim)
				.clickable(interactionSource = scrimInteraction, indication = null) { onDismiss() },
		)
		val shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
		Column(
			modifier = Modifier
				.align(Alignment.BottomCenter)
				.fillMaxWidth()
				.clip(shape)
				.background(c.card)
				.border(1.dp, c.stroke, shape)
				.clickable(interactionSource = panelInteraction, indication = null) { }
				.navigationBarsPadding()
				.padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 18.dp),
		) {
			Text(
				text = title,
				color = c.textPrimary,
				fontSize = 20.sp,
				fontWeight = FontWeight.SemiBold,
			)
			Spacer(Modifier.height(14.dp))
			content()
			Spacer(Modifier.height(20.dp))
			Row(
				modifier = Modifier.fillMaxWidth(),
				horizontalArrangement = Arrangement.spacedBy(10.dp),
				content = actions,
			)
		}
	}
}
