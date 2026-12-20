package com.oasisfeng.nevo.decorators.wechat;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.util.Log;

import com.oasisfeng.nevo.xposed.compat.XC_MethodHook;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.lang.reflect.Method;

import io.github.imnotify.core.adapter.AdapterContext;
import io.github.imnotify.core.config.ModuleSettings;

/** Removes the media selection count cap by overriding max_select_count when gallery previews open. */
final class MediaCountLimitHook {
	private static final String TAG = "WeChat.Enhance";
	private static final String[] TARGETS = {
			"com.tencent.mm.plugin.gallery.ui.AlbumPreviewUI",
			"com.tencent.mm.plugin.gallery.ui.ImagePreviewUI",
	};
	private static final int UNLIMITED_SELECT_COUNT = 999;

	private MediaCountLimitHook() {}

	static void install(AdapterContext context, SharedPreferences preferences, String key) {
		for (String name : TARGETS) {
			try {
				final Class<?> clazz = Class.forName(name, false, context.classLoader);
				Method onCreate = null;
				for (Class<?> current = clazz; current != null && current != Object.class; current = current.getSuperclass()) {
					try {
						onCreate = current.getDeclaredMethod("onCreate", Bundle.class);
						break;
					} catch (NoSuchMethodException ignored) {}
				}
				if (onCreate == null) continue;
				onCreate.setAccessible(true);
				XposedBridge.hookMethod(onCreate, new XC_MethodHook() {
					@Override protected void beforeHookedMethod(MethodHookParam param) {
						if (!ModuleSettings.readBoolean(preferences, key)) return;
						if (!(param.thisObject instanceof Activity)) return;
						final Activity activity = (Activity) param.thisObject;
						if (activity.getIntent() != null) activity.getIntent().putExtra("max_select_count", UNLIMITED_SELECT_COUNT);
					}
				});
				Log.i(TAG, "media_count_limit hooked=" + name);
			} catch (Throwable failure) {
				Log.w(TAG, "media_count_limit unavailable class=" + name + " type=" + failure.getClass().getSimpleName());
			}
		}
	}
}
