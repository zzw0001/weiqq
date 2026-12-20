package com.oasisfeng.nevo.decorators.wechat;

import android.content.SharedPreferences;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.ListView;
import android.widget.TextView;

import com.oasisfeng.nevo.xposed.compat.XC_MethodHook;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.lang.reflect.Method;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import io.github.imnotify.core.adapter.AdapterContext;
import io.github.imnotify.core.config.ModuleSettings;

/**
 * Hides selected rows on WeChat's "我" (MoreTabUI) page. Each entry is individually configurable
 * through module settings: 收藏 / 朋友圈 / 作品(视频号) / 小店与卡包 / 表情.
 */
final class SlimMePageHook {
	private static final String TAG = "WeChat.Enhance";
	private static final String MORE_TAB_UI = "com.tencent.mm.ui.MoreTabUI";
	private static final Set<ViewGroup> ATTACHED_ROOTS = Collections.newSetFromMap(new WeakHashMap<>());
	private static final Map<View, String> HIDDEN_ROWS = Collections.synchronizedMap(new WeakHashMap<>());

	private SlimMePageHook() {}

	static void install(AdapterContext context, SharedPreferences preferences, String key) throws Throwable {
		final Class<?> moreTab = Class.forName(MORE_TAB_UI, false, context.classLoader);
		Method onViewCreated = null;
		for (Class<?> current = moreTab; current != null && current != Object.class; current = current.getSuperclass()) {
			try {
				onViewCreated = current.getDeclaredMethod("onViewCreated", View.class, Bundle.class);
				break;
			} catch (NoSuchMethodException ignored) {}
		}
		if (onViewCreated == null) throw new NoSuchMethodException("MoreTabUI.onViewCreated");
		onViewCreated.setAccessible(true);
		XposedBridge.hookMethod(onViewCreated, new XC_MethodHook() {
			@Override protected void afterHookedMethod(MethodHookParam param) {
				if (!ModuleSettings.readBoolean(preferences, key)) return;
				if (!(param.args[0] instanceof ViewGroup)) return;
				final ViewGroup root = (ViewGroup) param.args[0];
				installLayoutListener(root, preferences, key);
				root.post(() -> applyRules(root, preferences, key));
			}
		});
		Log.i(TAG, "slim_me_page hooked=" + MORE_TAB_UI + ".onViewCreated");
	}

	private static void installLayoutListener(ViewGroup root, SharedPreferences preferences, String key) {
		if (!ATTACHED_ROOTS.add(root)) return;
		root.getViewTreeObserver().addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
			@Override public void onGlobalLayout() {
				if (ModuleSettings.readBoolean(preferences, key)) applyRules(root, preferences, key);
			}
		});
	}

	private static Set<String> selectedLabels(SharedPreferences preferences) {
		final Set<String> targets = new LinkedHashSet<>();
		if (ModuleSettings.readBoolean(preferences, ModuleSettings.KEY_WX_SLIM_ME_FAVORITES)) targets.add("收藏");
		if (ModuleSettings.readBoolean(preferences, ModuleSettings.KEY_WX_SLIM_ME_MOMENTS)) targets.add("朋友圈");
		if (ModuleSettings.readBoolean(preferences, ModuleSettings.KEY_WX_SLIM_ME_FINDER)) {
			targets.add("视频号");
			targets.add("视频号和公众号");
			targets.add("作品");
		}
		if (ModuleSettings.readBoolean(preferences, ModuleSettings.KEY_WX_SLIM_ME_CARDS)) {
			targets.add("卡包");
			targets.add("小店与卡包");
		}
		if (ModuleSettings.readBoolean(preferences, ModuleSettings.KEY_WX_SLIM_ME_EMOJI)) targets.add("表情");
		return targets;
	}

	private static void applyRules(View view, SharedPreferences preferences, String key) {
		final Set<String> targets = selectedLabels(preferences);
		// Restore rows whose option was turned off since the last layout pass.
		synchronized (HIDDEN_ROWS) {
			for (Map.Entry<View, String> entry : new LinkedHashMap<>(HIDDEN_ROWS).entrySet()) {
				if (targets.contains(entry.getValue())) continue;
				restoreRow(entry.getKey());
				HIDDEN_ROWS.remove(entry.getKey());
			}
		}
		if (!ModuleSettings.readBoolean(preferences, key)) {
			synchronized (HIDDEN_ROWS) {
				for (View row : new LinkedHashMap<>(HIDDEN_ROWS).keySet()) restoreRow(row);
				HIDDEN_ROWS.clear();
			}
			return;
		}
		if (view instanceof TextView) {
			final CharSequence value = ((TextView) view).getText();
			if (value != null) {
				final String label = value.toString().trim();
				if (targets.contains(label)) hideRow((TextView) view, label);
			}
		} else if (view instanceof ViewGroup) {
			final ViewGroup group = (ViewGroup) view;
			for (int i = 0; i < group.getChildCount(); i++) applyRules(group.getChildAt(i), preferences, key);
		}
	}

	private static void hideRow(TextView label, String text) {
		final View container = findRowContainer(label);
		if (container == null) return;
		HIDDEN_ROWS.put(container, text);
		if (container.getVisibility() == View.GONE && container.getLayoutParams() != null
				&& container.getLayoutParams().height == 1) return;
		container.setVisibility(View.GONE);
		container.setMinimumHeight(0);
		container.setPadding(0, 0, 0, 0);
		final ViewGroup.LayoutParams params = container.getLayoutParams();
		if (params != null) {
			params.height = 1;
			if (params instanceof ViewGroup.MarginLayoutParams) {
				((ViewGroup.MarginLayoutParams) params).setMargins(0, 0, 0, 0);
			}
			container.setLayoutParams(params);
		}
		hidePreviousDivider(container);
		final ViewParent parent = container.getParent();
		if (parent instanceof View) ((View) parent).requestLayout();
	}

	private static void restoreRow(View container) {
		if (container == null) return;
		container.setVisibility(View.VISIBLE);
		final ViewGroup.LayoutParams params = container.getLayoutParams();
		if (params != null && params.height == 1) {
			params.height = ViewGroup.LayoutParams.WRAP_CONTENT;
			container.setLayoutParams(params);
		}
		final ViewParent parent = container.getParent();
		if (parent instanceof View) ((View) parent).requestLayout();
	}

	private static View findRowContainer(View view) {
		View current = view;
		while (true) {
			final ViewParent parent = current.getParent();
			if (!(parent instanceof ViewGroup)) return null;
			if (parent instanceof ListView
					|| "androidx.recyclerview.widget.RecyclerView".equals(parent.getClass().getName())) return current;
			current = (View) parent;
		}
	}

	private static void hidePreviousDivider(View container) {
		final ViewParent parent = container.getParent();
		if (!(parent instanceof ViewGroup)) return;
		final ViewGroup group = (ViewGroup) parent;
		final int index = group.indexOfChild(container);
		if (index <= 0) return;
		final View previous = group.getChildAt(index - 1);
		if (previous instanceof TextView) return;
		final float density = previous.getResources().getDisplayMetrics().density;
		final int measuredHeight = previous.getHeight();
		if (measuredHeight <= 0 || measuredHeight >= 30f * density) return;
		previous.setVisibility(View.GONE);
		final ViewGroup.LayoutParams params = previous.getLayoutParams();
		if (params != null) {
			params.height = 1;
			previous.setLayoutParams(params);
		}
	}
}
