package com.oasisfeng.nevo.decorators.wechat;

import android.app.Application;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.oasisfeng.nevo.sdk.NevoDecoratorService;
import com.oasisfeng.nevo.xposed.compat.XC_MethodHook;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;
import com.oasisfeng.nevo.xposed.compat.XposedHelpers;

import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import io.github.imnotify.core.adapter.AdapterContext;
import io.github.imnotify.core.bridge.HostRestart;
import io.github.imnotify.core.config.ModuleSettings;
import io.github.imnotify.core.notify.EnhancementRequest;
import io.github.imnotify.core.notify.EnhancementResult;
import io.github.imnotify.core.notify.NotificationEnhancer;

/**
 * Migrated WeChat hook installation (formerly MainHook.hookWeChat). All host-specific
 * classes, profiles and startup gates live here, inside adapter-wechat.
 */
public final class WeChatHookInstaller {
	private static final String TAG = "MainHook";
	private static boolean sInstalled;
	private static boolean sSystemUiHooksInstalled;
	private static boolean sRestartHookInstalled;
	private static WeChatDecorator.Local sWechat;
	private static volatile NotificationEnhancer sEnhancer;
	private static AdapterContext sAdapterContext;
	private static io.github.imnotify.core.reply.RemoteInputReplyProxy sCoreReplyProxy;
	private static io.github.imnotify.core.media.ImageLoadCoordinator sCoreImageCoordinator;

	private WeChatHookInstaller() {}

	@Nullable
	public static synchronized NotificationEnhancer enhancer() {
		return sEnhancer;
	}

	@Nullable
	public static synchronized WeChatDecorator.Local decorator() {
		return sWechat;
	}

	@Nullable
	public static synchronized AdapterContext adapterContext() {
		return sAdapterContext;
	}

	public static synchronized void install(@NonNull AdapterContext ctx) {
		if (sInstalled) return;
		sInstalled = true;
		sAdapterContext = ctx;
		final SharedPreferences pref = ctx.preferences;
		final ModuleSettings.StartupFlags flags = ModuleSettings.readStartupFlags(pref);
		final ClassLoader classLoader = ctx.classLoader;
		// Always expose the guarded restart channel, even while the app switch is off, so the
		// companion app can actually cold-restart WeChat after toggling the switch.
		installRestartHook(classLoader);
		installFrameworkRenderHooks(ctx, flags, pref);
		if (flags.notification() && flags.enhance()) WeChatEnhanceHooks.install(ctx, pref);
		if (!flags.anyWeChatHook()) {
			if (BuildConfig.DEBUG) Log.d(TAG, "WeChat hooks skipped by startup flags");
			return;
		}
		try {
			hookWeChat(classLoader, flags, pref);
		} catch (Throwable failure) {
			XposedBridge.rethrowFrameworkError(failure);
			XposedBridge.log("WeChat adapter hook installation failed: " + failure.getClass().getSimpleName());
		}
	}

	/**
	 * SystemUI process entry for framework rendering hooks. Only rendering transforms are
	 * installed here; no WeChat host-class hooks are touched in SystemUI.
	 */
	public static synchronized void installSystemUiHooks(@NonNull AdapterContext ctx) {
		if (sSystemUiHooksInstalled) return;
		sSystemUiHooksInstalled = true;
		final SharedPreferences pref = ctx.preferences;
		final ModuleSettings.StartupFlags flags = ModuleSettings.readStartupFlags(pref);
		final boolean qqEnabled = pref != null
				&& ModuleSettings.readBoolean(pref, ModuleSettings.KEY_QQ_ENABLED);
		if (flags.notification() || flags.markdown()) installFrameworkRenderHooks(ctx, flags, pref);
		if (!flags.notification() && qqEnabled) {
			// Same appearance hooks serve WeChat conversation cards and QQ image cards; install even
			// when WeChat is disabled but QQ is enabled.
			io.github.imnotify.core.render.AppearanceHooks.install(
					() -> ModuleSettings.readBoolean(pref, ModuleSettings.KEY_QQ_ENABLED),
					ctx.processName, WeChatHookInstaller::deoptimize, new WeChatAppearanceTransform());
		}
	}

	/** Core framework hooks, installed in both WeChat and SystemUI processes for module-owned cards. */
	private static void installFrameworkRenderHooks(AdapterContext ctx, ModuleSettings.StartupFlags flags,
			SharedPreferences pref) {
		if (flags.markdown()) {
			io.github.imnotify.core.render.MarkdownHooks.install(ctx.classLoader,
					() -> ModuleSettings.readBoolean(pref, ModuleSettings.KEY_ENABLED)
							&& ModuleSettings.readBoolean(pref, ModuleSettings.KEY_MARKDOWN),
					ctx.processName, WeChatHookInstaller::deoptimize, WeChatDecorator.WECHAT_PACKAGE);
		}
		if (flags.notification()) {
			io.github.imnotify.core.render.AppearanceHooks.install(
					() -> ModuleSettings.readBoolean(pref, ModuleSettings.KEY_ENABLED)
							|| ModuleSettings.readBoolean(pref, ModuleSettings.KEY_QQ_ENABLED),
					ctx.processName, WeChatHookInstaller::deoptimize, new WeChatAppearanceTransform());
		}
	}

