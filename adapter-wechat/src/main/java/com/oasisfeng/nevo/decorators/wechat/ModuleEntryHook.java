package com.oasisfeng.nevo.decorators.wechat;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.oasisfeng.nevo.xposed.compat.XC_MethodHook;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.lang.reflect.Method;

import io.github.imnotify.core.adapter.AdapterContext;

/**
 * Minimal plain-text "WQ" entry at the top-right of WeChat's "我" page only. The entry is kept in
 * the window DecorView (so it is clickable above the tab host) and toggled by the MoreTabUI root's
 * visibility on every pre-draw, so it never shows on other tabs.
 */
final class ModuleEntryHook {
	private static final String TAG = "WeChat.Enhance";
	private static final String MORE_TAB_UI = "com.tencent.mm.ui.MoreTabUI";
	private static final String MODULE_ENTRY_TAG = "imnotify_module_entry";
	private static final String MODULE_MAIN_ACTIVITY = "io.github.imnotify.app.ui.MainActivity";
	private static final String FALLBACK_MODULE_PACKAGE = "io.github.imnotify";

	private ModuleEntryHook() {}

	static void install(AdapterContext context) {
		try {
			final Class<?> moreTab = Class.forName(MORE_TAB_UI, false, context.classLoader);
			Method onViewCreated = findMethod(moreTab, "onViewCreated", View.class, Bundle.class);
			if (onViewCreated == null) {
				Log.w(TAG, "module_entry MoreTabUI.onViewCreated not found");
				return;
			}
			onViewCreated.setAccessible(true);
			XposedBridge.hookMethod(onViewCreated, new XC_MethodHook() {
				@Override protected void afterHookedMethod(MethodHookParam param) {
					if (!(param.args[0] instanceof View)) return;
					final View root = (View) param.args[0];
					final Activity activity = findActivity(root.getContext());
					if (activity == null) return;
					final View decor = decorView(activity);
					if (decor == null) return;
					decor.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
						private final android.graphics.Rect visibleRect = new android.graphics.Rect();
						@Override public boolean onPreDraw() {
							try {
								final boolean withinWindow = root.isShown()
										&& root.getGlobalVisibleRect(visibleRect)
										&& visibleRect.width() > 0 && visibleRect.height() > 0;
								if (withinWindow) showOverlay(activity);
								else hideOverlay(activity);
							} catch (Throwable ignored) {}
							return true;
						}
					});
				}
			});
			Log.i(TAG, "module_entry hooked=" + MORE_TAB_UI);
		} catch (Throwable failure) {
			Log.w(TAG, "module_entry unavailable type=" + failure.getClass().getSimpleName());
		}
	}

	private static Method findMethod(Class<?> clazz, String name, Class<?>... params) {
		for (Class<?> current = clazz; current != null && current != Object.class; current = current.getSuperclass()) {
			try {
				return current.getDeclaredMethod(name, params);
			} catch (NoSuchMethodException ignored) {}
		}
		return null;
	}

	private static void showOverlay(Activity activity) {
		final View decor = decorView(activity);
		if (!(decor instanceof ViewGroup)) return;
		final ViewGroup container = (ViewGroup) decor;
		View existing = container.findViewWithTag(MODULE_ENTRY_TAG);
		if (existing == null) {
			existing = createEntry(activity);
			final FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
					ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
					Gravity.TOP | Gravity.END);
			lp.topMargin = statusBarHeight(activity) + dp(activity, 6);
			lp.rightMargin = dp(activity, 16);
			container.addView(existing, lp);
			existing.bringToFront();
			Log.i(TAG, "module_entry shown");
		} else if (existing.getVisibility() != View.VISIBLE) {
			existing.setVisibility(View.VISIBLE);
		}
	}

	private static void hideOverlay(Activity activity) {
		final View decor = decorView(activity);
		if (decor == null) return;
		final View existing = decor.findViewWithTag(MODULE_ENTRY_TAG);
		if (existing != null && existing.getVisibility() != View.GONE) existing.setVisibility(View.GONE);
	}

	private static TextView createEntry(Activity activity) {
		final TextView entry = new TextView(activity);
		entry.setTag(MODULE_ENTRY_TAG);
		entry.setText("WQ");
		entry.setTextColor(0xFF333333);
		entry.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
		entry.setGravity(Gravity.CENTER);
		entry.setPadding(dp(activity, 8), dp(activity, 4), dp(activity, 8), dp(activity, 4));
		entry.setBackground(null);
		entry.setClickable(true);
		entry.setOnClickListener(v -> openModule(activity));
		return entry;
	}

	private static void openModule(Activity activity) {
		try {
			String modulePackage = FALLBACK_MODULE_PACKAGE;
			try {
				final android.content.pm.ApplicationInfo info = XposedBridge.getModuleApplicationInfo();
				if (info != null && info.packageName != null) modulePackage = info.packageName;
			} catch (Throwable ignored) {}
			final Intent intent = new Intent();
			intent.setClassName(modulePackage, MODULE_MAIN_ACTIVITY);
			intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
			activity.startActivity(intent);
			Log.i(TAG, "module_entry opened");
		} catch (Throwable failure) {
			Log.w(TAG, "module_entry open failed type=" + failure.getClass().getSimpleName());
		}
	}

	private static View decorView(Activity activity) {
		final Window window = activity.getWindow();
		return window == null ? null : window.getDecorView();
	}

	private static Activity findActivity(Context context) {
		Context ctx = context;
		for (int i = 0; ctx != null && i < 8; i++) {
			if (ctx instanceof Activity) return (Activity) ctx;
			if (!(ctx instanceof ContextWrapper)) break;
			ctx = ((ContextWrapper) ctx).getBaseContext();
		}
		return null;
	}

	private static int statusBarHeight(Activity activity) {
		final int id = activity.getResources().getIdentifier("status_bar_height", "dimen", "android");
		return id > 0 ? activity.getResources().getDimensionPixelSize(id) : dp(activity, 24);
	}

	private static int dp(Activity activity, int value) {
		return (int) (value * activity.getResources().getDisplayMetrics().density + 0.5f);
	}
}
