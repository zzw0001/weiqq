package io.github.imnotify.app.entry;

import android.app.Notification;
import android.content.Context;
import android.content.SharedPreferences;
import android.service.notification.NotificationListenerService;
import android.service.notification.NotificationListenerService.RankingMap;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import androidx.annotation.NonNull;

import com.oasisfeng.nevo.decorators.wechat.WeChatAdapter;
import com.oasisfeng.nevo.sdk.NevoDecoratorService;
import com.oasisfeng.nevo.xposed.compat.XC_MethodHook;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;
import com.oasisfeng.nevo.xposed.compat.XposedHelpers;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import io.github.imnotify.adapter.qq.QQAdapter;
import io.github.imnotify.app.BuildConfig;
import io.github.imnotify.core.ModuleRuntimeInfo;
import io.github.imnotify.core.adapter.AdapterContext;
import io.github.imnotify.core.adapter.AdapterRegistry;
import io.github.imnotify.core.adapter.ImAdapter;
import io.github.imnotify.core.bridge.HostRestart;
import io.github.imnotify.core.config.ModuleSettings;
import io.github.libxposed.api.XposedModule;

/**
 * Thin libxposed API 102 entry point. It only owns process gating, shared framework hooks and
 * SystemUI removal routing; every WeChat/QQ class name and profile lives in its adapter module.
 */
public class MainHook extends XposedModule {
	private static final String TAG = "ImNotify.MainHook";
	private static final String SYSTEM_UI = "com.android.systemui";

	private SharedPreferences pref;
	private String processName;
	private AdapterRegistry registry;
	private final List<AdapterContext> systemUiContexts = new ArrayList<>();
	private final Map<AdapterContext, String> systemUiAdapterIds = new IdentityHashMap<>();

	@Override
	public void onModuleLoaded(@NonNull ModuleLoadedParam param) {
		XposedBridge.attach(this);
		try {
			ModuleRuntimeInfo.setModulePackage(getModuleApplicationInfo().packageName);
		} catch (Throwable failure) {
			XposedBridge.rethrowFrameworkError(failure);
		}
		registry = new AdapterRegistry(Arrays.asList(new WeChatAdapter(), new QQAdapter()));
		processName = param.getProcessName();
		if (BuildConfig.DEBUG) Log.d(TAG, "onModuleLoaded: " + processName);
		if (!SYSTEM_UI.equals(processName) && !registry.isAdapterProcess(processName)
				&& !registry.isSecondaryAdapterProcess(processName)) {
			detach();
			return;
		}
		pref = getRemotePreferences(ModuleSettings.GROUP);
		log(Log.INFO, TAG, "Loaded in " + processName + " with " + getFrameworkName()
				+ " " + getFrameworkVersion() + " API " + getApiVersion());
	}

	@Override
	public void onPackageReady(@NonNull PackageReadyParam param) {
		if (!param.isFirstPackage() || registry == null) {
			if (BuildConfig.DEBUG) Log.d(TAG, "onPackageReady skipped first=" + param.isFirstPackage()
					+ " process=" + processName + " pkg=" + param.getPackageName());
			return;
		}
		final String packageName = param.getPackageName();
		if (BuildConfig.DEBUG) Log.d(TAG, "onPackageReady process=" + processName + " pkg=" + packageName);
		final ClassLoader classLoader = param.getClassLoader();
		final ModuleSettings.StartupFlags flags = ModuleSettings.readStartupFlags(pref);

		if (SYSTEM_UI.equals(packageName)) {
			if (!SYSTEM_UI.equals(processName) || (!flags.notification()
					&& !ModuleSettings.readBoolean(pref, ModuleSettings.KEY_QQ_ENABLED))) return;
			synchronized (systemUiContexts) {
				for (ImAdapter adapter : registry.all()) {
					AdapterContext ctx = new AdapterContext(processName, packageName, classLoader, pref);
					systemUiContexts.add(ctx);
					systemUiAdapterIds.put(ctx, adapter.descriptor().id);
					// Adapters contribute their own rendering hooks (WeChat transform, etc.).
					try {
						adapter.installSystemUiHooks(ctx);
					} catch (Throwable failure) {
						XposedBridge.rethrowFrameworkError(failure);
						Log.w(TAG, "SystemUI hooks for adapter " + adapter.descriptor().id
								+ " failed type=" + failure.getClass().getSimpleName());
					}
				}
			}
			hookSystemUI(packageName, classLoader);
			return;
		}

		ImAdapter adapter = registry.forProcess(processName, packageName);
		if (adapter == null) {
			final String basePackage = packageName.indexOf(':') >= 0
					? packageName.substring(0, packageName.indexOf(':')) : packageName;
			adapter = registry.forPackage(basePackage);
			if (adapter == null) {
				if (BuildConfig.DEBUG) Log.d(TAG, "no secondary adapter for " + packageName);
				return;
			}
			AdapterContext secondaryCtx = new AdapterContext(processName, basePackage, classLoader, pref);
			try {
				adapter.installSecondaryProcess(secondaryCtx);
			} catch (Throwable failure) {
				XposedBridge.rethrowFrameworkError(failure);
				Log.w(TAG, "Adapter " + adapter.descriptor().id + " secondary install failed type=" + failure.getClass().getSimpleName());
			}
			return;
		}
		AdapterContext ctx = new AdapterContext(processName, packageName, classLoader, pref);
		try {
			adapter.install(ctx);
		} catch (Throwable failure) {
			XposedBridge.rethrowFrameworkError(failure);
			Log.w(TAG, "Adapter " + adapter.descriptor().id + " install failed type=" + failure.getClass().getSimpleName());
		}
	}