	private static void installRestartHook(ClassLoader classLoader) {
		if (sRestartHookInstalled) return;
		sRestartHookInstalled = true;
		try {
			XposedHelpers.findAndHookMethod(Application.class, "onCreate", new XC_MethodHook() {
				@Override protected void afterHookedMethod(MethodHookParam param) {
					try {
						Application app = (Application) param.thisObject;
						Context context = app.getApplicationContext() != null
								? app.getApplicationContext() : app;
						HostRestart.install(context);
						if (sAdapterContext != null && sAdapterContext.appContext() == null)
							sAdapterContext.attachAppContext(context);
					} catch (Throwable failure) {
						XposedBridge.rethrowFrameworkError(failure);
						Log.w(TAG, "restart_hook_failed type=" + failure.getClass().getSimpleName());
					}
				}
			});
		} catch (Throwable failure) {
			XposedBridge.rethrowFrameworkError(failure);
			Log.w(TAG, "restart_hook_install_failed type=" + failure.getClass().getSimpleName());
		}
	}

	private static void hookWeChat(ClassLoader classLoader, ModuleSettings.StartupFlags flags, SharedPreferences pref) {
		final WeChatDecorator.Local wechat = new WeChatDecorator.Local(WeChatDecorator.class.getSimpleName());
		sWechat = wechat;
		final boolean cancellationObserved = flags.notification() && hookWeChatCancellation(wechat);
		final WeChatNotificationEnhancer enhancer = new WeChatNotificationEnhancer(wechat, cancellationObserved, flags.notification());
		sEnhancer = enhancer;
		if (flags.notification()) try {
			Method method = XposedHelpers.findMethodExact(NotificationManager.class, "notify", String.class, int.class, Notification.class);
			if (BuildConfig.DEBUG) Log.d(TAG, "NM.notify: " + method);
			XposedBridge.hookMethod(method, new XC_MethodHook() {
				@Override protected void beforeHookedMethod(MethodHookParam param) {
					try {
						Notification n = (Notification) param.args[2];
						NotificationManager nm = (NotificationManager) param.thisObject;
						String tag = (String) param.args[0];
						int id = (int) param.args[1];
						android.content.Context app = NevoDecoratorService.getAppContext();
						if (app == null && sAdapterContext != null) app = sAdapterContext.appContext();
						if (app == null) return;
						NotificationEnhancer current = sEnhancer;
						if (current == null) return;
						EnhancementResult result = current.enhance(new EnhancementRequest(app, nm, tag, id, n, pref));
						if (result.kind == EnhancementResult.Kind.SUPPRESS) {
							param.setResult(null);
						} else if (result.kind == EnhancementResult.Kind.REPLACE && result.notification != null) {
							param.args[2] = result.notification;
						}
					} catch (Throwable failure) {
						XposedBridge.rethrowFrameworkError(failure);
						Log.w(TAG, "WeChat notify enhancement failed: " + failure.getClass().getSimpleName());
					}
				}
			});
		} catch (Throwable e) {
			XposedBridge.rethrowFrameworkError(e);
			XposedBridge.log("WeChat NotificationManager hook failed: " + e.getMessage());
		}
		try {
			AtomicReference<Context> ref = new AtomicReference<>();
			XposedHelpers.findAndHookMethod(Application.class, "onCreate", new XC_MethodHook() {
				@Override protected void afterHookedMethod(MethodHookParam param) {
					try {
						Application app = (Application) param.thisObject;
						Context context = app.getApplicationContext();
						if (context == null || !ref.compareAndSet(null, context)) return;
						if (BuildConfig.DEBUG) Log.d(TAG, "Application.onCreate context=" + context);
						HostRestart.install(context);
						ClassLoader wechatLoader = context.getClassLoader() != null ? context.getClassLoader() : classLoader;
						if (sAdapterContext != null) sAdapterContext.attachAppContext(context);
						if (flags.notification()) {
							NevoDecoratorService.setAppContext(context);
							WeChatProfileSelector.Cache profileCache = openProfileCache(context);
							if (flags.preserveEmoji()) {
								WeChatEmojiHooks.install(context, wechatLoader,
										() -> ModuleSettings.readBoolean(pref, ModuleSettings.KEY_ENABLED)
												&& ModuleSettings.readBoolean(pref, ModuleSettings.KEY_PRESERVE_EMOJI),
										WeChatHookInstaller::deoptimize, WeChatDecorator.Local.profileSelector(), profileCache);
							}
							WeChatReplyRuntime.install(context, wechatLoader, WeChatDecorator.Local.profileSelector(), profileCache);
							wechat.configureProfileCache(profileCache);
							wechat.onCreate(pref);
							if (!wechat.isDisabled()) wechat.onPackageReady(wechatLoader);
							// Opt-in incremental migration: after all legacy feature hooks are ready, swap the
							// notification enhancer to the shared normalized-model pipeline. Default path stays legacy.
							if (ModuleSettings.readBoolean(pref, ModuleSettings.KEY_CORE_PIPELINE))
								installCoreEnhancer(context, pref);
						}
						if (flags.clawBot()) {
							BooleanSupplier clawBotEnabled = () -> ModuleSettings.readBoolean(pref, ModuleSettings.KEY_CLAWBOT_FORWARD);
							WeChatClawBotForward.install(context, wechatLoader, clawBotEnabled, XposedBridge.getXposedInterface());
							WeChatClawBotSummary.install(context, wechatLoader, clawBotEnabled, XposedBridge.getXposedInterface());
						}
						if (flags.keyboard()) {
							WeChatKeyboardHooks.install(wechatLoader,
									() -> ModuleSettings.readBoolean(pref, ModuleSettings.KEY_PHYSICAL_KEYBOARD_ENTER_IME),
									WeChatDecorator.WECHAT_PACKAGE);
						}
					} catch (Throwable failure) {
						XposedBridge.rethrowFrameworkError(failure);
						Log.w(TAG, "WeChat Application.onCreate setup failed: " + failure.getClass().getSimpleName());
					}
				}
			});
		} catch (Throwable e) {
			XposedBridge.rethrowFrameworkError(e);
			XposedBridge.log("WeChat Application.onCreate hook failed: " + e.getMessage());
		}
	}

