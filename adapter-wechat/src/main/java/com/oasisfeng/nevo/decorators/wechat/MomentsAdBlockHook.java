package com.oasisfeng.nevo.decorators.wechat;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.TextView;

import com.oasisfeng.nevo.xposed.compat.XC_MethodHook;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicLong;

import io.github.imnotify.core.adapter.AdapterContext;
import io.github.imnotify.core.config.ModuleSettings;

/**
 * Hides advertising cards in the WeChat Moments timeline (ImproveSnsTimelineUI / SnsUserUI).
 *
 * <p>Anchor fallback chain, each step isolated:
 * <ol>
 *   <li>Native bind filter: hook BaseTimeLineItem bind and collapse rows whose SnsInfo.isAd() is
 *       true (verified 8.0.80 / 8.0.81). This is the stable path and avoids synthetic clicks.</li>
 *   <li>Legacy view anchors: exact "广告/廣告/推广/Sponsored/Sponsored Post/AD" text and the old
 *       {@code kbe} leaf id. Kept for older builds and as a runtime fallback.</li>
 *   <li>New 8.0.81 anchor (version-gated, exact 8.0.81/3240 only): click the visible clickable
 *       "直接关闭" button; if absent, try "关闭该广告" / "关闭此广告" / "关闭广告" and re-check
 *       "直接关闭" once the follow-up dialog/hand-off appears.</li>
 *   <li>Give up without touching normal feed rows and record a diagnostic summary.</li>
 * </ol>
 */
final class MomentsAdBlockHook {
	private static final String TAG = "WeChat.Enhance";
	private static final String[] TIMELINE_PAGES = {
			"com.tencent.mm.plugin.sns.ui.improve.ImproveSnsTimelineUI",
			"com.tencent.mm.plugin.sns.ui.SnsUserUI",
	};
	private static final String WX_RECYCLER_VIEW = "com.tencent.mm.view.recyclerview.WxRecyclerView";
	private static final String BASE_TIMELINE_ITEM = "com.tencent.mm.plugin.sns.ui.item.BaseTimeLineItem";
	private static final String LEGACY_AD_ID_NAME = "kbe";
	private static final String[] LEGACY_AD_LABELS = {
			"广告", "廣告", "推广", "Sponsored", "Sponsored Post", "AD"
	};
	private static final String[] NEW_CLOSE_AD_LABELS = {
			"关闭该广告", "关闭此广告", "关闭广告"
	};
	private static final String[] NEW_DIRECT_CLOSE_LABELS = {
			"直接关闭"
	};
	private static final long[] ATTACH_DELAYS = { 0L, 200L, 800L, 2000L };
	private static final long PAGE_PASS_DELAY_MS = 120L;
	private static final long NEW_ANCHOR_COOLDOWN_MS = 800L;
	private static final long NEW_ANCHOR_FOLLOW_UP_MS = 900L;
	private static final long DIAGNOSTIC_DELAY_MS = 2500L;

	private static final Set<View> ATTACHED_LISTS = Collections.newSetFromMap(new WeakHashMap<>());
	private static final Map<View, RowState> HIDDEN_ROWS = new WeakHashMap<>();
	private static final Map<Activity, PageState> PAGES = new WeakHashMap<>();
	private static final Map<Class<?>, List<Field>> VIEW_FIELDS = new HashMap<>();
	private static final Map<Class<?>, Method> IS_AD_METHODS = new HashMap<>();
	private static final Set<String> VERSION_SKIP_LOGGED = new HashSet<>();
	private static final AtomicLong NATIVE_HIDDEN = new AtomicLong();

	private static volatile boolean sNativeBindHooked;
	private static volatile boolean sWindowHookInstalled;
	private static volatile MomentsAdBlockPolicy.Plan sNativePlan = MomentsAdBlockPolicy.DISABLED;
	private static volatile SharedPreferences sPreferences;
	private static volatile String sPreferenceKey;

	private MomentsAdBlockHook() {}