	private void hookSystemUI(String packageName, ClassLoader classLoader) {
		final NotificationRemovalHooks removalHooks = new NotificationRemovalHooks();
		final XC_MethodHook onNotificationRemoved = new XC_MethodHook() {
			@Override protected void beforeHookedMethod(MethodHookParam param) {
				try {
					StatusBarNotification sbn = (StatusBarNotification) param.args[0];
					// Both 3-arg (sbn, rankingMap, reason) and 4-arg (..., stats, reason) end with int reason.
					int lastIndex = param.args.length - 1;
					int reason = lastIndex >= 2 && param.args[lastIndex] instanceof Integer ? (int) param.args[lastIndex] : 0;
					if (sbn == null) return;
					ImAdapter adapter = registry.forPackage(sbn.getPackageName());
					if (adapter == null) return;
					AdapterContext ctx = contextFor(adapter.descriptor().id);
					if (ctx != null) adapter.onNotificationRemoved(ctx, sbn, reason);
				} catch (Throwable failure) {
					XposedBridge.rethrowFrameworkError(failure);
					Log.w(TAG, "SystemUI removal handler failed type=" + failure.getClass().getSimpleName());
				}
			}
		};
		final XC_MethodHook nls = new XC_MethodHook() {
			@Override protected void afterHookedMethod(MethodHookParam param) {
				try {
					NotificationListenerService nlsInstance = (NotificationListenerService) param.thisObject;
					final Class<?> clazz = nlsInstance.getClass();
					Class<?> stats = null;
					try { stats = XposedHelpers.findClass("android.service.notification.NotificationStats", classLoader); }
					catch (XposedHelpers.ClassNotFoundError unavailable) { /* Three-argument callback remains eligible. */ }
					Method method = NotificationRemovalHooks.findMethod(clazz, StatusBarNotification.class, RankingMap.class, stats);
					removalHooks.installOnce(method, selected -> XposedBridge.hookMethod(selected, onNotificationRemoved));
				} catch (Throwable failure) {
					XposedBridge.rethrowFrameworkError(failure);
					XposedBridge.log("NL hook failed: " + failure.getMessage());
				}
			}
		};
		try {
			XposedBridge.hookAllConstructors(NotificationListenerService.class, nls);
		} catch (Throwable failure) {
			XposedBridge.rethrowFrameworkError(failure);
			XposedBridge.log("NotificationListenerService hook failed: " + failure.getMessage());
		}
		try {
			final Class<?> clazz = XposedHelpers.findClass("android.app.ContextImpl", classLoader);
			AtomicReference<Context> ref = new AtomicReference<>();
			XposedBridge.hookAllMethods(clazz, "createAppContext", new XC_MethodHook() {
				@Override protected void afterHookedMethod(MethodHookParam param) {
					try {
						Context context = (Context) param.getResult();
						if (context != null && ref.compareAndSet(null, context)) {
							NevoDecoratorService.setAppContext(context);
							HostRestart.install(context);
							synchronized (systemUiContexts) {
								for (AdapterContext ctx : systemUiContexts) ctx.attachAppContext(context);
							}
						}
					} catch (Throwable failure) {
						XposedBridge.rethrowFrameworkError(failure);
					}
				}
			});
		} catch (XposedHelpers.ClassNotFoundError e) {
			XposedBridge.log("ContextImpl hook failed");
		}
	}

	private AdapterContext contextFor(String adapterId) {
		synchronized (systemUiContexts) {
			for (AdapterContext ctx : systemUiContexts) {
				if (adapterId.equals(systemUiAdapterIds.get(ctx))) return ctx;
			}
		}
		return null;
	}

}
