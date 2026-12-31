package io.github.imnotify.app.ui

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import io.github.imnotify.adapter.qq.QQVersionSupport
import io.github.imnotify.app.R
import io.github.imnotify.app.SettingsRepository
import io.github.imnotify.app.ui.theme.HyperTheme
import io.github.imnotify.app.ui.theme.ImNotifyTheme
import io.github.imnotify.app.update.ReleaseInfo
import io.github.imnotify.app.update.UpdateChecker
import io.github.imnotify.core.adapter.BuildId
import io.github.imnotify.core.adapter.Capability
import io.github.imnotify.core.adapter.Feature
import io.github.imnotify.core.adapter.SupportReport
import io.github.imnotify.core.config.ModuleSettings
import io.github.imnotify.core.media.ImagePolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private enum class Screen(val label: String, val icon: ImageVector) {
	HOME("首页", Icons.Default.Home),
	WECHAT("微信", Icons.Default.Notifications),
	QQ("QQ", Icons.Default.Email),
	ABOUT("关于", Icons.Default.Info),
}

private enum class ConfigDialog { SLIM_ME, QQ_SLIM_SIDEBAR, DOWNLOAD_REDIRECT, QQ_DOWNLOAD_REDIRECT, HOOK_FAILURES }

private data class FeatureToggle(
	val key: String,
	val title: String,
	val subtitle: String,
	val icon: ImageVector,
	val highRisk: Boolean = false,
	val dialog: ConfigDialog? = null,
)

private val ROW_ICON_DIVIDER_INSET = 66.dp

@Composable
fun ImNotifyApp(settings: SettingsRepository) {
	var screen by remember { mutableStateOf(Screen.HOME) }
	var activeDialog by remember { mutableStateOf<ConfigDialog?>(null) }
	var hideBottomBar by remember { mutableStateOf(false) }
	val mode = settings.string(ModuleSettings.KEY_THEME_MODE, "system")
	val dynamic = settings.bool(ModuleSettings.KEY_DYNAMIC_COLOR)
	val systemDark = isSystemInDarkTheme()
	val darkTheme = when (mode) {
		"dark" -> true
		"light" -> false
		else -> systemDark
	}
	val view = LocalView.current
	SideEffect {
		val window = (view.context as? Activity)?.window ?: return@SideEffect
		val controller = WindowCompat.getInsetsController(window, view)
		controller.isAppearanceLightStatusBars = !darkTheme
		controller.isAppearanceLightNavigationBars = !darkTheme
	}

	ImNotifyTheme(darkTheme = darkTheme, dynamicColor = dynamic) {
		val c = HyperTheme.colors
		BackHandler(enabled = activeDialog != null) { activeDialog = null }
		BackHandler(enabled = activeDialog == null && screen != Screen.HOME) { screen = Screen.HOME }
		Box(Modifier.fillMaxSize().background(c.background)) {
			when (screen) {
				Screen.HOME -> HomeScreen(settings, onOpen = { screen = it }, onConfigure = { activeDialog = it })
				Screen.WECHAT -> WeChatScreen(settings, onConfigure = { activeDialog = it })
				Screen.QQ -> QQScreen(settings, onConfigure = { activeDialog = it })
				Screen.ABOUT -> AboutScreen(onOverlayVisible = { hideBottomBar = it })
			}
			if (!hideBottomBar) {
				HyperBottomBar(
					current = screen,
					onSelect = {
						activeDialog = null
						hideBottomBar = false
						screen = it
					},
					modifier = Modifier.align(Alignment.BottomCenter),
				)
			}
			when (activeDialog) {
				ConfigDialog.SLIM_ME -> SlimMeConfigDialog(settings) { activeDialog = null }
				ConfigDialog.QQ_SLIM_SIDEBAR -> QQSlimSidebarConfigDialog(settings) { activeDialog = null }
				ConfigDialog.DOWNLOAD_REDIRECT -> DownloadRedirectDialog(settings) { activeDialog = null }
				ConfigDialog.QQ_DOWNLOAD_REDIRECT -> QQDownloadRedirectDialog(settings) { activeDialog = null }
				ConfigDialog.HOOK_FAILURES -> HookFailuresDialog(settings) { activeDialog = null }
				null -> Unit
			}
		}
	}
}

@Composable
private fun HyperBottomBar(
	current: Screen,
	onSelect: (Screen) -> Unit,
	modifier: Modifier = Modifier,
) {
	val c = HyperTheme.colors
	Surface(
		modifier = modifier
			.fillMaxWidth()
			.navigationBarsPadding()
			.padding(start = 18.dp, end = 18.dp, bottom = 10.dp, top = 6.dp),
		shape = RoundedCornerShape(34.dp),
		color = c.tabBar,
		border = BorderStroke(1.dp, c.stroke),
		tonalElevation = 2.dp,
	) {
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.height(64.dp)
				.padding(6.dp),
			horizontalArrangement = Arrangement.spacedBy(4.dp),
		) {
			Screen.entries.forEach { item ->
				val selected = item == current
				val bg by animateColorAsState(
					targetValue = if (selected) c.accent else Color.Transparent,
					animationSpec = tween(180),
					label = "tabBg",
				)
				val fg by animateColorAsState(
					targetValue = if (selected) c.onAccent else c.textSecondary,
					animationSpec = tween(180),
					label = "tabFg",
				)
				Box(
					modifier = Modifier
						.weight(1f)
						.fillMaxHeight()
						.clip(RoundedCornerShape(28.dp))
						.background(bg)
						.clickable { onSelect(item) },
					contentAlignment = Alignment.Center,
				) {
					Column(horizontalAlignment = Alignment.CenterHorizontally) {
						Icon(item.icon, contentDescription = item.label, tint = fg, modifier = Modifier.size(21.dp))
						Spacer(Modifier.height(2.dp))
						Text(
							text = item.label,
							color = fg,
							fontSize = 10.5.sp,
							fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
							maxLines = 1,
						)
					}
				}
			}
		}
	}
}

@Composable
private fun HomeScreen(settings: SettingsRepository, onOpen: (Screen) -> Unit,
		onConfigure: (ConfigDialog) -> Unit) {
	val c = HyperTheme.colors
	val moduleEnabled = settings.bool(ModuleSettings.KEY_MODULE_ENABLED)
	val wxEnabled = settings.bool(ModuleSettings.KEY_ENABLED)
	val qqEnabled = settings.bool(ModuleSettings.KEY_QQ_ENABLED)
	HyperPage("WQ", "模块总览与外观", actions = { RestartSystemUiButton() }) {
		item {
			HyperCard {
				Row(
					modifier = Modifier
						.fillMaxWidth()
						.clickable { settings.setBool(ModuleSettings.KEY_MODULE_ENABLED, !moduleEnabled) }
						.padding(18.dp),
					verticalAlignment = Alignment.CenterVertically,
				) {
					HyperIconBox(
						icon = Icons.Default.Notifications,
						modifier = Modifier.size(50.dp),
						iconSize = 25.dp,
					)
					Spacer(Modifier.width(14.dp))
					Column(Modifier.weight(1f)) {
						Text("启用模块", color = c.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
						Spacer(Modifier.height(3.dp))
						Text(
							"总开关；关闭后不再增强任何应用的通知",
							color = c.textSecondary,
							fontSize = 12.sp,
							lineHeight = 16.sp,
						)
					}
					Spacer(Modifier.width(12.dp))
					HyperSwitch(
						checked = moduleEnabled,
						onCheckedChange = { settings.setBool(ModuleSettings.KEY_MODULE_ENABLED, it) },
					)
				}
			}
		}
		item {
			HyperSection("应用") {
				HyperCard {
					HyperNavRow(
						title = "微信",
						subtitle = "直接回复 · 图片预览 · 语音转文字 · Emoji 保留",
						icon = Icons.Default.Notifications,
						trailingText = if (wxEnabled) "已开启" else "已关闭",
						trailingActive = wxEnabled,
						onClick = { onOpen(Screen.WECHAT) },
					)
					HyperDivider(ROW_ICON_DIVIDER_INSET)
					HyperNavRow(
						title = "QQ",
						subtitle = "通知重建 · 直接回复 · 图片预览 · 扩展增强",
						icon = Icons.Default.Email,
						trailingText = if (qqEnabled) "已开启" else "已关闭",
						trailingActive = qqEnabled,
						onClick = { onOpen(Screen.QQ) },
					)
				}
			}
		}
		item {
			HyperSection("诊断") {
				HyperCard {
					HyperNavRow(
						title = "Hook 异常记录",
						subtitle = "查看各注入进程的 Hook 异常捕获与自动回退记录",
						icon = Icons.Default.Warning,
						onClick = { onConfigure(ConfigDialog.HOOK_FAILURES) },
					)
				}
			}
		}
		item {
			HyperSection("外观") {
				HyperCard {
					Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 12.dp)) {
						Text(
							"主题模式",
							color = c.textPrimary,
							fontSize = 15.sp,
							fontWeight = FontWeight.Medium,
						)
						Spacer(Modifier.height(10.dp))
						val themeOptions = listOf("跟随系统", "浅色", "深色")
						val themeValues = listOf("system", "light", "dark")
						val currentMode = settings.string(ModuleSettings.KEY_THEME_MODE, "system")
						HyperSegmented(
							options = themeOptions,
							selectedIndex = themeValues.indexOf(currentMode).coerceAtLeast(0),
							onSelect = { settings.setString(ModuleSettings.KEY_THEME_MODE, themeValues[it]) },
						)
					}
					HyperDivider()
					HyperToggleRow(
						title = "动态取色",
						subtitle = "Android 12+ 跟随系统壁纸配色；关闭时使用澎湃蓝",
						checked = settings.bool(ModuleSettings.KEY_DYNAMIC_COLOR),
						icon = Icons.Default.Settings,
						onCheckedChange = { settings.setBool(ModuleSettings.KEY_DYNAMIC_COLOR, it) },
					)
				}
			}
		}
		item {
			HyperCard {
				HyperNavRow(
					title = "关于与开源声明",
					subtitle = "基于 NevolutionXposed (Apache-2.0) 二次开发",
					icon = Icons.Default.Info,
					onClick = { onOpen(Screen.ABOUT) },
				)
			}
		}
	}
}

