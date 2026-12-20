package com.oasisfeng.nevo.decorators.wechat;

import android.app.Application;
import android.content.ComponentName;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.util.Log;

import com.oasisfeng.nevo.xposed.compat.XC_MethodHook;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.lang.reflect.Method;

import io.github.imnotify.core.adapter.AdapterContext;
import io.github.imnotify.core.config.ModuleSettings;

/** Disables Tinker hot-update checks and patch services in the WeChat process. */
final class DisableHotUpdateHook {
	private static final String TAG = "WeChat.Enhance";
	private static final String TINKER_INTERNALS = "com.tencent.tinker.loader.shareutil.ShareTinkerInternals";
	private static final String[] TINKER_COMPONENTS = {
			"com.tencent.tinker.lib.service.TinkerPatchForeService",
			"com.tencent.tinker.lib.service.TinkerPatchService",
			"com.tencent.tinker.lib.service.TinkerPatchService$InnerService",
			"com.tencent.tinker.lib.service.DefaultTinkerResultService",
	};

	private DisableHotUpdateHook() {}

	static void install(AdapterContext context, SharedPreferences preferences, String key) {
		boolean hooked = false;
		try {
			final Class<?> internals = Class.forName(TINKER_INTERNALS, false, context.classLoader);
			for (Method method : internals.getDeclaredMethods()) {
				if (!method.getName().startsWith("isTinkerEnabled")) continue;
				final Class<?> returnType = method.getReturnType();
				if (returnType != boolean.class && returnType != Boolean.class) continue;
				method.setAccessible(true);
				XposedBridge.hookMethod(method, new XC_MethodHook() {
					@Override protected void beforeHookedMethod(MethodHookParam param) {
						if (ModuleSettings.readBoolean(preferences, key)) param.setResult(Boolean.FALSE);
					}
				});
				hooked = true;
			}
		} catch (Throwable failure) {
			Log.w(TAG, "hot_update tinker class unavailable type=" + failure.getClass().getSimpleName());
		}
		final Application app = currentApplication(context);
		if (app != null) {
			for (String component : TINKER_COMPONENTS) {
				try {
					app.getPackageManager().setComponentEnabledSetting(
							new ComponentName(app, component),
							PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
							PackageManager.DONT_KILL_APP);
				} catch (Throwable ignored) {}
			}
		}
		if (hooked) Log.i(TAG, "hot_update hooked=isTinkerEnabled*");
	}

	private static Application currentApplication(AdapterContext context) {
		if (context.appContext() != null) {
			final android.content.Context app = context.appContext().getApplicationContext();
			if (app instanceof Application) return (Application) app;
		}
		try {
			final Class<?> activityThread = Class.forName("android.app.ActivityThread");
			final Object app = activityThread.getMethod("currentApplication").invoke(null);
			return app instanceof Application ? (Application) app : null;
		} catch (Throwable ignored) {
			return null;
		}
	}
}