	/**
	 * Experimental path: WeChat raw notifications are normalized by WeChatConversationNormalizer
	 * and rebuilt by core GenericNotificationEnhancer. Reply uses the migrated native reply
	 * route; media uses the migrated provider. Kept opt-in so the default legacy path is unchanged.
	 */
	private static void installCoreEnhancer(Context context, SharedPreferences pref) {
		try {
			final AdapterContext ctx = sAdapterContext;
			if (ctx == null) return;
			WeChatImagePreviewProvider images = new WeChatImagePreviewProvider(ctx);
			io.github.imnotify.core.media.ImageLoadCoordinator coordinator =
					new io.github.imnotify.core.media.ImageLoadCoordinator(images);
			io.github.imnotify.core.reply.RemoteInputReplyProxy proxy =
					new io.github.imnotify.core.reply.RemoteInputReplyProxy(context, WeChatAdapter.ADAPTER_ID, null);
			sCoreImageCoordinator = coordinator;
			sCoreReplyProxy = proxy;
			sEnhancer = new io.github.imnotify.core.notify.GenericNotificationEnhancer(
					WeChatAdapter.ADAPTER_ID, new WeChatConversationNormalizer(), new WeChatDirectReplyHandler(),
					proxy, images, coordinator);
			Log.i(TAG, "WeChat core pipeline enabled (experimental)");
		} catch (Throwable failure) {
			XposedBridge.rethrowFrameworkError(failure);
			Log.w(TAG, "WeChat core pipeline unavailable type=" + failure.getClass().getSimpleName());
		}
	}

	/** Deoptimization callback matching the upstream MainHook::deoptimize signature. */
	private static boolean deoptimize(java.lang.reflect.Executable method) {
		try {
			return XposedBridge.getXposedInterface().deoptimize(method);
		} catch (Throwable failure) {
			XposedBridge.rethrowFrameworkError(failure);
			return false;
		}
	}

	private static boolean hookWeChatCancellation(WeChatDecorator.Local wechat) {
		try {
			Method cancel = NotificationManager.class.getDeclaredMethod("cancel", String.class, int.class);
			Method all = NotificationManager.class.getDeclaredMethod("cancelAll");
			XposedBridge.hookMethod(cancel, new XC_MethodHook() {
				@Override protected void beforeHookedMethod(MethodHookParam param) {
					if (NevoDecoratorService.getAppContext() != null)
						wechat.onCancel((String) param.args[0], (int) param.args[1]);
				}
			});
			XposedBridge.hookMethod(all, new XC_MethodHook() {
				@Override protected void beforeHookedMethod(MethodHookParam param) {
					if (NevoDecoratorService.getAppContext() != null)
						wechat.onCancelAll();
				}
			});
			Log.i("WeChat.Avatar", "source=cancel_hooks_ready");
			return true;
		} catch (Throwable failure) {
			XposedBridge.rethrowFrameworkError(failure);
			Log.w("WeChat.Avatar", "source=cancel_hooks_unavailable type=" + failure.getClass().getSimpleName());
			return false;
		}
	}

	private static WeChatProfileSelector.Cache openProfileCache(Context context) {
		try {
			return WeChatProfileSelector.sharedPreferencesCache(
					context.getSharedPreferences(WeChatProfileSelector.CACHE_GROUP, Context.MODE_PRIVATE));
		} catch (RuntimeException failure) {
			Log.w("WeChat.ProfileCache", "stage=open type=" + failure.getClass().getSimpleName());
			return null;
		}
	}
}
