package com.oasisfeng.nevo.decorators.wechat;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.util.Log;

import com.oasisfeng.nevo.xposed.compat.XC_MethodHook;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import org.json.JSONObject;

import java.lang.reflect.Method;

import io.github.imnotify.core.adapter.AdapterContext;
import io.github.imnotify.core.config.ModuleSettings;

/**
 * Blocks mini-program launch/splash ads (wcx RemoveSplashAds) using the exact WeChat 8.0.80
 * anchors located in classes7.dex (nn1 / gd1 / appbrand jsapi classes).
 */
final class MiniProgramSplashAdHook {
	private static final String TAG = "WeChat.Enhance";

	private MiniProgramSplashAdHook() {}

	static void install(AdapterContext context, SharedPreferences preferences, String key) {
		final ClassLoader loader = context.classLoader;
		int installed = 0;

		// 1) isAdContact(AppBrandInitConfigWC): boolean -> false
		installed += forceFalse(loader, "gd1.j", "a",
				new String[] { "com.tencent.mm.plugin.appbrand.config.AppBrandInitConfigWC" }, preferences, key, "isAdContact");
		// 2) JsApiAdOperateWXData[AppBrandSplashAd] callback: void -> skip
		installed += skipVoid(loader, "com.tencent.mm.plugin.appbrand.jsapi.auth.q0", "a",
				new String[] { "int", "int", "java.lang.String", "com.tencent.mm.modelbase.o" }, preferences, key, "adDataCallback");
		// 3) checkCanShowAd: boolean -> false
		installed += forceFalse(loader, "com.tencent.mm.plugin.appbrand.g7", "N2",
				new String[] { "com.tencent.mm.plugin.appbrand.g7" }, preferences, key, "checkCanShowAd");
		// 4) sendShouldShowAd(int displayMode): void; displayMode 2 = warm-launch splash ad
		installed += skipDisplayMode2(loader, "gd1.b0", "l", preferences, key);
		// 5) showSplashAd(...,JSONObject,int): force "show"=false
		installed += forceShowFalse(loader, "com.tencent.mm.plugin.appbrand.ad.jsapi.u", "A",
				new String[] { "com.tencent.mm.plugin.appbrand.jsapi.l", "org.json.JSONObject", "int" }, preferences, key);
		// 6) AppBrandAdUI.onCreate: finish immediately
		installed += skipAdActivity(loader, "com.tencent.mm.plugin.appbrand.ad.ui.AppBrandAdUI", preferences, key);

		Log.i(TAG, "splash_ads hooked_points=" + installed);
	}

	private static Class<?> type(ClassLoader loader, String name) throws ClassNotFoundException {
		switch (name) {
			case "int": return int.class;
			case "boolean": return boolean.class;
			case "long": return long.class;
			default: return Class.forName(name, false, loader);
		}
	}

	private static Method findMethod(ClassLoader loader, String className, String methodName, String[] params) {
		try {
			final Class<?> clazz = Class.forName(className, false, loader);
			final Class<?>[] types = new Class<?>[params.length];
			for (int i = 0; i < params.length; i++) types[i] = type(loader, params[i]);
			for (Class<?> current = clazz; current != null && current != Object.class; current = current.getSuperclass()) {
				try {
					final Method method = current.getDeclaredMethod(methodName, types);
					method.setAccessible(true);
					return method;
				} catch (NoSuchMethodException ignored) {}
			}
		} catch (Throwable failure) {
			Log.w(TAG, "splash_ads lookup failed class=" + className + " method=" + methodName
					+ " type=" + failure.getClass().getSimpleName());
		}
		return null;
	}