@Composable
private fun RestartAppButton(appName: String, packageName: String) {
	val context = LocalContext.current
	val c = HyperTheme.colors
	var restarting by remember { mutableStateOf(false) }
	Row(
		modifier = Modifier
			.clip(RoundedCornerShape(14.dp))
			.background(c.accentSoft)
			.clickable(enabled = !restarting) {
				if (!restarting) {
					restarting = true
					restartApp(context, packageName, appName) { restarting = false }
				}
			}
			.padding(horizontal = 12.dp, vertical = 8.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Icon(
			Icons.Default.Refresh,
			contentDescription = null,
			tint = c.accent,
			modifier = Modifier.size(16.dp),
		)
		Spacer(Modifier.width(5.dp))
		Text(
			text = if (restarting) "重启中" else "重启",
			color = c.accent,
			fontSize = 13.sp,
			fontWeight = FontWeight.SemiBold,
		)
	}
}

@Composable
private fun RestartSystemUiButton() {
	val context = LocalContext.current
	val c = HyperTheme.colors
	var restarting by remember { mutableStateOf(false) }
	Row(
		modifier = Modifier
			.clip(RoundedCornerShape(14.dp))
			.background(c.accentSoft)
			.clickable(enabled = !restarting) {
				if (!restarting) {
					restarting = true
					restartSystemUi(context) { restarting = false }
				}
			}
			.padding(horizontal = 10.dp, vertical = 8.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Icon(
			Icons.Default.Refresh,
			contentDescription = null,
			tint = c.accent,
			modifier = Modifier.size(16.dp),
		)
		Spacer(Modifier.width(4.dp))
		Text(
			text = if (restarting) "重启中" else "重启系统界面",
			color = c.accent,
			fontSize = 12.sp,
			fontWeight = FontWeight.SemiBold,
			maxLines = 1,
		)
	}
}

private fun restartSystemUi(context: Context, onDone: () -> Unit) {
	val appContext = context.applicationContext
	val mainHandler = Handler(Looper.getMainLooper())
	// SystemUI loads the module's guarded HostRestart receiver; killing its process makes the
	// platform restart the persistent SystemUI service with fresh module code and resources.
	try {
		appContext.sendBroadcast(
			Intent("io.github.imnotify.action.RESTART_HOST").setPackage("com.android.systemui"),
		)
	} catch (_: Throwable) {
	}
	Thread {
		for (candidate in RESTART_SU_PATHS) {
			if (!java.io.File(candidate).canExecute()) continue
			try {
				val process = ProcessBuilder(candidate, "-c",
					"pkill -f com.android.systemui || am force-stop com.android.systemui")
					.redirectErrorStream(true)
					.start()
				val deadline = System.nanoTime() + 1_500_000_000L
				while (process.isAlive && System.nanoTime() < deadline) {
					try {
						Thread.sleep(50L)
					} catch (interrupted: InterruptedException) {
						Thread.currentThread().interrupt()
						break
					}
				}
				if (process.isAlive) process.destroy()
				if (process.exitValue() == 0) break
			} catch (_: Throwable) {
			}
		}
		mainHandler.postDelayed({
			try {
				Toast.makeText(appContext, "正在重启系统界面", Toast.LENGTH_SHORT).show()
			} catch (_: Throwable) {
			}
			onDone()
		}, 1200L)
	}.start()
}

private fun restartApp(context: Context, packageName: String, appName: String, onDone: () -> Unit) {
	val appContext = context.applicationContext
	val launchIntent = appContext.packageManager.getLaunchIntentForPackage(packageName)
	if (launchIntent == null) {
		Toast.makeText(appContext, "未安装 $appName", Toast.LENGTH_SHORT).show()
		onDone()
		return
	}
	try {
		val activityManager = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
		activityManager?.killBackgroundProcesses(packageName)
	} catch (_: Throwable) {
	}
	val mainHandler = Handler(Looper.getMainLooper())
	// Injected module code in the host process listens for this guarded restart request.
	try {
		appContext.sendBroadcast(
			Intent("io.github.imnotify.action.RESTART_HOST").setPackage(packageName),
		)
	} catch (_: Throwable) {
	}
	Thread {
		// Prefer a real force-stop (root shell) so the host process reloads the module fresh.
		for (candidate in RESTART_SU_PATHS) {
			if (!java.io.File(candidate).canExecute()) continue
			try {
				val process = ProcessBuilder(candidate, "-c", "am force-stop $packageName")
					.redirectErrorStream(true)
					.start()
				val deadline = System.nanoTime() + 1_500_000_000L
				while (process.isAlive && System.nanoTime() < deadline) {
					try {
						Thread.sleep(50L)
					} catch (interrupted: InterruptedException) {
						Thread.currentThread().interrupt()
						break
					}
				}
				if (process.isAlive) process.destroy()
				if (process.exitValue() == 0) break
			} catch (_: Throwable) {
			}
		}
		mainHandler.postDelayed({
			try {
				launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
				appContext.startActivity(launchIntent)
				Toast.makeText(appContext, "正在重启 $appName", Toast.LENGTH_SHORT).show()
			} catch (_: Throwable) {
				Toast.makeText(appContext, "无法启动 $appName，请手动打开", Toast.LENGTH_SHORT).show()
			} finally {
				onDone()
			}
		}, 1000L)
	}.start()
}

private val RESTART_SU_PATHS = listOf(
	"/data/adb/ksu/bin/su",
	"/system/bin/su",
	"/system/xbin/su",
	"/sbin/su",
)

@Composable
private fun WeChatScreen(settings: SettingsRepository, onConfigure: (ConfigDialog) -> Unit) {
	val context = LocalContext.current
	val support = remember { com.oasisfeng.nevo.decorators.wechat.WeChatVersionSupport() }
	val build = remember { runCatching { BuildId.of(context, "com.tencent.mm") }.getOrNull() }
	val report = remember(build) { support.report(build) }
	val c = HyperTheme.colors
	val listState = rememberLazyListState()
	val scope = rememberCoroutineScope()
	val focusManager = LocalFocusManager.current
	var searchQuery by remember { mutableStateOf("") }
	var searchFocused by remember { mutableStateOf(false) }
	var highlightKey by remember { mutableStateOf<String?>(null) }
	var highlightTick by remember { mutableIntStateOf(0) }

	val jumpToEntry: (SearchEntry) -> Unit = { entry ->
		searchQuery = ""
		focusManager.clearFocus()
		searchFocused = false
		scope.launch {
			highlightKey = null
			listState.animateScrollToItem(entry.sectionIndex)
			highlightKey = entry.key
			highlightTick += 1
		}
	}

	HyperPage(
		title = "微信",
		subtitle = "通知增强与扩展功能",
		state = listState,
		frozenHeader = true,
		actions = {
			Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
				RestartAppButton("微信", "com.tencent.mm")
				RestartSystemUiButton()
			}
		},
	) {
		item {
			SupportCard(
				appName = "微信",
				report = report,
				visibleFeatures = WECHAT_VISIBLE_FEATURES,
				showCapabilities = false,
				footer = {
					WeChatFeatureSearch(
						query = searchQuery,
						onQueryChange = { searchQuery = it },
						focused = searchFocused,
						onFocusChange = { searchFocused = it },
						onJump = jumpToEntry,
					)
				},
			)
		}
		item {
			HyperSection("通知增强") {
				HyperCard {
					HyperToggleRow(
						title = "启用微信增强",
						subtitle = "关闭后跳过全部微信 Hook 安装",
						checked = settings.bool(ModuleSettings.KEY_ENABLED),
						icon = Icons.Default.Notifications,
						highlighted = highlightKey == ModuleSettings.KEY_ENABLED,
						highlightTick = highlightTick,
					) { settings.setBool(ModuleSettings.KEY_ENABLED, it) }
					HyperDivider(ROW_ICON_DIVIDER_INSET)
					HyperToggleRow(
						title = "语音转文字",
						subtitle = "自动转写语音消息并写入通知（版本画像门禁）",
						checked = settings.bool(ModuleSettings.KEY_VOICE_TRANSCRIBE),
						icon = Icons.Default.Phone,
						highlighted = highlightKey == ModuleSettings.KEY_VOICE_TRANSCRIBE,
						highlightTick = highlightTick,
					) { settings.setBool(ModuleSettings.KEY_VOICE_TRANSCRIBE, it) }
					HyperDivider(ROW_ICON_DIVIDER_INSET)
					HyperToggleRow(
						title = "保留 Unicode Emoji",
						subtitle = "阻止微信将 Emoji 转为 [表情] 文本",
						checked = settings.bool(ModuleSettings.KEY_PRESERVE_EMOJI),
						icon = Icons.Default.Face,
						highlighted = highlightKey == ModuleSettings.KEY_PRESERVE_EMOJI,
						highlightTick = highlightTick,
					) { settings.setBool(ModuleSettings.KEY_PRESERVE_EMOJI, it) }
				}
			}
		}
		item {
			HyperSection("图片预览") {
				HyperCard {
					HyperToggleRow(
						title = "通知内显示图片",
						subtitle = "收到图片消息时在通知中展示预览，并自动拉取普通压缩图（绝不请求原图）",
						checked = settings.bool(ModuleSettings.KEY_IMAGE_PREVIEW),
						icon = Icons.Default.Star,
						highlighted = highlightKey == ModuleSettings.KEY_IMAGE_PREVIEW,
						highlightTick = highlightTick,
					) { settings.setBool(ModuleSettings.KEY_IMAGE_PREVIEW, it) }
					HyperDivider(ROW_ICON_DIVIDER_INSET)
					ImageWaitControl(
						settings = settings,
						highlighted = highlightKey == SEARCH_KEY_IMAGE_WAIT,
						highlightTick = highlightTick,
					)
				}
			}
		}
		item { ToggleSection("聊天增强", WECHAT_CHAT_TOGGLES, settings, onConfigure, highlightKey, highlightTick) }
		item { ToggleSection("朋友圈与公众号", WECHAT_MOMENTS_TOGGLES, settings, onConfigure, highlightKey, highlightTick) }
		item { ToggleSection("广告与界面", WECHAT_AD_UI_TOGGLES, settings, onConfigure, highlightKey, highlightTick) }
		item { ToggleSection("系统与安全", WECHAT_SYSTEM_TOGGLES, settings, onConfigure, highlightKey, highlightTick) }
		item {
			Text(
				text = "修改配置后需重启微信与系统界面（SystemUI）进程生效。",
				color = c.textSecondary,
				fontSize = 12.sp,
				lineHeight = 17.sp,
				modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
			)
		}
	}
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun QQScreen(settings: SettingsRepository, onConfigure: (ConfigDialog) -> Unit) {
	val context = LocalContext.current
	val support = remember { QQVersionSupport() }
	val build = remember { runCatching { BuildId.of(context, "com.tencent.mobileqq") }.getOrNull() }
	val report = remember(build) { support.report(build) }
	val c = HyperTheme.colors
	val listState = rememberLazyListState()
	val scope = rememberCoroutineScope()
	val focusManager = LocalFocusManager.current
	var searchQuery by remember { mutableStateOf("") }
	var searchFocused by remember { mutableStateOf(false) }
	var highlightKey by remember { mutableStateOf<String?>(null) }
	var highlightTick by remember { mutableIntStateOf(0) }
	val bringRequesters = remember {
		QQ_SEARCH_ENTRIES.associate { it.key to BringIntoViewRequester() }
	}
	val rowBounds = remember { mutableMapOf<String, Rect>() }
	val rowModifiers = remember(bringRequesters) {
		bringRequesters.mapValues { (key, requester) ->
			Modifier
				.bringIntoViewRequester(requester)
				.onGloballyPositioned { coordinates ->
					rowBounds[key] = coordinates.boundsInRoot()
				}
		}
	}
	val density = LocalDensity.current
	val rootView = LocalView.current

	val jumpToEntry: (SearchEntry) -> Unit = { entry ->
		searchQuery = ""
		focusManager.clearFocus()
		searchFocused = false
		scope.launch {
			highlightKey = null
			listState.animateScrollToItem(entry.sectionIndex)
			yield()
			bringRequesters[entry.key]?.bringIntoView()
			yield()
			val bounds = rowBounds[entry.key]
			if (bounds != null && rootView.height > 0) {
				val safeTop = with(density) { 88.dp.toPx() }
				val safeBottom = rootView.height - with(density) { 96.dp.toPx() }
				val delta = when {
					bounds.bottom > safeBottom -> bounds.bottom - safeBottom
					bounds.top < safeTop -> bounds.top - safeTop
					else -> 0f
				}
				if (delta != 0f) {
					listState.animateScrollBy(delta)
					yield()
				}
			}
			highlightKey = entry.key
			highlightTick += 1
		}
	}

	HyperPage(
		title = "QQ",
		subtitle = "通知增强、直接回复、图片预览与界面精简",
		state = listState,
		frozenHeader = true,
		actions = {
			Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
				RestartAppButton("QQ", "com.tencent.mobileqq")
				RestartSystemUiButton()
			}
		},
	) {
		item {
			SupportCard(
				appName = "QQ",
				report = report,
				visibleFeatures = QQ_VISIBLE_FEATURES,
				footer = {
					QQFeatureSearch(
						query = searchQuery,
						onQueryChange = { searchQuery = it },
						focused = searchFocused,
						onFocusChange = { searchFocused = it },
						onJump = jumpToEntry,
					)
				},
			)
		}
		item {
			HyperSection("通知增强") {
				HyperCard {
					Text(
						text = "QQ 9.2.70 已启用通知增强、文字直接回复、通知图片预览/非原图压缩图；所有内部接口经版本画像和运行时签名校验，失败自动回退原通知。",
						color = c.textSecondary,
						fontSize = 12.sp,
						lineHeight = 17.sp,
						modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 12.dp),
					)
					HyperDivider()
					HyperToggleRow(
						title = "启用 QQ 增强",
						subtitle = "默认关闭；关闭后跳过全部 QQ Hook 安装",
						checked = settings.bool(ModuleSettings.KEY_QQ_ENABLED),
						icon = Icons.Default.Notifications,
						modifier = rowModifiers[ModuleSettings.KEY_QQ_ENABLED] ?: Modifier,
						highlighted = highlightKey == ModuleSettings.KEY_QQ_ENABLED,
						highlightTick = highlightTick,
					) { settings.setBool(ModuleSettings.KEY_QQ_ENABLED, it) }
				}
			}
		}
		item {
			HyperSection("图片预览") {
				HyperCard {
					HyperToggleRow(
						title = "通知内显示图片",
						subtitle = "自动拉取普通压缩图/缩略图，绝不请求原图；锁屏时不自动下载",
						checked = settings.bool(ModuleSettings.KEY_QQ_IMAGE_PREVIEW),
						icon = Icons.Default.Star,
						modifier = rowModifiers[ModuleSettings.KEY_QQ_IMAGE_PREVIEW] ?: Modifier,
						highlighted = highlightKey == ModuleSettings.KEY_QQ_IMAGE_PREVIEW,
						highlightTick = highlightTick,
					) { settings.setBool(ModuleSettings.KEY_QQ_IMAGE_PREVIEW, it) }
					HyperDivider(ROW_ICON_DIVIDER_INSET)
					ImageWaitControl(
						settings = settings,
						highlighted = highlightKey == SEARCH_KEY_QQ_IMAGE_WAIT,
						highlightTick = highlightTick,
						qq = true,
						modifier = rowModifiers[SEARCH_KEY_QQ_IMAGE_WAIT] ?: Modifier,
					)
				}
			}
		}
		item { ToggleSection("聊天与界面增强", QQ_ENHANCE_TOGGLES, settings, onConfigure, highlightKey, highlightTick, rowModifiers) }
		item { ToggleSection("系统与登录增强", QQ_SYSTEM_TOGGLES, settings, onConfigure, highlightKey, highlightTick, rowModifiers) }
		item { ToggleSection("高风险 · 消息操作", QQ_HIGH_RISK_TOGGLES, settings, onConfigure, highlightKey, highlightTick, rowModifiers) }
		item { ToggleSection("崩溃与诊断", QQ_DIAG_TOGGLES, settings, onConfigure, highlightKey, highlightTick, rowModifiers) }
		item {
			Text(
				text = "扩展功能仅对已适配的 QQ 版本生效；每个 Hook 独立捕获异常并自动回退原生行为。修改配置后需重启 QQ。",
				color = c.textSecondary,
				fontSize = 12.sp,
				lineHeight = 17.sp,
				modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
			)
		}
	}
}