	static void install(AdapterContext context, SharedPreferences preferences, String key) {
		sPreferences = preferences;
		sPreferenceKey = key;
		final boolean[] hooked = { false };
		final Set<Method> hookedMethods = new HashSet<>();
		for (String page : TIMELINE_PAGES) {
			try {
				final Class<?> clazz = Class.forName(page, false, context.classLoader);
				for (String methodName : new String[] { "onCreate", "onResume" }) {
					final Method method = findMethod(clazz, methodName);
					if (method == null || !hookedMethods.add(method)) continue;
					XposedBridge.hookMethod(method, new XC_MethodHook() {
						@Override protected void afterHookedMethod(MethodHookParam param) {
							try {
								onTimelineLifecycle(param.thisObject, methodName);
							} catch (Throwable failure) {
								Log.w(TAG, "moments_ads lifecycle_failed type=" + failure.getClass().getSimpleName());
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
				if ("onResume".equals(name) && method.getParameterCount() != 0) continue;
				method.setAccessible(true);
				return method;
			}
		}
		return null;
	}

	private static boolean isEnabled() {
		final String key = sPreferenceKey;
		return key != null && ModuleSettings.readBoolean(sPreferences, key);
	}

	private static void onTimelineLifecycle(Object instance, String methodName) {
		if (!(instance instanceof Activity) || !isEnabled()) return;
		final Activity activity = (Activity) instance;
		final String activityName = activity.getClass().getName();
		final WeChatProfileSelector.BuildId build;
		try {
			build = WeChatProfileSelector.BuildId.ofWeChat(activity);
		} catch (Throwable failure) {
			Log.w(TAG, "moments_ads version_unavailable activity=" + activityName
					+ " type=" + failure.getClass().getSimpleName());
			return;
		}
		final MomentsAdBlockPolicy.Plan plan = MomentsAdBlockPolicy.forVersion(build.versionName, build.versionCode);
		final PageState state;
		synchronized (PAGES) {
			PageState found = PAGES.get(activity);
			if (found == null) {
				found = new PageState(activityName);
				PAGES.put(activity, found);
			}
			state = found;
		}
		state.plan = plan;
		state.versionName = build.versionName;
		state.versionCode = build.versionCode;
		if (!plan.allowed) {
			logVersionSkip(activityName, build.versionName, build.versionCode);
			return;
		}
		if ("onResume".equals(methodName)) state.diagnosticsLogged = false;
		if (plan.nativeBindFilter) ensureNativeBindHook(activity.getClassLoader(), plan);
		if (plan.newAnchors) ensureWindowAddHook(activity.getClassLoader());
		final View decor = activity.getWindow() == null ? null : activity.getWindow().getDecorView();
		if (decor == null) return;
		final Activity pageActivity = activity;
		final View pageDecor = decor;

		// The activity decor is only used as a safe fallback root for new-anchor scanning. Older
		// versions still get the legacy label scan even if the native bind hook is unavailable.
		for (long delay : ATTACH_DELAYS) {
			state.handler.postDelayed(() -> {
				try { attachToTimeline(pageActivity, pageDecor, state); }
				catch (Throwable failure) {
					Log.w(TAG, "moments_ads attach_failed type=" + failure.getClass().getSimpleName());
				}
			}, delay);
		}
		state.handler.postDelayed(() -> {
			try { runPagePass(pageActivity, state); }
			catch (Throwable failure) {
				Log.w(TAG, "moments_ads pass_failed type=" + failure.getClass().getSimpleName());
			}
		}, 0L);
		state.handler.postDelayed(() -> logDiagnostics(pageActivity, state), DIAGNOSTIC_DELAY_MS);
	}

	private static void logVersionSkip(String activityName, String versionName, long versionCode) {
		final String key = versionName + "/" + versionCode + "/" + activityName;
		synchronized (VERSION_SKIP_LOGGED) {
			if (!VERSION_SKIP_LOGGED.add(key)) return;
			if (VERSION_SKIP_LOGGED.size() > 32) VERSION_SKIP_LOGGED.clear();
		}
		Log.w(TAG, "moments_ads version_unsupported version=" + versionName + "/" + versionCode
				+ " activity=" + activityName + " action=disabled");
	}

	private static final class PageState {
		final String activityName;
		final Handler handler = new Handler(Looper.getMainLooper());
		MomentsAdBlockPolicy.Plan plan;
		String versionName;
		long versionCode;
		int legacyAdId;
		boolean legacyIdResolved;
		boolean passScheduled;
		boolean diagnosticsLogged;
		boolean legacyLogged;
		int legacyHidden;
		boolean directCloseMatched;
		boolean closeAdMatched;
		long lastAnchorClickAt;
		long lastAnchorScanAt;

		PageState(String activityName) { this.activityName = activityName; }
	}

	// ---------------------------------------------------------------------------------------
	// Primary path: native bind marker filter (BaseTimeLineItem bind + SnsInfo.isAd()).
	// ---------------------------------------------------------------------------------------

	private static synchronized void ensureNativeBindHook(ClassLoader classLoader,
			MomentsAdBlockPolicy.Plan plan) {
		sNativePlan = plan;
		if (sNativeBindHooked) return;
		try {
			final Class<?> itemClass = Class.forName(BASE_TIMELINE_ITEM, false, classLoader);
			final Method bind = findBindMethod(itemClass);
			if (bind == null) {
				Log.w(TAG, "moments_ads native_filter_unavailable reason=bind_method_missing");
				return;
			}
			XposedBridge.hookMethod(bind, new XC_MethodHook() {
				@Override protected void afterHookedMethod(MethodHookParam param) {
					try {
						onTimelineItemBound(param.args);
					} catch (Throwable failure) {
						Log.w(TAG, "moments_ads native_filter_failed type="
								+ failure.getClass().getSimpleName());
					}
				}
			});
			sNativeBindHooked = true;
			Log.i(TAG, "moments_ads native_filter_ready method=" + bind.getName());
		} catch (Throwable failure) {
			Log.w(TAG, "moments_ads native_filter_unavailable type=" + failure.getClass().getSimpleName());
		}
	}

	/** Finds the bulk bind method by stable parameter shape, independent of obfuscated arg classes. */
	private static Method findBindMethod(Class<?> itemClass) {
		for (Method method : itemClass.getDeclaredMethods()) {
			if (method.getReturnType() != void.class || method.getParameterCount() != 7) continue;
			final Class<?>[] parameters = method.getParameterTypes();
			if (parameters[1] != int.class || parameters[4] != int.class) continue;
			if (!parameters[0].getName().contains("BaseViewHolder")) continue;
			if (!parameters[2].getName().endsWith(".storage.SnsInfo")) continue;
			if (!parameters[3].getName().endsWith(".protobuf.TimeLineObject")) continue;
			method.setAccessible(true);
			return method;
		}
		return null;
	}

	private static void onTimelineItemBound(Object[] args) {
		if (args == null || args.length < 7 || !isEnabled()) return;
		final MomentsAdBlockPolicy.Plan plan = sNativePlan;
		if (plan == null || !plan.allowed || !plan.nativeBindFilter) return;
		final Object holder = args[0];
		final Object snsInfo = args[2];
		final Object model = args[6];
		final boolean ad = isAdSnsInfo(snsInfo, model);
		if (ad) {
			final View row = findRowView(holder);
			if (row == null) {
				Log.w(TAG, "moments_ads native_filter_miss reason=row_view_missing");
				return;
			}
			hideRow(row, "native");
			final long total = NATIVE_HIDDEN.incrementAndGet();
			Log.i(TAG, "moments_ads hidden=1 anchor=native_bind total=" + total);
			return;
		}
		// Recycled item view: undo any hide we applied when this row was previously an ad.
		if (!hasHiddenRows()) return;
		final View row = findRowView(holder);
		if (row != null) restoreRow(row, null);
	}

	private static boolean isAdSnsInfo(Object snsInfo, Object model) {
		try {
			if (snsInfo != null) {
				final Method method = isAdMethod(snsInfo.getClass());
				if (method != null) {
					final Object result = method.invoke(snsInfo);
					if (Boolean.TRUE.equals(result)) return true;
				}
			}
			if (model != null) {
				for (Field field : model.getClass().getDeclaredFields()) {
					if (Modifier.isStatic(field.getModifiers())) continue;
					try {
						if (field.getType().getName().endsWith(".storage.ADInfo")) {
							field.setAccessible(true);
							if (field.get(model) != null) return true;
						}
						if (field.getType() == boolean.class && "p".equals(field.getName())) {
							field.setAccessible(true);
							if (field.getBoolean(model)) return true;
						}
					} catch (Throwable ignored) {}
				}
			}
		} catch (Throwable ignored) {}
		return false;
	}

	private static Method isAdMethod(Class<?> snsInfoClass) {
		synchronized (IS_AD_METHODS) {
			if (IS_AD_METHODS.containsKey(snsInfoClass)) return IS_AD_METHODS.get(snsInfoClass);
			Method result = null;
			try {
				Method method = snsInfoClass.getMethod("isAd");
				if (method.getReturnType() == boolean.class && Modifier.isPublic(method.getModifiers())) {
					method.setAccessible(true);
					result = method;
				}
			} catch (Throwable ignored) {}
			IS_AD_METHODS.put(snsInfoClass, result);
			return result;
		}
	}

	private static List<Field> viewFields(Class<?> holderClass) {
		synchronized (VIEW_FIELDS) {
			final List<Field> cached = VIEW_FIELDS.get(holderClass);
			if (cached != null) return cached;
			final List<Field> fields = new ArrayList<>();
			for (Class<?> current = holderClass; current != null && current != Object.class;
					current = current.getSuperclass()) {
				for (Field field : current.getDeclaredFields()) {
					if (Modifier.isStatic(field.getModifiers())) continue;
					if (!View.class.isAssignableFrom(field.getType())) continue;
					try {
						field.setAccessible(true);
						fields.add(field);
					} catch (Throwable ignored) {}
				}
			}
			VIEW_FIELDS.put(holderClass, fields);
			return fields;
		}
	}

	private static View findRowView(Object holder) {
		if (holder == null) return null;
		final List<Field> fields = viewFields(holder.getClass());
		// Prefer the root view directly attached to the timeline RecyclerView.
		for (Field field : fields) {
			try {
				final Object value = field.get(holder);
				if (!(value instanceof View)) continue;
				final View view = (View) value;
				if (isDirectRecyclerChild(view)) return view;
			} catch (Throwable ignored) {}
		}
		// Fallback for a wrapper between the row root and the RecyclerView.
		for (Field field : fields) {
			try {
				final Object value = field.get(holder);
				if (!(value instanceof View)) continue;
				final View row = ascendToRecyclerChild((View) value);
				if (row != null) return row;
			} catch (Throwable ignored) {}
		}
		return null;
	}

	private static boolean isDirectRecyclerChild(View view) {
		final ViewParent parent = view.getParent();
		return parent instanceof View && isRecyclerLike((View) parent);
	}

	private static View ascendToRecyclerChild(View view) {
		View current = view;
		while (current != null) {
			final ViewParent parent = current.getParent();
			if (!(parent instanceof View)) return null;
			if (isRecyclerLike((View) parent)) return current;
			current = (View) parent;
		}
		return null;
	}

	private static boolean isRecyclerLike(View view) {
		if (view == null) return false;
		final String name = view.getClass().getName();
		return WX_RECYCLER_VIEW.equals(name) || name.endsWith("RecyclerView")
				|| name.endsWith(".WxRecyclerView") || name.contains("RecyclerView");
	}

	// ---------------------------------------------------------------------------------------
	// Row collapse/restore and legacy label anchors.
	// ---------------------------------------------------------------------------------------

	private static final class RowState {
		final String source;
		final int visibility;
		final int height;
		final int left, top, right, bottom;
		final boolean margins;

		RowState(String source, View row) {
			this.source = source;
			this.visibility = row.getVisibility();
			final ViewGroup.LayoutParams lp = row.getLayoutParams();
			this.height = lp == null ? 0 : lp.height;
			if (lp instanceof ViewGroup.MarginLayoutParams) {
				final ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) lp;
				this.left = mlp.leftMargin;
				this.top = mlp.topMargin;
				this.right = mlp.rightMargin;
				this.bottom = mlp.bottomMargin;
				this.margins = true;
			} else {
				this.left = this.top = this.right = this.bottom = 0;
				this.margins = false;
			}
		}
	}

	private static void hideRow(View row, String source) {
		if (row == null) return;
		synchronized (HIDDEN_ROWS) {
			if (!HIDDEN_ROWS.containsKey(row)) HIDDEN_ROWS.put(row, new RowState(source, row));
		}
		try {
			if (row.getVisibility() != View.GONE) row.setVisibility(View.GONE);
			final ViewGroup.LayoutParams lp = row.getLayoutParams();
			if (lp != null) {
				boolean changed = false;
				if (lp.height != 0) { lp.height = 0; changed = true; }
				if (lp instanceof ViewGroup.MarginLayoutParams) {
					final ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) lp;
					if (mlp.leftMargin != 0 || mlp.topMargin != 0 || mlp.rightMargin != 0 || mlp.bottomMargin != 0) {
						mlp.setMargins(0, 0, 0, 0);
						changed = true;
					}
				}
				if (changed) row.setLayoutParams(lp);
			}
		} catch (Throwable ignored) {}
	}

	private static void restoreRow(View row, String sourceFilter) {
		if (row == null) return;
		final RowState state;
		synchronized (HIDDEN_ROWS) {
			final RowState existing = HIDDEN_ROWS.get(row);
			if (existing == null) return;
			if (sourceFilter != null && !sourceFilter.equals(existing.source)) return;
			HIDDEN_ROWS.remove(row);
			state = existing;
		}
		try {
			if (row.getVisibility() == View.GONE && state.visibility != View.GONE) {
				row.setVisibility(state.visibility == View.INVISIBLE ? View.INVISIBLE : View.VISIBLE);
			}
			final ViewGroup.LayoutParams lp = row.getLayoutParams();
			if (lp != null) {
				lp.height = state.height;
				if (state.margins && lp instanceof ViewGroup.MarginLayoutParams) {
					((ViewGroup.MarginLayoutParams) lp).setMargins(state.left, state.top, state.right, state.bottom);
				}
				row.setLayoutParams(lp);
			}
		} catch (Throwable ignored) {}
	}

	private static boolean hasHiddenRows() {
		synchronized (HIDDEN_ROWS) { return !HIDDEN_ROWS.isEmpty(); }
	}

	private static boolean isTrackedHidden(View row) {
		synchronized (HIDDEN_ROWS) { return HIDDEN_ROWS.containsKey(row); }
	}

	// ---------------------------------------------------------------------------------------
	// Activity attachment and page passes.
	// ---------------------------------------------------------------------------------------

	private static void attachToTimeline(Activity activity, View decor, PageState state) {
		if (!isEnabled() || activity.isFinishing() || activity.isDestroyed()) return;
		if (state.plan == null || !state.plan.allowed) return;
		final ViewGroup list = findRecycler(decor);
		if (list == null) return;
		boolean first;
		synchronized (ATTACHED_LISTS) { first = ATTACHED_LISTS.add(list); }
		if (first) {
			list.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> schedulePagePass(activity, state));
			list.getViewTreeObserver().addOnGlobalLayoutListener(() -> schedulePagePass(activity, state));
			list.getViewTreeObserver().addOnScrollChangedListener(() -> schedulePagePass(activity, state));
			list.post(() -> schedulePagePass(activity, state));
		}
		schedulePagePass(activity, state);
	}

	private static ViewGroup findRecycler(View view) {
		if (view == null) return null;
		if (view instanceof ViewGroup && isRecyclerLike(view)) return (ViewGroup) view;
		if (view instanceof ViewGroup) {
			final ViewGroup group = (ViewGroup) view;
			for (int i = 0; i < group.getChildCount(); i++) {
				final ViewGroup found = findRecycler(group.getChildAt(i));
				if (found != null) return found;
			}
		}
		return null;
	}

	private static void schedulePagePass(Activity activity, PageState state) {
		if (state.passScheduled) return;
		state.passScheduled = true;
		state.handler.postDelayed(() -> {
			state.passScheduled = false;
			try {
				runPagePass(activity, state);
			} catch (Throwable failure) {
				Log.w(TAG, "moments_ads pass_failed type=" + failure.getClass().getSimpleName());
			}
		}, PAGE_PASS_DELAY_MS);
	}

	private static void runPagePass(Activity activity, PageState state) {
		if (!isEnabled() || activity.isFinishing() || activity.isDestroyed()) return;
		final MomentsAdBlockPolicy.Plan plan = state.plan;
		if (plan == null || !plan.allowed) return;
		final View decor = activity.getWindow() == null ? null : activity.getWindow().getDecorView();
		if (decor == null) return;
		boolean legacyHit = false;
		if (plan.legacyAnchors) {
			final ViewGroup list = findRecycler(decor);
			if (list != null) {
				if (!state.legacyIdResolved) {
					state.legacyAdId = resolveId(activity, LEGACY_AD_ID_NAME);
					state.legacyIdResolved = true;
				}
				legacyHit = filterVisibleAds(list, state);
			}
		}
		// Previous step succeeded: do not run the click fallback on this pass.
		if (!legacyHit && plan.newAnchors) tryNewAnchors(activity, state);
	}

	/** Returns true when at least one legacy/native row matched or was already hidden. */
	private static boolean filterVisibleAds(ViewGroup list, PageState state) {
		boolean any = false;
		for (int i = 0; i < list.getChildCount(); i++) {
			final View item = list.getChildAt(i);
			if (item == null) continue;
			try {
				final boolean tracked = isTrackedHidden(item);
				if (item.getVisibility() == View.GONE && !tracked) continue;
				final boolean ad = isLegacyAdItem(item, state.legacyAdId);
				if (ad) {
					hideRow(item, "legacy");
					state.legacyHidden++;
					any = true;
					if (!state.legacyLogged) {
						state.legacyLogged = true;
						Log.i(TAG, "moments_ads hidden=1 anchor=legacy_labels");
					}
				} else if (tracked) {
					// Same recycle safety as the native path: only undo our own label hide.
					restoreRow(item, "legacy");
				}
			} catch (Throwable failure) {
				Log.w(TAG, "moments_ads legacy_step_failed type=" + failure.getClass().getSimpleName());
			}
		}
		return any;
	}

	private static int resolveId(Context context, String name) {
		try {
			final int id = context.getResources().getIdentifier(name, "id", "com.tencent.mm");
			return Math.max(id, 0);
		} catch (Throwable ignored) {
			return 0;
		}
	}

	private static boolean isLegacyAdItem(View item, int legacyAdId) {
		final boolean[] matched = { false };
		scanLegacyAnchors(item, matched, legacyAdId, 0);
		return matched[0];
	}

	private static void scanLegacyAnchors(View view, boolean[] matched, int legacyAdId, int depth) {
		if (view == null || matched[0] || depth > 30) return;
		try {
			if (view instanceof TextView) {
				final CharSequence text = ((TextView) view).getText();
				if (text != null) {
					final String value = text.toString().trim();
					for (String label : LEGACY_AD_LABELS) {
						if (label.equals(value)) {
							matched[0] = true;
							return;
						}
					}
				}
			}
			// Old kbe id is kept only for leaf/ad-label views. In 8.0.80/8.0.81 kbe is a generic
			// feed header container (ViewGroup), so matching it blindly would hide normal posts.
			if (legacyAdId != 0 && view.getId() == legacyAdId && !(view instanceof ViewGroup)) {
				matched[0] = true;
				return;
			}
			if (view instanceof ViewGroup) {
				final ViewGroup group = (ViewGroup) view;
				for (int i = 0; i < group.getChildCount(); i++) {
					try {
						scanLegacyAnchors(group.getChildAt(i), matched, legacyAdId, depth + 1);
					} catch (Throwable ignored) {}
					if (matched[0]) return;
				}
			}
		} catch (Throwable ignored) {}
	}

	// ---------------------------------------------------------------------------------------
	// New 8.0.81 anchor: click the visible/clickable close chain end ("直接关闭").
	// ---------------------------------------------------------------------------------------

	private static synchronized void ensureWindowAddHook(ClassLoader classLoader) {
		if (sWindowHookInstalled) return;
		try {
			final Class<?> wmg = Class.forName("android.view.WindowManagerGlobal", false, classLoader);
			XposedBridge.hookAllMethods(wmg, "addView", new XC_MethodHook() {
				@Override protected void afterHookedMethod(MethodHookParam param) {
					try {
						if (param.args == null || param.args.length == 0) return;
						if (param.args[0] instanceof View) onWindowRootAdded((View) param.args[0]);
					} catch (Throwable ignored) {}
				}
			});
			sWindowHookInstalled = true;
			Log.i(TAG, "moments_ads window_hook_ready");
		} catch (Throwable failure) {
			Log.w(TAG, "moments_ads window_hook_unavailable type=" + failure.getClass().getSimpleName());
		}
	}

	private static void onWindowRootAdded(View root) {
		if (!isEnabled() || root == null) return;
		final List<Activity> activities = new ArrayList<>();
		final List<PageState> states = new ArrayList<>();
		synchronized (PAGES) {
			for (Map.Entry<Activity, PageState> entry : PAGES.entrySet()) {
				final PageState state = entry.getValue();
				if (state == null || state.plan == null || !state.plan.newAnchors) continue;
				activities.add(entry.getKey());
				states.add(state);
			}
		}
		for (int i = 0; i < activities.size(); i++) {
			final Activity activity = activities.get(i);
			final PageState state = states.get(i);
			// Let the new window finish attaching/measuring before matching its visible text.
			state.handler.postDelayed(() -> {
				try { tryNewAnchors(activity, state); }
				catch (Throwable failure) {
					Log.w(TAG, "moments_ads new_anchor_failed type=" + failure.getClass().getSimpleName());
				}
			}, PAGE_PASS_DELAY_MS);
		}
	}

	private static void tryNewAnchors(Activity activity, PageState state) {
		if (!isEnabled() || activity.isFinishing() || activity.isDestroyed()) return;
		if (state.plan == null || !state.plan.newAnchors) return;
		final long now = SystemClock.uptimeMillis();
		if (now - state.lastAnchorClickAt < NEW_ANCHOR_COOLDOWN_MS) return;
		if (now - state.lastAnchorScanAt < 250L) return;
		state.lastAnchorScanAt = now;

		final List<View> roots = currentRoots(activity);
		if (roots.isEmpty()) return;

		// Step 2a: terminal "直接关闭" button, constrained to clickable + visibleToUser.
		View target = findVisibleClickableText(roots, NEW_DIRECT_CLOSE_LABELS);
		if (target != null) {
			final boolean clicked = safeClick(target);
			state.lastAnchorClickAt = SystemClock.uptimeMillis();
			if (clicked) {
				state.directCloseMatched = true;
				Log.i(TAG, "moments_ads new_anchor=direct_close clicked=true");
				return;
			}
			Log.w(TAG, "moments_ads new_anchor=direct_close clicked=false");
			// Click invalid: fall through to the independent close-ad step.
		}

		// Step 2b: "关闭该广告" / "关闭广告" then re-check "直接关闭" independently.
		target = findVisibleClickableText(roots, NEW_CLOSE_AD_LABELS);
		if (target != null) {
			final boolean clicked = safeClick(target);
			state.lastAnchorClickAt = SystemClock.uptimeMillis();
			if (clicked) {
				state.closeAdMatched = true;
				Log.i(TAG, "moments_ads new_anchor=close_ad clicked=true");
				state.handler.postDelayed(() -> {
					try { tryNewAnchors(activity, state); }
					catch (Throwable failure) {
						Log.w(TAG, "moments_ads new_anchor_failed type=" + failure.getClass().getSimpleName());
					}
				}, NEW_ANCHOR_FOLLOW_UP_MS);
				return;
			}
			Log.w(TAG, "moments_ads new_anchor=close_ad clicked=false");
		}
	}

	private static List<View> currentRoots(Activity activity) {
		final List<View> roots = new ArrayList<>();
		final IdentityHashMap<View, Boolean> seen = new IdentityHashMap<>();
		try {
			final View decor = activity.getWindow() == null ? null : activity.getWindow().getDecorView();
			if (decor != null) { roots.add(decor); seen.put(decor, Boolean.TRUE); }
		} catch (Throwable ignored) {}
		try {
			final Class<?> wmg = Class.forName("android.view.WindowManagerGlobal");
			final Method getInstance = wmg.getMethod("getInstance");
			final Object instance = getInstance.invoke(null);
			if (instance != null) {
				boolean added = false;
				for (String methodName : new String[] { "getRootViews", "getWindowViews" }) {
					try {
						final Method method = wmg.getDeclaredMethod(methodName);
						method.setAccessible(true);
						added |= addRoots(roots, seen, method.invoke(instance));
						if (added) break;
					} catch (Throwable ignored) {}
				}
				if (!added) {
					try {
						final Field views = wmg.getDeclaredField("mViews");
						views.setAccessible(true);
						addRoots(roots, seen, views.get(instance));
					} catch (Throwable ignored) {}
				}
			}
		} catch (Throwable ignored) {}
		return roots;
	}

	private static boolean addRoots(List<View> roots, IdentityHashMap<View, Boolean> seen, Object value) {
		if (value == null) return false;
		boolean added = false;
		if (value instanceof Iterable) {
			for (Object item : (Iterable<?>) value) {
				if (!(item instanceof View)) continue;
				final View view = (View) item;
				if (seen.put(view, Boolean.TRUE) == null) { roots.add(view); added = true; }
			}
		} else if (value instanceof Object[]) {
			for (Object item : (Object[]) value) {
				if (!(item instanceof View)) continue;
				final View view = (View) item;
				if (seen.put(view, Boolean.TRUE) == null) { roots.add(view); added = true; }
			}
		}
		return added;
	}

	private static View findVisibleClickableText(List<View> roots, String[] labels) {
		for (View root : roots) {
			final View found = findVisibleClickableText(root, labels, 0);
			if (found != null) return found;
		}
		return null;
	}

	private static View findVisibleClickableText(View view, String[] labels, int depth) {
		if (view == null || depth > 40) return null;
		try {
			if (view instanceof TextView) {
				final TextView textView = (TextView) view;
				if (textView.isClickable() && textView.isEnabled() && isVisibleToUser(textView)) {
					final CharSequence text = textView.getText();
					if (text != null) {
						final String value = text.toString().trim();
						for (String label : labels) {
							if (label.equals(value)) return textView;
						}
					}
				}
			}
			if (view instanceof ViewGroup) {
				final ViewGroup group = (ViewGroup) view;
				for (int i = 0; i < group.getChildCount(); i++) {
					try {
						final View found = findVisibleClickableText(group.getChildAt(i), labels, depth + 1);
						if (found != null) return found;
					} catch (Throwable ignored) {}
				}
			}
		} catch (Throwable ignored) {}
		return null;
	}

	private static boolean isVisibleToUser(View view) {
		if (view == null || !view.isShown() || view.getVisibility() != View.VISIBLE) return false;
		if (view.getWidth() <= 0 || view.getHeight() <= 0 || view.getAlpha() <= 0f) return false;
		try {
			if (view.getWindowVisibility() != View.VISIBLE) return false;
		} catch (Throwable ignored) {}
		try {
			final Rect rect = new Rect();
			return view.getGlobalVisibleRect(rect) && !rect.isEmpty();
		} catch (Throwable ignored) {
			return true;
		}
	}

	private static boolean safeClick(View view) {
		try {
			return view != null && view.performClick();
		} catch (Throwable failure) {
			return false;
		}
	}

	// ---------------------------------------------------------------------------------------
	// Diagnostics.
	// ---------------------------------------------------------------------------------------

	private static void logDiagnostics(Activity activity, PageState state) {
		if (!isEnabled() || state.diagnosticsLogged) return;
		if (state.plan == null || !state.plan.allowed) return;
		state.diagnosticsLogged = true;
		if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
		final long nativeHidden = NATIVE_HIDDEN.get();
		final boolean anyAnchor = state.legacyHidden > 0 || state.directCloseMatched
				|| state.closeAdMatched || nativeHidden > 0;
		final String summary = "version=" + state.versionName + "/" + state.versionCode
				+ " activity=" + state.activityName
				+ " legacyHidden=" + state.legacyHidden
				+ " nativeHidden=" + nativeHidden
				+ " directClose=" + state.directCloseMatched
				+ " closeAd=" + state.closeAdMatched
				+ " plan={" + state.plan.summary() + "}";
		if (anyAnchor) {
			Log.i(TAG, "moments_ads summary " + summary);
		} else {
			Log.w(TAG, "moments_ads no_anchor " + summary + " matchSummary=all_anchors_missed");
		}
	}
}
