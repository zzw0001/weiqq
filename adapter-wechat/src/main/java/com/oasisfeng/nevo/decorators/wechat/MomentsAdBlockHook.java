package com.oasisfeng.nevo.decorators.wechat;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.TextView;

import com.oasisfeng.nevo.xposed.compat.XC_MethodHook;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

import io.github.imnotify.core.adapter.AdapterContext;
import io.github.imnotify.core.config.ModuleSettings;

/**
 * Hides advertising cards in the WeChat Moments timeline (ImproveSnsTimelineUI / SnsUserUI).
 * View-layer fallback: locates the timeline WxRecyclerView and collapses item rows that carry an
 * official "广告" / "推广" label. Harmless when no ad rows are present.
 */
final class MomentsAdBlockHook {
	private static final String TAG = "WeChat.Enhance";
	private static final String[] TIMELINE_PAGES = {
			"com.tencent.mm.plugin.sns.ui.improve.ImproveSnsTimelineUI",
			"com.tencent.mm.plugin.sns.ui.SnsUserUI",
	};
	private static final String WX_RECYCLER_VIEW = "com.tencent.mm.view.recyclerview.WxRecyclerView";
	private static final String[] AD_LABELS = { "广告", "推广", "Sponsored", "AD" };
	private static final long[] ATTACH_DELAYS = { 0L, 200L, 800L, 2000L };
	private static final Set<View> ATTACHED_LISTS = Collections.newSetFromMap(new WeakHashMap<>());

	private MomentsAdBlockHook() {}

	static void install(AdapterContext context, SharedPreferences preferences, String key) {
		final boolean[] hooked = { false };
		for (String page : TIMELINE_PAGES) {
			try {
				final Class<?> clazz = Class.forName(page, false, context.classLoader);
				for (String methodName : new String[] { "onCreate", "onResume" }) {
					final Method method = findMethod(clazz, methodName);
					if (method == null) continue;
					XposedBridge.hookMethod(method, new XC_MethodHook() {
						@Override protected void afterHookedMethod(MethodHookParam param) {
							if (!ModuleSettings.readBoolean(preferences, key)) return;
							if (!(param.thisObject instanceof Activity)) return;
							final Activity activity = (Activity) param.thisObject;
							final View decor = activity.getWindow() == null ? null : activity.getWindow().getDecorView();
							if (decor == null) return;
							final Handler handler = new Handler(Looper.getMainLooper());
							for (long delay : ATTACH_DELAYS) {
								handler.postDelayed(() -> attachToTimeline(decor, preferences, key), delay);
							}
						}
					});
					hooked[0] = true;
				}
			} catch (Throwable failure) {
				Log.w(TAG, "moments_ads page unavailable=" + page + " type=" + failure.getClass().getSimpleName());
			}
		}
		Log.i(TAG, "moments_ads hooked=" + hooked[0]);
	}

	private static Method findMethod(Class<?> clazz, String name) {
		for (Class<?> current = clazz; current != null && current != Object.class; current = current.getSuperclass()) {
			for (Method method : current.getDeclaredMethods()) {
				if (!method.getName().equals(name)) continue;
				if ("onCreate".equals(name) && method.getParameterCount() != 1) continue;
				method.setAccessible(true);
				return method;
			}
		}
		return null;
	}

	private static void attachToTimeline(View root, SharedPreferences preferences, String key) {
		final ViewGroup list = findRecycler(root);
		if (list == null) return;
		synchronized (ATTACHED_LISTS) {
			if (!ATTACHED_LISTS.add(list)) return;
		}
		list.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> filterVisibleAds(list, preferences, key));
		list.getViewTreeObserver().addOnGlobalLayoutListener(() -> filterVisibleAds(list, preferences, key));
		list.post(() -> filterVisibleAds(list, preferences, key));
	}

	private static ViewGroup findRecycler(View view) {
		if (view == null) return null;
		if (WX_RECYCLER_VIEW.equals(view.getClass().getName())) return (ViewGroup) view;
		if (view instanceof ViewGroup) {
			final ViewGroup group = (ViewGroup) view;
			for (int i = 0; i < group.getChildCount(); i++) {
				final ViewGroup found = findRecycler(group.getChildAt(i));
				if (found != null) return found;
			}
		}
		return null;
	}

	private static void filterVisibleAds(ViewGroup list, SharedPreferences preferences, String key) {
		if (!ModuleSettings.readBoolean(preferences, key)) return;
		for (int i = 0; i < list.getChildCount(); i++) {
			final View item = list.getChildAt(i);
			if (item == null || item.getVisibility() == View.GONE) continue;
			if (isAdItem(item)) {
				item.setVisibility(View.GONE);
				final ViewGroup.LayoutParams lp = item.getLayoutParams();
				if (lp != null) {
					lp.height = 0;
					if (lp instanceof ViewGroup.MarginLayoutParams) ((ViewGroup.MarginLayoutParams) lp).setMargins(0, 0, 0, 0);
					item.setLayoutParams(lp);
				}
				Log.i(TAG, "moments_ads hidden index=" + i);
			}
		}
	}

	private static boolean isAdItem(View item) {
		final boolean[] ad = { false };
		scanForAdLabel(item, ad, 0);
		return ad[0];
	}

	private static void scanForAdLabel(View view, boolean[] ad, int depth) {
		if (ad[0] || depth > 25) return;
		if (view instanceof TextView) {
			final CharSequence text = ((TextView) view).getText();
			if (text != null) {
				final String value = text.toString().trim();
				for (String label : AD_LABELS) {
					if (label.equals(value)) {
						ad[0] = true;
						return;
					}
				}
			}
		}
		if (view instanceof ViewGroup) {
			final ViewGroup group = (ViewGroup) view;
			for (int i = 0; i < group.getChildCount(); i++) scanForAdLabel(group.getChildAt(i), ad, depth + 1);
		}
	}
}