	private static int forceFalse(ClassLoader loader, String className, String methodName, String[] params,
			SharedPreferences preferences, String key, String label) {
		final Method method = findMethod(loader, className, methodName, params);
		if (method == null) return 0;
		final Class<?> returnType = method.getReturnType();
		if (returnType != boolean.class && returnType != Boolean.class) return 0;
		try {
			XposedBridge.hookMethod(method, new XC_MethodHook() {
				@Override protected void beforeHookedMethod(MethodHookParam param) {
					if (ModuleSettings.readBoolean(preferences, key)) param.setResult(Boolean.FALSE);
				}
			});
			Log.i(TAG, "splash_ads hooked=" + label + " " + className + "." + methodName);
			return 1;
		} catch (Throwable failure) {
			Log.w(TAG, "splash_ads hook failed label=" + label + " type=" + failure.getClass().getSimpleName());
			return 0;
		}
	}

	private static int skipVoid(ClassLoader loader, String className, String methodName, String[] params,
			SharedPreferences preferences, String key, String label) {
		final Method method = findMethod(loader, className, methodName, params);
		if (method == null) return 0;
		if (method.getReturnType() != void.class) return 0;
		try {
			XposedBridge.hookMethod(method, new XC_MethodHook() {
				@Override protected void beforeHookedMethod(MethodHookParam param) {
					if (ModuleSettings.readBoolean(preferences, key)) param.setResult(null);
				}
			});
			Log.i(TAG, "splash_ads hooked=" + label + " " + className + "." + methodName);
			return 1;
		} catch (Throwable failure) {
			Log.w(TAG, "splash_ads hook failed label=" + label + " type=" + failure.getClass().getSimpleName());
			return 0;
		}
	}

	private static int skipDisplayMode2(ClassLoader loader, String className, String methodName,
			SharedPreferences preferences, String key) {
		final Method method = findMethod(loader, className, methodName, new String[] { "int" });
		if (method == null) return 0;
		try {
			XposedBridge.hookMethod(method, new XC_MethodHook() {
				@Override protected void beforeHookedMethod(MethodHookParam param) {
					if (!ModuleSettings.readBoolean(preferences, key)) return;
					if (param.args.length > 0 && param.args[0] instanceof Integer && ((Integer) param.args[0]) == 2) {
						param.setResult(null);
					}
				}
			});
			Log.i(TAG, "splash_ads hooked=sendShouldShowAd " + className + "." + methodName);
			return 1;
		} catch (Throwable failure) {
			return 0;
		}
	}

	private static int forceShowFalse(ClassLoader loader, String className, String methodName, String[] params,
			SharedPreferences preferences, String key) {
		final Method method = findMethod(loader, className, methodName, params);
		if (method == null) return 0;
		try {
			XposedBridge.hookMethod(method, new XC_MethodHook() {
				@Override protected void beforeHookedMethod(MethodHookParam param) {
					if (!ModuleSettings.readBoolean(preferences, key)) return;
					for (Object arg : param.args) {
						if (!(arg instanceof JSONObject)) continue;
						try {
							((JSONObject) arg).put("show", false);
						} catch (Throwable ignored) {}
					}
				}
			});
			Log.i(TAG, "splash_ads hooked=showSplashAd " + className + "." + methodName);
			return 1;
		} catch (Throwable failure) {
			return 0;
		}
	}

	private static int skipAdActivity(ClassLoader loader, String className, SharedPreferences preferences, String key) {
		final Method onCreate = findMethod(loader, className, "onCreate", new String[] { "android.os.Bundle" });
		if (onCreate == null) return 0;
		try {
			XposedBridge.hookMethod(onCreate, new XC_MethodHook() {
				@Override protected void beforeHookedMethod(MethodHookParam param) {
					if (!ModuleSettings.readBoolean(preferences, key)) return;
					if (param.thisObject instanceof Activity) {
						try { ((Activity) param.thisObject).finish(); } catch (Throwable ignored) {}
					}
					param.setResult(null);
				}
			});
			Log.i(TAG, "splash_ads hooked=AppBrandAdUI.onCreate");
			return 1;
		} catch (Throwable failure) {
			return 0;
		}
	}
}
