package com.oasisfeng.nevo.decorators.wechat;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Checkable;

import com.oasisfeng.nevo.xposed.compat.XC_MethodHook;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.lang.reflect.Method;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.imnotify.core.adapter.AdapterContext;
import io.github.imnotify.core.config.ModuleSettings;

/**
 * Auto-selects the "原图" option when WeChat opens its gallery preview UI.
 * Mirrors wcx AutoEnableNoCompressOnSendMedia:
 * 1) legacy Intent-extra hook on Activity launches;
 * 2) onCreate extras for 8.0.80 (key_send_raw_image / send_raw_img / force-show raw button);
 * 3) onResume view-tree fallback that clicks the control whose resource name contains origin/raw.
 */
final class AutoOriginalImageHook {
	private static final String TAG = "WeChat.Enhance";
	private static final String EXTRA_SEND_RAW_IMG = "send_raw_img";
	private static final String EXTRA_KEY_SEND_RAW_IMAGE = "key_send_raw_image";
	private static final String EXTRA_FORCE_SHOW_RAW = "key_force_show_raw_image_button";

	private static final String ALBUM_PREVIEW = "com.tencent.mm.plugin.gallery.ui.AlbumPreviewUI";
	private static final String IMAGE_PREVIEW = "com.tencent.mm.plugin.gallery.ui.ImagePreviewUI";
	private static final String GALLERY_ENTRY = "com.tencent.mm.plugin.gallery.ui.GalleryEntryUI";
	private static final String[] INTENT_TARGETS = { ALBUM_PREVIEW, IMAGE_PREVIEW };
	private static final String[] EXTRA_TARGETS = { GALLERY_ENTRY, ALBUM_PREVIEW, IMAGE_PREVIEW };
	private static final String[] SCAN_TARGETS = { ALBUM_PREVIEW, IMAGE_PREVIEW };
	private static final long[] SCAN_DELAYS = { 300L, 1000L, 2500L };

	private AutoOriginalImageHook() {}

	static void install(AdapterContext context, SharedPreferences preferences, String key) throws Throwable {
		final ClassLoader loader = context.classLoader;
		installIntentHook(loader, preferences, key);
		for (String name : EXTRA_TARGETS) hookOnCreate(loader, name, preferences, key);
		for (String name : SCAN_TARGETS) hookOnResume(loader, name, preferences, key);
	}

	private static void installIntentHook(ClassLoader loader, SharedPreferences preferences, String key) throws Throwable {
		final Class<?> instrumentation = Class.forName("android.app.Instrumentation", false, loader);
		final XC_MethodHook hook = new XC_MethodHook() {
			@Override protected void beforeHookedMethod(MethodHookParam param) {
				if (!ModuleSettings.readBoolean(preferences, key)) return;
				for (Object arg : param.args) {
					if (!(arg instanceof Intent)) continue;
					final Intent intent = (Intent) arg;
					final ComponentName component = intent.getComponent();
					if (component == null) continue;
					final String className = component.getClassName();
					for (String target : INTENT_TARGETS) {
						if (!target.equals(className)) continue;
						putRawExtras(intent);
						Log.i(TAG, "auto_original intent=" + target);
						break;
					}
				}
			}
		};
		final Set<?> handles = XposedBridge.hookAllMethods(instrumentation, "execStartActivity", hook);
		if (handles.isEmpty()) throw new IllegalStateException("Instrumentation.execStartActivity not found");
	}

	private static void hookOnCreate(ClassLoader loader, String className, SharedPreferences preferences, String key) {
		try {
			final Class<?> clazz = Class.forName(className, false, loader);
			final Method onCreate = findMethod(clazz, "onCreate", Bundle.class);
			if (onCreate == null) return;
			XposedBridge.hookMethod(onCreate, new XC_MethodHook() {
				@Override protected void beforeHookedMethod(MethodHookParam param) {
					if (!ModuleSettings.readBoolean(preferences, key)) return;
					if (!(param.thisObject instanceof Activity)) return;
					final Intent intent = ((Activity) param.thisObject).getIntent();
					if (intent == null) return;
					putRawExtras(intent);
				}
			});
		} catch (Throwable failure) {
			Log.w(TAG, "auto_original onCreate hook unavailable class=" + className + " type=" + failure.getClass().getSimpleName());
		}
	}

	private static void hookOnResume(ClassLoader loader, String className, SharedPreferences preferences, String key) {
		try {
			final Class<?> clazz = Class.forName(className, false, loader);
			final Method onResume = findMethod(clazz, "onResume");
			if (onResume == null) return;
			XposedBridge.hookMethod(onResume, new XC_MethodHook() {
				@Override protected void afterHookedMethod(MethodHookParam param) {
					if (!ModuleSettings.readBoolean(preferences, key)) return;
					if (!(param.thisObject instanceof Activity)) return;
					final Activity activity = (Activity) param.thisObject;
					final View decor = activity.getWindow() == null ? null : activity.getWindow().getDecorView();
					if (decor == null) return;
					final Handler handler = new Handler(Looper.getMainLooper());
					final AtomicBoolean clicked = new AtomicBoolean(false);
					for (long delay : SCAN_DELAYS) {
						handler.postDelayed(() -> {
							if (clicked.get() || decor == null) return;
							if (checkOriginal(decor)) {
								clicked.set(true);
								Log.i(TAG, "auto_original checked view in " + className);
							}
						}, delay);
					}
				}
			});
		} catch (Throwable failure) {
			Log.w(TAG, "auto_original onResume hook unavailable class=" + className + " type=" + failure.getClass().getSimpleName());
		}
	}

	private static void putRawExtras(Intent intent) {
		intent.putExtra(EXTRA_KEY_SEND_RAW_IMAGE, true);
		intent.putExtra(EXTRA_SEND_RAW_IMG, true);
		intent.putExtra(EXTRA_FORCE_SHOW_RAW, true);
	}

	private static Method findMethod(Class<?> clazz, String name, Class<?>... params) {
		for (Class<?> current = clazz; current != null && current != Object.class; current = current.getSuperclass()) {
			try {
				final Method method = current.getDeclaredMethod(name, params);
				method.setAccessible(true);
				return method;
			} catch (NoSuchMethodException ignored) {}
		}
		return null;
	}

	private static boolean checkOriginal(View root) {
		final boolean[] clicked = { false };
		walk(root, 0, clicked);
		return clicked[0];
	}

	private static void walk(View view, int depth, boolean[] clicked) {
		if (clicked[0] || depth > 20) return;
		if (view.getId() != View.NO_ID) {
			String entry = "";
			try {
				entry = view.getResources().getResourceEntryName(view.getId());
			} catch (RuntimeException ignored) {}
			final String lower = entry.toLowerCase(java.util.Locale.ROOT);
			final boolean looksOriginal = (lower.contains("origin") || lower.contains("raw"))
					&& !lower.contains("finder") && !lower.contains("icons") && !lower.contains("creative");
			if (looksOriginal && view.isShown()) {
				final boolean checked = view instanceof Checkable && ((Checkable) view).isChecked();
				if (!checked) {
					view.performClick();
					clicked[0] = true;
					return;
				}
			}
		}
		if (view instanceof ViewGroup) {
			final ViewGroup group = (ViewGroup) view;
			for (int i = 0; i < group.getChildCount(); i++) walk(group.getChildAt(i), depth + 1, clicked);
		}
	}
}