@Composable
private fun AboutScreen(onOverlayVisible: (Boolean) -> Unit = {}) {
	val c = HyperTheme.colors
	val context = LocalContext.current
	val scope = rememberCoroutineScope()
	val mainHandler = remember { Handler(Looper.getMainLooper()) }
	val currentVersion = io.github.imnotify.app.BuildConfig.VERSION_NAME
	var checking by remember { mutableStateOf(false) }
	var updateRelease by remember { mutableStateOf<ReleaseInfo?>(null) }
	var downloading by remember { mutableStateOf(false) }
	var downloadProgress by remember { mutableIntStateOf(-1) }
	var downloadError by remember { mutableStateOf<String?>(null) }

	LaunchedEffect(updateRelease != null) { onOverlayVisible(updateRelease != null) }
	DisposableEffect(Unit) { onDispose { onOverlayVisible(false) } }
	BackHandler(enabled = updateRelease != null) {
		if (!downloading) updateRelease = null
	}

	HyperPage("关于", "版本信息与开源声明") {
		item {
			HyperCard(contentPadding = PaddingValues(16.dp)) {
				Row(verticalAlignment = Alignment.CenterVertically) {
					HyperIconBox(
						icon = Icons.Default.Info,
						modifier = Modifier.size(46.dp),
						iconSize = 24.dp,
					)
					Spacer(Modifier.width(14.dp))
					Column(Modifier.weight(1f)) {
						Text("WQ", color = c.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
						Spacer(Modifier.height(2.dp))
						Text("版本 $currentVersion", color = c.textSecondary, fontSize = 12.sp)
					}
				}
				Spacer(Modifier.height(12.dp))
				Text(
					text = "基于现代 libxposed API 102，兼容 Android 8.0+ 与 LSPosed。",
					color = c.textPrimary,
					fontSize = 13.sp,
					lineHeight = 19.sp,
				)
			}
		}
		item {
			HyperCard {
				Row(
					modifier = Modifier
						.fillMaxWidth()
						.clickable(enabled = !checking) {
							if (!checking) {
								checking = true
								scope.launch {
									val result = runCatching {
										withContext(Dispatchers.IO) { UpdateChecker.fetchLatest() }
									}
									checking = false
									result.onSuccess { release ->
										downloadProgress = -1
										downloadError = null
										downloading = false
										updateRelease = release
									}.onFailure {
										Toast.makeText(context, "检查更新失败，请检查网络后重试", Toast.LENGTH_SHORT).show()
									}
								}
							}
						}
						.padding(horizontal = 16.dp, vertical = 13.dp),
					verticalAlignment = Alignment.CenterVertically,
				) {
					Box(
						modifier = Modifier
							.size(38.dp)
							.clip(RoundedCornerShape(12.dp))
							.background(c.accentSoft),
						contentAlignment = Alignment.Center,
					) {
						Icon(
							Icons.Default.Refresh,
							contentDescription = "检查更新",
							tint = c.accent,
							modifier = Modifier.size(22.dp),
						)
					}
					Spacer(Modifier.width(12.dp))
					Column(Modifier.weight(1f)) {
						Text(
							text = if (checking) "正在检查更新…" else "检查更新",
							color = c.textPrimary,
							fontSize = 15.sp,
							fontWeight = FontWeight.Medium,
							lineHeight = 20.sp,
						)
						Spacer(Modifier.height(2.dp))
						Text(
							text = "从 GitHub Release 检查最新版本并下载 APK 安装包",
							color = c.textSecondary,
							fontSize = 12.sp,
							lineHeight = 16.sp,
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
		}
		item {
			HyperCard {
				Row(
					modifier = Modifier
						.fillMaxWidth()
						.clickable { openProjectPage(context) }
						.padding(horizontal = 16.dp, vertical = 13.dp),
					verticalAlignment = Alignment.CenterVertically,
				) {
					Box(
						modifier = Modifier
							.size(38.dp)
							.clip(RoundedCornerShape(12.dp))
							.background(c.accentSoft),
						contentAlignment = Alignment.Center,
					) {
						Icon(
							painter = painterResource(R.drawable.ic_github),
							contentDescription = "GitHub",
							tint = c.accent,
							modifier = Modifier.size(22.dp),
						)
					}
					Spacer(Modifier.width(12.dp))
					Column(Modifier.weight(1f)) {
						Text(
							text = "GitHub",
							color = c.textPrimary,
							fontSize = 15.sp,
							fontWeight = FontWeight.Medium,
							lineHeight = 20.sp,
						)
						Spacer(Modifier.height(2.dp))
						Text(
							text = "github.com/zzw0001/weiqq",
							color = c.textSecondary,
							fontSize = 12.sp,
							lineHeight = 16.sp,
							maxLines = 1,
							overflow = TextOverflow.Ellipsis,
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
		}
		item {
			HyperSection("开源声明") {
				HyperCard(contentPadding = PaddingValues(16.dp)) {
					HyperPill("GPL-3.0")
					Spacer(Modifier.height(10.dp))
					Text(
						text = "本项目整体遵循 GNU General Public License v3.0。通知核心基于 VictoriousRaptor/NevolutionXposed-fork（Apache License 2.0）及其上游 notXX/NevolutionXposed 修改，原始版权声明与许可信息保留在 NOTICE 及源文件头中。",
						color = c.textPrimary,
						fontSize = 13.sp,
						lineHeight = 20.sp,
					)
				}
			}
		}
	}

	val release = updateRelease
	if (release != null) {
		val newer = UpdateChecker.isNewer(release.version, currentVersion)
		HyperDialog(
			title = if (newer) "发现新版本 ${release.tag}" else "已是最新版本",
			onDismiss = { if (!downloading) updateRelease = null },
			content = {
				Text(
					text = "当前版本 $currentVersion · 最新版本 ${release.version}",
					color = c.textSecondary,
					fontSize = 12.sp,
					lineHeight = 17.sp,
				)
				if (release.apkSize > 0L) {
					Spacer(Modifier.height(4.dp))
					Text(
						text = "安装包：${release.apkName}（${formatFileSize(release.apkSize)}）",
						color = c.textSecondary,
						fontSize = 12.sp,
						lineHeight = 17.sp,
					)
				}
				if (newer && release.notes.isNotBlank()) {
					Spacer(Modifier.height(10.dp))
					Column(
						modifier = Modifier
							.fillMaxWidth()
							.heightIn(max = 200.dp)
							.verticalScroll(rememberScrollState()),
					) {
						Text(
							text = release.notes.trim(),
							color = c.textPrimary,
							fontSize = 13.sp,
							lineHeight = 19.sp,
						)
					}
				}
				if (downloading) {
					Spacer(Modifier.height(12.dp))
					Text(
						text = if (downloadProgress >= 0) "正在下载更新包 $downloadProgress%" else "正在下载更新包…",
						color = c.accent,
						fontSize = 12.sp,
						fontWeight = FontWeight.Medium,
					)
					Spacer(Modifier.height(6.dp))
					Box(
						modifier = Modifier
							.fillMaxWidth()
							.height(6.dp)
							.clip(RoundedCornerShape(999.dp))
							.background(c.stroke),
					) {
						val fraction = if (downloadProgress > 0) (downloadProgress / 100f).coerceIn(0f, 1f) else 0.05f
						Box(
							modifier = Modifier
								.fillMaxWidth(fraction)
								.fillMaxHeight()
								.background(c.accent),
						)
					}
				}
				if (!downloadError.isNullOrBlank()) {
					Spacer(Modifier.height(8.dp))
					Text(
						text = downloadError ?: "",
						color = Color(0xFFD32F2F),
						fontSize = 12.sp,
						lineHeight = 17.sp,
					)
				}
			},
			actions = {
				if (!downloading) {
					HyperSecondaryButton("关闭", { updateRelease = null }, Modifier.weight(1f))
				}
				if (release.apkUrl.isNotBlank()) {
					HyperPrimaryButton(
						text = if (downloading) "下载中 ${downloadProgress.coerceAtLeast(0)}%" else if (newer) "下载并安装" else "重新下载最新版",
						onClick = {
							if (!downloading) {
								downloading = true
								downloadProgress = -1
								downloadError = null
								val targetUrl = release.apkUrl
								scope.launch {
									val result = runCatching {
										withContext(Dispatchers.IO) {
											val base = context.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
											val dir = File(base, "updates")
											if (!dir.exists()) dir.mkdirs()
											val file = File(dir, UpdateChecker.safeApkName(release))
											if (!file.isFile || file.length() <= 0L
												|| (release.apkSize > 0L && file.length() != release.apkSize)) {
												UpdateChecker.downloadApk(targetUrl, file, release.apkSize) { percent ->
													mainHandler.post { downloadProgress = percent }
												}
											}
											file
										}
									}
									downloading = false
									result.onSuccess { file ->
										val error = installUpdatePackage(context, file)
										if (error != null) {
											downloadError = error
										} else {
											downloadError = null
											updateRelease = null
											Toast.makeText(context, "正在打开系统安装界面", Toast.LENGTH_SHORT).show()
										}
									}.onFailure {
										downloadProgress = -1
										downloadError = "下载失败，请检查网络后重试"
									}
								}
							}
						},
						modifier = Modifier.weight(1.2f),
					)
				}
			},
		)
	}
}

private fun installUpdatePackage(context: Context, file: File): String? {
	return try {
		if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O
			&& !context.packageManager.canRequestPackageInstalls()) {
			try {
				context.startActivity(
					Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
						android.net.Uri.parse("package:${context.packageName}"))
						.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
				)
			} catch (_: Throwable) {
			}
			"请允许本应用安装未知应用，返回后再次点击安装"
		} else {
			val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
			val intent = Intent(Intent.ACTION_VIEW)
				.setDataAndType(uri, "application/vnd.android.package-archive")
				.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
			context.startActivity(intent)
			null
		}
	} catch (_: Throwable) {
		"无法打开安装界面，请手动安装已下载的文件"
	}
}

private fun formatFileSize(bytes: Long): String {
	return when {
		bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
		bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
		else -> "$bytes B"
	}
}

private const val PROJECT_GITHUB_URL = "https://github.com/zzw0001/weiqq"

private fun openProjectPage(context: Context) {
	try {
		val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(PROJECT_GITHUB_URL))
			.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
		context.startActivity(intent)
	} catch (_: Throwable) {
		Toast.makeText(context, "无法打开浏览器", Toast.LENGTH_SHORT).show()
	}
}

@Composable
private fun ImageWaitControl(
	settings: SettingsRepository,
	highlighted: Boolean = false,
	highlightTick: Int = 0,
	qq: Boolean = false,
	modifier: Modifier = Modifier,
) {
	val c = HyperTheme.colors
	val current = if (qq) settings.qqImageWaitMillis() else settings.imageWaitMillis()
	var slider by remember(current) { mutableFloatStateOf(current / 100f) }
	val flash = rememberFlashAlpha(highlighted, highlightTick)
	Column(
		modifier = modifier
			.fillMaxWidth()
			.background(c.accent.copy(alpha = 0.20f * flash))
			.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 14.dp),
	) {
		Row(verticalAlignment = Alignment.CenterVertically) {
			Text(
				"等待普通压缩图超时",
				color = c.textPrimary,
				fontSize = 15.sp,
				fontWeight = FontWeight.Medium,
				modifier = Modifier.weight(1f),
			)
			HyperPill("${(slider * 100).roundToInt()} ms")
		}
		Spacer(Modifier.height(4.dp))
		Slider(
			value = slider,
			onValueChange = { slider = it },
			onValueChangeFinished = {
				val value = (slider * 100).roundToInt()
				if (qq) settings.setQqImageWaitMillis(value) else settings.setImageWaitMillis(value)
			},
			valueRange = (ImagePolicy.MIN_WAIT_MS / 100f)..(ImagePolicy.MAX_WAIT_MS / 100f),
			colors = SliderDefaults.colors(
				thumbColor = c.accent,
				activeTrackColor = c.accent,
				inactiveTrackColor = c.stroke,
				activeTickColor = Color.Transparent,
				inactiveTickColor = Color.Transparent,
			),
		)
		Text(
			text = "默认 1500ms，范围 100–30000ms。超时后使用当前最佳可用图；没有可用图则保持原通知。",
			color = c.textSecondary,
			fontSize = 12.sp,
			lineHeight = 17.sp,
		)
	}
}

private val WECHAT_VISIBLE_FEATURES = setOf(
	Feature.NOTIFICATION_ENHANCEMENT,
	Feature.DIRECT_REPLY,
	Feature.IMAGE_PREVIEW,
	Feature.NORMAL_IMAGE_FETCH,
	Feature.EMOJI_PRESERVE,
	Feature.VOICE_TRANSCRIPTION,
)

private val QQ_VISIBLE_FEATURES = setOf(
	Feature.NOTIFICATION_ENHANCEMENT,
	Feature.DIRECT_REPLY,
	Feature.IMAGE_PREVIEW,
	Feature.NORMAL_IMAGE_FETCH,
)

private val WECHAT_CHAT_TOGGLES = listOf(
	FeatureToggle(ModuleSettings.KEY_WX_AUTO_ORIGINAL, "自动勾选原图", "发送图片/视频时自动勾选「原图」选项", Icons.Default.CheckCircle),
	FeatureToggle(ModuleSettings.KEY_WX_CHAT_VOICE_TO_TEXT, "聊天语音自动转文本", "聊天界面内收到的语音消息自动转成文字", Icons.Default.Phone),
	FeatureToggle(ModuleSettings.KEY_WX_UNLIMITED_IMAGE, "去除发送图片限制", "解除微信发送图片时的数量、大小限制", Icons.Default.AddCircle),
	FeatureToggle(ModuleSettings.KEY_WX_SWIPE_QUOTE, "消息左滑引用", "在聊天消息上左滑快速引用该消息", Icons.AutoMirrored.Filled.Send),
	FeatureToggle(ModuleSettings.KEY_WX_ANTI_REVOKE, "消息防撤回", "对方撤回消息后仍保留消息内容并提示", Icons.Default.Warning, highRisk = true),
	FeatureToggle(ModuleSettings.KEY_WX_DOWNLOAD_REDIRECT, "文件下载重定向", "重定向微信文件下载目录到指定位置", Icons.Default.Share, dialog = ConfigDialog.DOWNLOAD_REDIRECT),
)

private val WECHAT_MOMENTS_TOGGLES = listOf(
	FeatureToggle(ModuleSettings.KEY_WX_MOMENTS_BLOCK_ADS, "拦截朋友圈广告", "隐藏朋友圈信息流中的广告内容", Icons.Default.Star),
	FeatureToggle(ModuleSettings.KEY_WX_MOMENTS_BLOCK_PLAY, "拦截朋友圈播放", "拦截朋友圈视频的自动播放", Icons.Default.PlayArrow),
	FeatureToggle(ModuleSettings.KEY_WX_MOMENTS_PREVENT_DELETE, "朋友圈防删除", "朋友圈内容被删除后仍可在本地查看", Icons.Default.Lock),
	FeatureToggle(ModuleSettings.KEY_WX_BLOCK_MP_ADS, "去除公众号文章广告", "清理公众号文章页面内的广告与推广", Icons.Default.Email),
)

private val WECHAT_AD_UI_TOGGLES = listOf(
	FeatureToggle(ModuleSettings.KEY_WX_BLOCK_GLOBAL_ADS, "禁止全局广告", "在微信内屏蔽全局广告请求与展示", Icons.Default.Lock),
	FeatureToggle(ModuleSettings.KEY_WX_BLOCK_SPLASH_ADS, "禁止开屏广告", "跳过微信启动开屏广告", Icons.Default.PlayArrow),
	FeatureToggle(ModuleSettings.KEY_WX_SLIM_ME_PAGE, "精简「我」页面", "隐藏「我」页面中不需要的冗余入口", Icons.Default.Person, dialog = ConfigDialog.SLIM_ME),
)

private val WECHAT_SYSTEM_TOGGLES = listOf(
	FeatureToggle(ModuleSettings.KEY_WX_DISABLE_HOT_UPDATE, "禁用热更新", "阻止微信拉取或启用热更新补丁", Icons.Default.Refresh),
	FeatureToggle(ModuleSettings.KEY_WX_BLOCK_AUTO_BRIGHTNESS, "阻止自动调亮屏幕", "禁止微信自动提高屏幕亮度", Icons.Default.Settings),
)

private val SLIM_ME_OPTIONS = listOf(
	FeatureToggle(ModuleSettings.KEY_WX_SLIM_ME_FAVORITES, "隐藏「收藏」", "隐藏「我」页面中的收藏入口", Icons.Default.Star),
	FeatureToggle(ModuleSettings.KEY_WX_SLIM_ME_MOMENTS, "隐藏「朋友圈」", "隐藏「我」页面中的朋友圈入口", Icons.Default.Favorite),
	FeatureToggle(ModuleSettings.KEY_WX_SLIM_ME_FINDER, "隐藏「作品」", "也叫视频号、视频号和公众号", Icons.Default.PlayArrow),
	FeatureToggle(ModuleSettings.KEY_WX_SLIM_ME_CARDS, "隐藏「小店与卡包」", "也叫订单与卡包、卡包", Icons.Default.ShoppingCart),
	FeatureToggle(ModuleSettings.KEY_WX_SLIM_ME_EMOJI, "隐藏「表情」", "隐藏「我」页面中的表情入口", Icons.Default.Face),
)

private val QQ_ENHANCE_TOGGLES = listOf(
	FeatureToggle(ModuleSettings.KEY_QQ_ENHANCE_HIDE_QQ_SHOW, "屏蔽 QQ 秀", "隐藏消息界面标题栏的超级 QQ 秀图标", Icons.Default.Favorite),
	FeatureToggle(ModuleSettings.KEY_QQ_ENHANCE_BLOCK_AI_EGG_ANIMATION, "屏蔽游戏动画", "屏蔽特定文本消息触发的游戏相关弹出动画（AIO 彩蛋）", Icons.Default.PlayArrow),
	FeatureToggle(ModuleSettings.KEY_QQ_ENHANCE_DISABLE_RIGHT_DRAWER, "禁用聊天右侧抽屉", "屏蔽聊天界面右滑拉起的右侧抽屉，不钳制全局触摸事件", Icons.Default.Lock),
	FeatureToggle(ModuleSettings.KEY_QQ_ENHANCE_SLIM_SIDEBAR, "精简侧边栏", "隐藏左侧边栏中不需要的入口", Icons.Default.Person, dialog = ConfigDialog.QQ_SLIM_SIDEBAR),
	FeatureToggle(ModuleSettings.KEY_QQ_ENHANCE_AUTO_ORIGINAL, "自动勾选原图", "聊天相册半屏面板与全屏相册自动勾选「原图」", Icons.Default.CheckCircle),
	FeatureToggle(ModuleSettings.KEY_QQ_ENHANCE_DOWNLOAD_REDIRECT, "下载重定向", "将接收的 QQ 文件重定向保存到指定目录", Icons.Default.Share, dialog = ConfigDialog.QQ_DOWNLOAD_REDIRECT),
	FeatureToggle(ModuleSettings.KEY_QQ_ENHANCE_CHAT_VOICE_TO_TEXT, "聊天语音自动转文本", "聊天界面收到语音消息时自动触发原生转写（仅聊天内）", Icons.Default.Phone),
)

private val QQ_SYSTEM_TOGGLES = listOf(
	FeatureToggle(ModuleSettings.KEY_QQ_ENHANCE_DISABLE_HOT_UPDATE, "屏蔽热更新", "阻止 QQ 拉取/应用 RFix 热补丁，并清除已暂存的补丁配置", Icons.Default.Refresh),
	FeatureToggle(ModuleSettings.KEY_QQ_ENHANCE_SKIP_QR_LOGIN_WAIT, "跳过扫码等待", "扫码登录确认时跳过倒计时等待", Icons.Default.CheckCircle),
	FeatureToggle(ModuleSettings.KEY_QQ_ENHANCE_REMOVE_QR_LOGIN_CHECK, "解除扫码限制", "移除相册扫码登录的风险检查限制", Icons.Default.Lock, highRisk = true),
)

private val QQ_HIGH_RISK_TOGGLES = listOf(
	FeatureToggle(ModuleSettings.KEY_QQ_ENHANCE_MULTI_SELECT_RECALL, "消息多选撤回", "多选消息后一键撤回所选消息；可能受账号权限或服务端限制", Icons.Default.Lock, highRisk = true),
	FeatureToggle(ModuleSettings.KEY_QQ_ENHANCE_ANTI_REVOKE, "消息防撤回", "拦截对方的撤回推送，保留本地原消息并标注“阻止撤回”", Icons.Default.Warning, highRisk = true),
	FeatureToggle(ModuleSettings.KEY_QQ_ENHANCE_FLASH_PIC, "闪照破解", "将收到的闪照按普通图片显示并标注“闪照”", Icons.Default.Favorite, highRisk = true),
)

private val QQ_DIAG_TOGGLES = listOf(
	FeatureToggle(ModuleSettings.KEY_QQ_ENHANCE_DISABLE_CRASH_REPORT, "屏蔽 QQ 崩溃日志上报", "拦截 QQCrashReportManager 的崩溃上报入口，避免日志携带模块信息", Icons.Default.Warning),
)

private val QQ_SLIM_SIDEBAR_OPTIONS = listOf(
	FeatureToggle(ModuleSettings.KEY_QQ_ENHANCE_SLIM_ALBUM, "隐藏「相册」", "隐藏侧边栏中的相册入口", Icons.Default.Star),
	FeatureToggle(ModuleSettings.KEY_QQ_ENHANCE_SLIM_FAVORITE, "隐藏「收藏」", "隐藏侧边栏中的收藏入口", Icons.Default.Favorite),
	FeatureToggle(ModuleSettings.KEY_QQ_ENHANCE_SLIM_DOCUMENT, "隐藏「文件」", "隐藏侧边栏中的文件入口", Icons.Default.Email),
	FeatureToggle(ModuleSettings.KEY_QQ_ENHANCE_SLIM_WALLET, "隐藏「钱包」", "隐藏侧边栏中的钱包入口", Icons.Default.ShoppingCart),
	FeatureToggle(ModuleSettings.KEY_QQ_ENHANCE_SLIM_VIP_IDENTITY, "隐藏「会员中心」", "隐藏侧边栏中的会员中心入口", Icons.Default.Star),
	FeatureToggle(ModuleSettings.KEY_QQ_ENHANCE_SLIM_DECORATION, "隐藏「个性装扮」", "隐藏侧边栏中的个性装扮入口", Icons.Default.Face),
	FeatureToggle(ModuleSettings.KEY_QQ_ENHANCE_SLIM_VIP_CARD, "隐藏「免流量」", "隐藏侧边栏中的免流量卡片及其分隔线", Icons.Default.Settings),
)

@Composable
private fun SupportCard(
	appName: String,
	report: SupportReport,
	visibleFeatures: Set<Feature>? = null,
	showCapabilities: Boolean = true,
	footer: (@Composable () -> Unit)? = null,
) {
	val c = HyperTheme.colors
	val capabilities = if (visibleFeatures == null) report.capabilities()
	else report.capabilities().filterKeys { it in visibleFeatures }
	HyperCard {
		Column(Modifier.padding(16.dp)) {
			Row(verticalAlignment = Alignment.CenterVertically) {
				HyperIconBox(icon = Icons.Default.CheckCircle)
				Spacer(Modifier.width(12.dp))
				Column(Modifier.weight(1f)) {
					Text(
						"$appName 版本支持",
						color = c.textPrimary,
						fontSize = 15.sp,
						fontWeight = FontWeight.Medium,
					)
					Spacer(Modifier.height(2.dp))
					Text(
						report.build?.let { "已安装版本：${it.versionName} (${it.versionCode})" }
							?: "未检测到已安装的 $appName",
						color = c.textSecondary,
						fontSize = 12.sp,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis,
					)
				}
				Spacer(Modifier.width(8.dp))
				CapabilityBadge(if (report.supportedBuild) "精确适配" else if (report.build != null) "通用降级" else "未安装")
			}
			if (footer != null) {
				Spacer(Modifier.height(12.dp))
				HyperDivider()
				Spacer(Modifier.height(12.dp))
				footer()
			} else if (showCapabilities && capabilities.isNotEmpty()) {
				Spacer(Modifier.height(12.dp))
				HyperDivider()
				Spacer(Modifier.height(4.dp))
				capabilities.forEach { (feature, capability) ->
					Row(
						Modifier
							.fillMaxWidth()
							.padding(vertical = 5.dp),
						verticalAlignment = Alignment.CenterVertically,
					) {
						Text(
							featureLabel(feature),
							color = c.textPrimary,
							fontSize = 13.sp,
							modifier = Modifier.weight(1f),
						)
						CapabilityBadge(capabilityLabel(capability), tone = when (capability) {
							Capability.EXACT -> c.accent
							Capability.EXPERIMENTAL -> c.warning
							Capability.GENERIC_ONLY -> c.textSecondary
							Capability.UNSUPPORTED -> c.textSecondary.copy(alpha = 0.7f)
						})
					}
				}
			}
		}
	}
}

@Composable
private fun CapabilityBadge(text: String, tone: Color = HyperTheme.colors.accent) {
	HyperPill(text = text, tone = tone, background = tone.copy(alpha = 0.12f))
}

private fun featureLabel(feature: Feature): String = when (feature) {
	Feature.NOTIFICATION_ENHANCEMENT -> "通知重建"
	Feature.DIRECT_REPLY -> "直接回复"
	Feature.QUICK_REPLY -> "快捷回复"
	Feature.IMAGE_PREVIEW -> "图片预览"
	Feature.NORMAL_IMAGE_FETCH -> "普通压缩图"
	Feature.MARKDOWN -> "Markdown"
	Feature.EMOJI_PRESERVE -> "Emoji 保留"
	Feature.VOICE_TRANSCRIPTION -> "语音转文字"
	Feature.READ_EVENTS -> "原生已读"
	Feature.RECALL -> "撤回联动"
	Feature.SWIPE_TO_READ -> "划除已读"
}

private fun capabilityLabel(capability: Capability): String = when (capability) {
	Capability.EXACT -> "已适配"
	Capability.EXPERIMENTAL -> "实验性"
	Capability.GENERIC_ONLY -> "通用降级"
	Capability.UNSUPPORTED -> "未适配"
}

@Composable
private fun DownloadRedirectDialog(settings: SettingsRepository, onDismiss: () -> Unit) {
	val c = HyperTheme.colors
	var path by remember {
		mutableStateOf(settings.string(ModuleSettings.KEY_WX_DOWNLOAD_REDIRECT_DIR, ""))
	}
	HyperDialog(
		title = "文件下载重定向",
		onDismiss = onDismiss,
		content = {
			HyperTextField(
				value = path,
				onValueChange = { path = it },
				label = "保存目录",
				placeholder = "/storage/emulated/0/Download/WeiXin",
			)
			Spacer(Modifier.height(10.dp))
			Text(
				"留空使用默认目录 /storage/emulated/0/Download/WeiXin；仅对新下载的聊天文件生效。修改后需重启微信。",
				color = c.textSecondary,
				fontSize = 12.sp,
				lineHeight = 17.sp,
			)
		},
		actions = {
			HyperSecondaryButton("恢复默认", { path = "" }, Modifier.weight(1f))
			HyperSecondaryButton("取消", onDismiss, Modifier.weight(1f))
			HyperPrimaryButton("保存", {
				settings.setString(ModuleSettings.KEY_WX_DOWNLOAD_REDIRECT_DIR, path.trim())
				onDismiss()
			}, Modifier.weight(1.15f))
		},
	)
}

@Composable
private fun QQDownloadRedirectDialog(settings: SettingsRepository, onDismiss: () -> Unit) {
	val c = HyperTheme.colors
	var path by remember {
		mutableStateOf(settings.string(ModuleSettings.KEY_QQ_DOWNLOAD_REDIRECT_DIR, ""))
	}
	HyperDialog(
		title = "QQ 文件下载重定向",
		onDismiss = onDismiss,
		content = {
			HyperTextField(
				value = path,
				onValueChange = { path = it },
				label = "保存目录",
				placeholder = "/storage/emulated/0/Download/QQ",
			)
			Spacer(Modifier.height(10.dp))
			Text(
				"留空使用默认目录 /storage/emulated/0/Download/QQ；仅对新下载的聊天文件生效。目录不可写时自动回退默认路径，修改后需重启 QQ。",
				color = c.textSecondary,
				fontSize = 12.sp,
				lineHeight = 17.sp,
			)
		},
		actions = {
			HyperSecondaryButton("恢复默认", { path = "" }, Modifier.weight(1f))
			HyperSecondaryButton("取消", onDismiss, Modifier.weight(1f))
			HyperPrimaryButton("保存", {
				settings.setString(ModuleSettings.KEY_QQ_DOWNLOAD_REDIRECT_DIR, path.trim())
				onDismiss()
			}, Modifier.weight(1.15f))
		},
	)
}

@Composable
private fun SlimMeConfigDialog(settings: SettingsRepository, onDismiss: () -> Unit) {
	val c = HyperTheme.colors
	var flags by remember {
		mutableStateOf(SLIM_ME_OPTIONS.associate { it.key to settings.bool(it.key) })
	}
	HyperDialog(
		title = "精简「我」页面",
		onDismiss = onDismiss,
		content = {
			Text(
				"隐藏底栏「我」页面中不需要的入口",
				color = c.textSecondary,
				fontSize = 12.sp,
				modifier = Modifier.padding(bottom = 6.dp),
			)
			SLIM_ME_OPTIONS.forEachIndexed { index, toggle ->
				if (index > 0) HyperDivider(50.dp)
				val checked = flags[toggle.key] ?: false
				HyperToggleRow(
					title = toggle.title,
					subtitle = toggle.subtitle,
					checked = checked,
					icon = toggle.icon,
					rowPadding = PaddingValues(vertical = 10.dp),
					onCheckedChange = { flags = flags + (toggle.key to it) },
				)
			}
		},
		actions = {
			HyperSecondaryButton("取消", onDismiss, Modifier.weight(1f))
			HyperPrimaryButton("保存", {
				SLIM_ME_OPTIONS.forEach { settings.setBool(it.key, flags[it.key] ?: false) }
				onDismiss()
			}, Modifier.weight(1.2f))
		},
	)
}

@Composable
private fun QQSlimSidebarConfigDialog(settings: SettingsRepository, onDismiss: () -> Unit) {
	val c = HyperTheme.colors
	var flags by remember {
		mutableStateOf(QQ_SLIM_SIDEBAR_OPTIONS.associate { it.key to settings.bool(it.key) })
	}
	HyperDialog(
		title = "精简 QQ 侧边栏",
		onDismiss = onDismiss,
		content = {
			Text(
				"隐藏 QQ 左侧边栏中不需要的入口",
				color = c.textSecondary,
				fontSize = 12.sp,
				modifier = Modifier.padding(bottom = 6.dp),
			)
			QQ_SLIM_SIDEBAR_OPTIONS.forEachIndexed { index, toggle ->
				if (index > 0) HyperDivider(50.dp)
				val checked = flags[toggle.key] ?: false
				HyperToggleRow(
					title = toggle.title,
					subtitle = toggle.subtitle,
					checked = checked,
					icon = toggle.icon,
					rowPadding = PaddingValues(vertical = 10.dp),
					onCheckedChange = { flags = flags + (toggle.key to it) },
				)
			}
		},
		actions = {
			HyperSecondaryButton("取消", onDismiss, Modifier.weight(1f))
			HyperPrimaryButton("保存", {
				QQ_SLIM_SIDEBAR_OPTIONS.forEach { settings.setBool(it.key, flags[it.key] ?: false) }
				onDismiss()
			}, Modifier.weight(1.2f))
		},
	)
}

@Composable
private fun HookFailuresDialog(settings: SettingsRepository, onDismiss: () -> Unit) {
	val c = HyperTheme.colors
	var refreshTick by remember { mutableIntStateOf(0) }
	val records = remember(refreshTick) { settings.bridge.hookFailures() }
	HyperDialog(
		title = "Hook 异常记录",
		onDismiss = onDismiss,
		content = {
			Text(
				"仅记录 Hook 标识、异常类型与栈顶位置，不包含消息正文、文件路径或转写原文；仅保存在本机，最多保留 30 条。",
				color = c.textSecondary,
				fontSize = 12.sp,
				lineHeight = 17.sp,
			)
			Spacer(Modifier.height(10.dp))
			Column(
				Modifier
					.fillMaxWidth()
					.heightIn(max = 280.dp)
					.verticalScroll(rememberScrollState()),
			) {
				if (records.isEmpty()) {
					Text(
						"暂无 Hook 异常记录",
						color = c.textSecondary,
						fontSize = 13.sp,
						modifier = Modifier.padding(vertical = 8.dp),
					)
				} else {
					records.asReversed().forEachIndexed { index, failure ->
						if (index > 0) HyperDivider()
						Column(Modifier.fillMaxWidth().padding(vertical = 9.dp)) {
							Row(
								modifier = Modifier.fillMaxWidth(),
								verticalAlignment = Alignment.CenterVertically,
							) {
								Text(
									text = "${failure.pluginId} · ${failure.hook}",
									color = c.textPrimary,
									fontSize = 13.sp,
									fontWeight = FontWeight.Medium,
									maxLines = 2,
									overflow = TextOverflow.Ellipsis,
									modifier = Modifier.weight(1f),
								)
								Spacer(Modifier.width(6.dp))
								HyperPill(text = "×${failure.count}", tone = c.warning)
							}
							Spacer(Modifier.height(3.dp))
							Text(
								"${failure.errorType.substringAfterLast('.')} · ${formatHookFailureTime(failure.timestampMillis)}",
								color = c.textSecondary,
								fontSize = 11.5.sp,
							)
							Spacer(Modifier.height(2.dp))
							Text(
								failure.frame,
								color = c.textSecondary.copy(alpha = 0.85f),
								fontSize = 10.5.sp,
								lineHeight = 14.sp,
								maxLines = 2,
								overflow = TextOverflow.Ellipsis,
							)
						}
					}
				}
			}
		},
		actions = {
			HyperSecondaryButton("刷新", { refreshTick++ }, Modifier.weight(1f))
			HyperSecondaryButton("清空", {
				settings.bridge.clearHookFailures()
				refreshTick++
			}, Modifier.weight(1f))
			HyperPrimaryButton("关闭", onDismiss, Modifier.weight(1f))
		},
	)
}

private fun formatHookFailureTime(timestampMillis: Long): String {
	return try {
		SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()).format(Date(timestampMillis))
	} catch (_: Throwable) {
		"-"
	}
}

@Composable
private fun ToggleSection(
	title: String,
	toggles: List<FeatureToggle>,
	settings: SettingsRepository,
	onConfigure: (ConfigDialog) -> Unit,
	highlightKey: String? = null,
	highlightTick: Int = 0,
	rowModifiers: Map<String, Modifier> = emptyMap(),
) {
	HyperSection(title) {
		HyperCard {
			toggles.forEachIndexed { index, toggle ->
				if (index > 0) HyperDivider(ROW_ICON_DIVIDER_INSET)
				HyperToggleRow(
					title = toggle.title,
					subtitle = toggle.subtitle,
					checked = settings.bool(toggle.key),
					icon = toggle.icon,
					highRisk = toggle.highRisk,
					actionLabel = if (toggle.dialog != null) "配置" else null,
					onAction = toggle.dialog?.let { dialog -> { onConfigure(dialog) } },
					modifier = rowModifiers[toggle.key] ?: Modifier,
					highlighted = highlightKey == toggle.key,
					highlightTick = highlightTick,
				) {
					settings.setBool(toggle.key, it)
				}
			}
		}
	}
}

// ----- WeChat / QQ feature search (fuzzy match + suggestion jump) -----

private const val SEARCH_KEY_IMAGE_WAIT = "wechat_image_wait"
private const val SEARCH_KEY_QQ_IMAGE_WAIT = "qq_image_wait"

private data class SearchEntry(
	val key: String,
	val title: String,
	val subtitle: String,
	val section: String,
	val sectionIndex: Int,
	val icon: ImageVector,
	val keywords: String = "",
)

private fun keywordsFor(key: String): String = when (key) {
	ModuleSettings.KEY_ENABLED -> "微信 增强 总开关 启用 weixin wechat enable"
	ModuleSettings.KEY_VOICE_TRANSCRIBE -> "语音 转文字 转写 yuyin zhuanwenzi voice transcribe"
	ModuleSettings.KEY_PRESERVE_EMOJI -> "emoji 表情 保留 unicode biaoqing"
	ModuleSettings.KEY_IMAGE_PREVIEW -> "图片 预览 通知 压缩图 tupian yulan image preview"
	ModuleSettings.KEY_WX_AUTO_ORIGINAL -> "原图 高清 自动 勾选 图片 视频 yuantu original"
	ModuleSettings.KEY_WX_CHAT_VOICE_TO_TEXT -> "语音 转文字 聊天 自动 转写 yuyin zhuanwenzi voice to text"
	ModuleSettings.KEY_WX_UNLIMITED_IMAGE -> "图片 限制 数量 大小 发送 相册 tupian xianzhi unlimited"
	ModuleSettings.KEY_WX_SWIPE_QUOTE -> "左滑 引用 消息 回复 zuohua yinyong quote"
	ModuleSettings.KEY_WX_ANTI_REVOKE -> "防撤回 撤回 消息 保留 fangchehui chehui revoke recall"
	ModuleSettings.KEY_WX_DOWNLOAD_REDIRECT -> "文件 下载 重定向 目录 路径 wenjian xiazai redirect download"
	ModuleSettings.KEY_WX_MOMENTS_BLOCK_ADS -> "朋友圈 广告 拦截 隐藏 推广 pengyouquan guanggao moments ads"
	ModuleSettings.KEY_WX_MOMENTS_BLOCK_PLAY -> "朋友圈 视频 自动播放 拦截 播放 pengyouquan shipin zidong bofang"
	ModuleSettings.KEY_WX_MOMENTS_PREVENT_DELETE -> "朋友圈 防删除 删除 保留 pengyouquan shanchu"
	ModuleSettings.KEY_WX_BLOCK_MP_ADS -> "公众号 文章 广告 去除 清理 gongzhonghao wenzhang guanggao"
	ModuleSettings.KEY_WX_BLOCK_GLOBAL_ADS -> "全局 广告 禁止 屏蔽 小程序 quanju guanggao"
	ModuleSettings.KEY_WX_BLOCK_SPLASH_ADS -> "开屏 广告 启动 跳过 kaiping guanggao splash"
	ModuleSettings.KEY_WX_SLIM_ME_PAGE -> "精简 我 页面 隐藏 入口 jingjian woye"
	ModuleSettings.KEY_WX_DISABLE_HOT_UPDATE -> "热更新 禁用 补丁 更新 regengxin tinker"
	ModuleSettings.KEY_WX_BLOCK_AUTO_BRIGHTNESS -> "亮度 自动 调亮 屏幕 阻止 liangdu pingmu"
	SEARCH_KEY_IMAGE_WAIT -> "压缩图 超时 等待 图片 时间 yasuo tu timeout"
	ModuleSettings.KEY_QQ_ENABLED -> "qq 增强 总开关 启用 qq enable"
	ModuleSettings.KEY_QQ_IMAGE_PREVIEW -> "qq 图片 预览 通知 压缩图 缩略图 tupian yulan image preview"
	ModuleSettings.KEY_QQ_ENHANCE_HIDE_QQ_SHOW -> "qq秀 屏蔽 隐藏 标题栏 qq show"
	ModuleSettings.KEY_QQ_ENHANCE_BLOCK_AI_EGG_ANIMATION -> "游戏 动画 屏蔽 彩蛋 文本 youxi donghua"
	ModuleSettings.KEY_QQ_ENHANCE_DISABLE_RIGHT_DRAWER -> "右侧 抽屉 禁用 右滑 youce chouti"
	ModuleSettings.KEY_QQ_ENHANCE_SLIM_SIDEBAR -> "侧边栏 精简 隐藏 cebianlan jingjian"
	ModuleSettings.KEY_QQ_ENHANCE_AUTO_ORIGINAL -> "原图 高清 自动 勾选 相册 yuantu original"
	ModuleSettings.KEY_QQ_ENHANCE_DOWNLOAD_REDIRECT -> "下载 重定向 文件 目录 路径 xiazai wenjian"
	ModuleSettings.KEY_QQ_ENHANCE_CHAT_VOICE_TO_TEXT -> "语音 转文字 聊天 自动 转写 yuyin zhuanwenzi voice to text"
	ModuleSettings.KEY_QQ_ENHANCE_DISABLE_HOT_UPDATE -> "热更新 屏蔽 补丁 禁用 regengxin"
	ModuleSettings.KEY_QQ_ENHANCE_SKIP_QR_LOGIN_WAIT -> "扫码 登录 跳过 等待 倒计时 saoma denglu"
	ModuleSettings.KEY_QQ_ENHANCE_REMOVE_QR_LOGIN_CHECK -> "扫码 登录 解除 限制 风险 saoma xianzhi"
	ModuleSettings.KEY_QQ_ENHANCE_MULTI_SELECT_RECALL -> "多选 撤回 消息 duoxuan chehui recall"
	ModuleSettings.KEY_QQ_ENHANCE_ANTI_REVOKE -> "防撤回 撤回 消息 阻止 fangchehui chehui revoke recall"
	ModuleSettings.KEY_QQ_ENHANCE_FLASH_PIC -> "闪照 破解 图片 shanzhao tupian"
	ModuleSettings.KEY_QQ_ENHANCE_DISABLE_CRASH_REPORT -> "崩溃 日志 上报 屏蔽 拦截 bengkui crash"
	SEARCH_KEY_QQ_IMAGE_WAIT -> "压缩图 超时 等待 图片 时间 yasuo tu timeout"
	else -> ""
}

private val WECHAT_SEARCH_ENTRIES: List<SearchEntry> = listOf(
	SearchEntry(ModuleSettings.KEY_ENABLED, "启用微信增强", "关闭后跳过全部微信 Hook 安装", "通知增强", 1, Icons.Default.Notifications, keywordsFor(ModuleSettings.KEY_ENABLED)),
	SearchEntry(ModuleSettings.KEY_VOICE_TRANSCRIBE, "语音转文字", "自动转写语音消息并写入通知（版本画像门禁）", "通知增强", 1, Icons.Default.Phone, keywordsFor(ModuleSettings.KEY_VOICE_TRANSCRIBE)),
	SearchEntry(ModuleSettings.KEY_PRESERVE_EMOJI, "保留 Unicode Emoji", "阻止微信将 Emoji 转为 [表情] 文本", "通知增强", 1, Icons.Default.Face, keywordsFor(ModuleSettings.KEY_PRESERVE_EMOJI)),
	SearchEntry(ModuleSettings.KEY_IMAGE_PREVIEW, "通知内显示图片", "收到图片消息时在通知中展示预览，并自动拉取普通压缩图", "图片预览", 2, Icons.Default.Star, keywordsFor(ModuleSettings.KEY_IMAGE_PREVIEW)),
	SearchEntry(SEARCH_KEY_IMAGE_WAIT, "等待普通压缩图超时", "默认 1500ms，范围 100–30000ms", "图片预览", 2, Icons.Default.Settings, keywordsFor(SEARCH_KEY_IMAGE_WAIT)),
) + WECHAT_CHAT_TOGGLES.map {
	SearchEntry(it.key, it.title, it.subtitle, "聊天增强", 3, it.icon, keywordsFor(it.key))
} + WECHAT_MOMENTS_TOGGLES.map {
	SearchEntry(it.key, it.title, it.subtitle, "朋友圈与公众号", 4, it.icon, keywordsFor(it.key))
} + WECHAT_AD_UI_TOGGLES.map {
	SearchEntry(it.key, it.title, it.subtitle, "广告与界面", 5, it.icon, keywordsFor(it.key))
} + WECHAT_SYSTEM_TOGGLES.map {
	SearchEntry(it.key, it.title, it.subtitle, "系统与安全", 6, it.icon, keywordsFor(it.key))
}

private val WECHAT_QUICK_SUGGESTIONS: List<SearchEntry> = listOf(
	ModuleSettings.KEY_WX_ANTI_REVOKE,
	ModuleSettings.KEY_WX_AUTO_ORIGINAL,
	ModuleSettings.KEY_WX_BLOCK_SPLASH_ADS,
	ModuleSettings.KEY_WX_DOWNLOAD_REDIRECT,
).mapNotNull { key -> WECHAT_SEARCH_ENTRIES.firstOrNull { it.key == key } }

private val QQ_SEARCH_ENTRIES: List<SearchEntry> = listOf(
	SearchEntry(ModuleSettings.KEY_QQ_ENABLED, "启用 QQ 增强", "关闭后跳过全部 QQ Hook 安装", "通知增强", 1, Icons.Default.Notifications, keywordsFor(ModuleSettings.KEY_QQ_ENABLED)),
	SearchEntry(ModuleSettings.KEY_QQ_IMAGE_PREVIEW, "通知内显示图片", "自动拉取普通压缩图/缩略图，绝不请求原图；锁屏时不自动下载", "图片预览", 2, Icons.Default.Star, keywordsFor(ModuleSettings.KEY_QQ_IMAGE_PREVIEW)),
	SearchEntry(SEARCH_KEY_QQ_IMAGE_WAIT, "等待普通压缩图超时", "默认 1500ms，范围 100–30000ms", "图片预览", 2, Icons.Default.Settings, keywordsFor(SEARCH_KEY_QQ_IMAGE_WAIT)),
) + QQ_ENHANCE_TOGGLES.map {
	SearchEntry(it.key, it.title, it.subtitle, "聊天与界面增强", 3, it.icon, keywordsFor(it.key))
} + QQ_SYSTEM_TOGGLES.map {
	SearchEntry(it.key, it.title, it.subtitle, "系统与登录增强", 4, it.icon, keywordsFor(it.key))
} + QQ_HIGH_RISK_TOGGLES.map {
	SearchEntry(it.key, it.title, it.subtitle, "高风险 · 消息操作", 5, it.icon, keywordsFor(it.key))
} + QQ_DIAG_TOGGLES.map {
	SearchEntry(it.key, it.title, it.subtitle, "崩溃与诊断", 6, it.icon, keywordsFor(it.key))
}

private val QQ_QUICK_SUGGESTIONS: List<SearchEntry> = listOf(
	ModuleSettings.KEY_QQ_ENHANCE_ANTI_REVOKE,
	ModuleSettings.KEY_QQ_ENHANCE_FLASH_PIC,
	ModuleSettings.KEY_QQ_ENHANCE_AUTO_ORIGINAL,
	ModuleSettings.KEY_QQ_ENHANCE_DOWNLOAD_REDIRECT,
).mapNotNull { key -> QQ_SEARCH_ENTRIES.firstOrNull { it.key == key } }

private fun isSubsequence(needle: String, haystack: String): Boolean {
	if (needle.isEmpty()) return true
	var i = 0
	for (ch in haystack) {
		if (i < needle.length && needle[i] == ch) i++
	}
	return i == needle.length
}

private fun fuzzyScore(query: String, entry: SearchEntry): Int {
	val tokens = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
	if (tokens.isEmpty()) return 0
	val title = entry.title.lowercase()
	val subtitle = entry.subtitle.lowercase()
	val keywords = entry.keywords.lowercase()
	val haystack = "$title $subtitle $keywords"
	var total = 0
	for (token in tokens) {
		val score = when {
			title == token -> 120
			title.startsWith(token) -> 100
			title.contains(token) -> 88
			keywords.split(' ').any { it == token } -> 78
			keywords.contains(token) -> 68
			subtitle.contains(token) -> 58
			isSubsequence(token, title) -> 46
			isSubsequence(token, haystack) -> 30
			else -> return 0
		}
		total += score
	}
	return total
}

private fun searchEntries(entries: List<SearchEntry>, query: String): List<SearchEntry> {
	if (query.isBlank()) return emptyList()
	return entries
		.mapNotNull { entry -> fuzzyScore(query, entry).takeIf { it > 0 }?.let { entry to it } }
		.sortedByDescending { it.second }
		.map { it.first }
}

@Composable
private fun FeatureSearch(
	query: String,
	onQueryChange: (String) -> Unit,
	focused: Boolean,
	onFocusChange: (Boolean) -> Unit,
	onJump: (SearchEntry) -> Unit,
	placeholder: String,
	entries: List<SearchEntry>,
	suggestions: List<SearchEntry>,
	emptyHint: String,
) {
	val c = HyperTheme.colors
	Column(Modifier.fillMaxWidth()) {
		HyperSearchField(
			value = query,
			onValueChange = onQueryChange,
			placeholder = placeholder,
			onFocusChanged = onFocusChange,
		)
		if (query.isNotBlank()) {
			val results = remember(query) { searchEntries(entries, query) }
			Spacer(Modifier.height(6.dp))
			if (results.isEmpty()) {
				Text(
					text = emptyHint,
					color = c.textSecondary,
					fontSize = 12.sp,
					modifier = Modifier.padding(horizontal = 4.dp, vertical = 10.dp),
				)
			} else {
				results.take(6).forEachIndexed { index, entry ->
					if (index > 0) HyperDivider(startInset = 44.dp)
					SearchSuggestionRow(entry) { onJump(entry) }
				}
			}
		} else if (focused) {
			Spacer(Modifier.height(8.dp))
			Text(
				text = "搜索建议",
				color = c.textSecondary,
				fontSize = 12.sp,
				fontWeight = FontWeight.Medium,
				modifier = Modifier.padding(start = 4.dp, bottom = 2.dp),
			)
			suggestions.forEachIndexed { index, entry ->
				if (index > 0) HyperDivider(startInset = 44.dp)
				SearchSuggestionRow(entry) { onJump(entry) }
			}
		}
	}
}

@Composable
private fun WeChatFeatureSearch(
	query: String,
	onQueryChange: (String) -> Unit,
	focused: Boolean,
	onFocusChange: (Boolean) -> Unit,
	onJump: (SearchEntry) -> Unit,
) {
	FeatureSearch(
		query = query,
		onQueryChange = onQueryChange,
		focused = focused,
		onFocusChange = onFocusChange,
		onJump = onJump,
		placeholder = "搜索功能，如：防撤回、原图、开屏",
		entries = WECHAT_SEARCH_ENTRIES,
		suggestions = WECHAT_QUICK_SUGGESTIONS,
		emptyHint = "未找到相关功能，试试「撤回」「图片」「广告」等关键词",
	)
}

@Composable
private fun QQFeatureSearch(
	query: String,
	onQueryChange: (String) -> Unit,
	focused: Boolean,
	onFocusChange: (Boolean) -> Unit,
	onJump: (SearchEntry) -> Unit,
) {
	FeatureSearch(
		query = query,
		onQueryChange = onQueryChange,
		focused = focused,
		onFocusChange = onFocusChange,
		onJump = onJump,
		placeholder = "搜索功能，如：防撤回、闪照、原图",
		entries = QQ_SEARCH_ENTRIES,
		suggestions = QQ_QUICK_SUGGESTIONS,
		emptyHint = "未找到相关功能，试试「撤回」「闪照」「原图」等关键词",
	)
}

@Composable
private fun SearchSuggestionRow(entry: SearchEntry, onClick: () -> Unit) {
	val c = HyperTheme.colors
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.clip(RoundedCornerShape(12.dp))
			.clickable(onClick = onClick)
			.padding(horizontal = 2.dp, vertical = 8.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		HyperIconBox(icon = entry.icon, modifier = Modifier.size(34.dp), iconSize = 18.dp)
		Spacer(Modifier.width(10.dp))
		Column(Modifier.weight(1f)) {
			Text(
				text = entry.title,
				color = c.textPrimary,
				fontSize = 14.sp,
				fontWeight = FontWeight.Medium,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
			)
			Spacer(Modifier.height(1.dp))
			Text(
				text = "${entry.section} · ${entry.subtitle}",
				color = c.textSecondary,
				fontSize = 11.5.sp,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
			)
		}
		Spacer(Modifier.width(6.dp))
		Icon(
			Icons.AutoMirrored.Filled.KeyboardArrowRight,
			contentDescription = null,
			tint = c.textSecondary.copy(alpha = 0.7f),
			modifier = Modifier.size(18.dp),
		)
	}
}
