package com.oasisfeng.nevo.decorators.wechat;

import android.content.SharedPreferences;
import android.util.Log;
import android.view.WindowManager;

import com.oasisfeng.nevo.xposed.compat.XC_MethodHook;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.lang.reflect.Method;

import io.github.imnotify.core.adapter.AdapterContext;
import io.github.imnotify.core.config.ModuleSettings;

/** Prevents WeChat from forcing high window brightness (e.g. QR / payment pages). */
final class BlockAutoBrightnessHook {
	private static final String TAG = "WeChat.Enhance";
	private static final String PHONE_WINDOW = "com.android.internal.policy.PhoneWindow";
	private static final float MAX_ALLOWED_BRIGHTNESS = 0.5f;

	private BlockAutoBrightnessHook() {}

	static void install(AdapterContext context, SharedPreferences preferences, String key) throws Throwable {
		final Class<?> phoneWindow = Class.forName(PHONE_WINDOW, false, context.classLoader);
		final Method setAttributes = phoneWindow.getDeclaredMethod(
				"setAttributes", WindowManager.LayoutParams.class);
		setAttributes.setAccessible(true);
		XposedBridge.hookMethod(setAttributes, new XC_MethodHook() {
			@Override protected void beforeHookedMethod(MethodHookParam param) {
				if (!ModuleSettings.readBoolean(preferences, key)) return;
				if (!(param.args[0] instanceof WindowManager.LayoutParams)) return;
				final WindowManager.LayoutParams lp = (WindowManager.LayoutParams) param.args[0];
				if (lp.screenBrightness >= MAX_ALLOWED_BRIGHTNESS) {
					lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
					Log.i(TAG, "auto_brightness blocked value=" + lp.screenBrightness);
				}
			}
		});
		Log.i(TAG, "auto_brightness hooked=" + PHONE_WINDOW + ".setAttributes");
	}
}
