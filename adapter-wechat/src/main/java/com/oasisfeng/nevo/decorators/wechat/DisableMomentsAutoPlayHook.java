package com.oasisfeng.nevo.decorators.wechat;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.RelativeLayout;

import com.oasisfeng.nevo.xposed.compat.XC_MethodHook;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.lang.reflect.Method;

import io.github.imnotify.core.adapter.AdapterContext;
import io.github.imnotify.core.config.ModuleSettings;

/**
 * Stops WeChat Moments timeline videos from auto-playing on scroll (8.0.80 unobfuscated video views,
 * mirroring wcx DisableVideosAutoPlay). Playback is allowed on full-screen player pages and when the
 * user just tapped (900ms window).
 */
final class DisableMomentsAutoPlayHook {
	private static final String TAG = "WeChat.Enhance";
	private static final String[] VIDEO_CLASSES = {
			"com.tencent.mm.plugin.sns.ui.OnlineVideoView",
			"com.tencent.mm.plugin.sns.ui.video.SnsTimelineVideoView",
			"com.tencent.mm.plugin.sns.ad.timeline.video.online.CardOnlineVideoView",
	};
	private static final String[] PLAYER_PAGES = {
			"SnsOnlineVideoActivity", "SnsGalleryUI", "SnsVideoDetailUI", "SnsImageViewUI",
	};
	private static final long TAP_WINDOW_MS = 900L;
	private static final int TAP_SLOP_PX = 30;
	private static final long TAP_MAX_MS = 400L;
	private static final int BADGE_TAG = 0x7E0BA9D1;
	private static final int BADGE_SIZE_DP = 44;
	private static volatile long sLastTapAt;
	private static volatile Class<?>[] sVideoClasses = new Class<?>[0];

	private DisableMomentsAutoPlayHook() {}

	static void install(AdapterContext context, SharedPreferences preferences, String key) {
		final ClassLoader loader = context.classLoader;
		int installed = 0;
		final java.util.List<Class<?>> found = new java.util.ArrayList<>();
		for (String name : VIDEO_CLASSES) {
			try {
				found.add(Class.forName(name, false, loader));
			} catch (Throwable failure) {
				Log.w(TAG, "moments_autoplay class missing=" + name);
			}
		}
		sVideoClasses = found.toArray(new Class<?>[0]);

		try {
			final Method performClick = View.class.getDeclaredMethod("performClick");
			XposedBridge.hookMethod(performClick, new XC_MethodHook() {
				@Override protected void beforeHookedMethod(MethodHookParam param) {
					if (!ModuleSettings.readBoolean(preferences, key)) return;
					if (!(param.thisObject instanceof View)) return;
					final View clicked = (View) param.thisObject;
					final Context ctx = clicked.getContext();
					// Ignore taps inside the full-screen player (back button, controls) and any
					// non-video UI: only a tap on the feed video itself may grant playback.
					if (isPlayerPage(ctx)) return;
					if (!isInsideVideoView(clicked)) return;
					sLastTapAt = SystemClock.elapsedRealtime();
				}
			});
		} catch (Throwable failure) {
			Log.w(TAG, "moments_autoplay performClick hook unavailable type=" + failure.getClass().getSimpleName());
		}

		for (Class<?> clazz : found) {
			hookTouch(clazz, preferences, key);
			for (Method method : clazz.getDeclaredMethods()) {
				if (method.getParameterCount() != 0) continue;
				final String methodName = method.getName();
				final Class<?> returnType = method.getReturnType();
				if ("K".equals(methodName) && returnType == void.class) {
					if (hookResume(method, preferences, key, false)) installed++;
				} else if ("J".equals(methodName) && returnType == boolean.class) {
					if (hookResume(method, preferences, key, true)) installed++;
				} else if ("onPrepared".equals(methodName) && returnType == void.class) {
					if (hookPrepared(method, preferences, key)) installed++;
				} else if ("F".equals(methodName) && returnType == void.class) {
					if (hookPaused(method, preferences, key)) installed++;
				}
			}
		}
		// Returning from the full-screen player (or back to WeChat) must never inherit a stale
		// "user just tapped" window: reset it whenever the timeline page resumes.
		for (String page : new String[] {
				"com.tencent.mm.plugin.sns.ui.improve.ImproveSnsTimelineUI",
				"com.tencent.mm.plugin.sns.ui.SnsUserUI",
		}) {
			try {
				final Class<?> pageClass = Class.forName(page, false, loader);
				Method resume = null;
				for (Class<?> current = pageClass; current != null && current != Object.class; current = current.getSuperclass()) {
					try {
						resume = current.getDeclaredMethod("onResume");
						break;
					} catch (NoSuchMethodException ignored) {}
				}
				if (resume != null) {
					resume.setAccessible(true);
					XposedBridge.hookMethod(resume, new XC_MethodHook() {
						@Override protected void afterHookedMethod(MethodHookParam param) {
							sLastTapAt = 0L;
						}
					});
				}
			} catch (Throwable ignored) {}
		}
		Log.i(TAG, "moments_autoplay hooked_points=" + installed);
	}

	private static boolean hookResume(Method method, SharedPreferences preferences, String key, boolean booleanResult) {
		try {
			method.setAccessible(true);
			XposedBridge.hookMethod(method, new XC_MethodHook() {
				@Override protected void beforeHookedMethod(MethodHookParam param) {
					if (!ModuleSettings.readBoolean(preferences, key)) return;
					if (!(param.thisObject instanceof View)) return;
					final View view = (View) param.thisObject;
					if (isAllowed(view)) {
						hideBadge(view);
						return;
					}
					param.setResult(booleanResult ? Boolean.FALSE : null);
					attachBadge(view);
					Log.i(TAG, "moments_autoplay blocked=" + view.getClass().getSimpleName() + "#" + method.getName());
				}
			});
			return true;
		} catch (Throwable failure) {
			Log.w(TAG, "moments_autoplay hook failed method=" + method.getName() + " type=" + failure.getClass().getSimpleName());
			return false;
		}
	}

	private static boolean hookPrepared(Method method, SharedPreferences preferences, String key) {
		try {
			method.setAccessible(true);
			XposedBridge.hookMethod(method, new XC_MethodHook() {
				@Override protected void afterHookedMethod(MethodHookParam param) {
					if (!ModuleSettings.readBoolean(preferences, key)) return;
					if (!(param.thisObject instanceof View)) return;
					final View view = (View) param.thisObject;
					if (isAllowed(view)) return;
					try {
						final Method pause = view.getClass().getDeclaredMethod("F");
						pause.setAccessible(true);
						pause.invoke(view);
						attachBadge(view);
						Log.i(TAG, "moments_autoplay paused=" + view.getClass().getSimpleName());
					} catch (Throwable failure) {
						Log.w(TAG, "moments_autoplay pause failed type=" + failure.getClass().getSimpleName());
					}
				}
			});
			return true;
		} catch (Throwable failure) {
			Log.w(TAG, "moments_autoplay onPrepared hook failed type=" + failure.getClass().getSimpleName());
			return false;
		}
	}

	private static boolean hookPaused(Method method, SharedPreferences preferences, String key) {
		try {
			method.setAccessible(true);
			XposedBridge.hookMethod(method, new XC_MethodHook() {
				@Override protected void afterHookedMethod(MethodHookParam param) {
					if (!ModuleSettings.readBoolean(preferences, key)) return;
					if (!(param.thisObject instanceof View)) return;
					final View view = (View) param.thisObject;
					if (!isPlayerPage(view.getContext())) attachBadge(view);
				}
			});
			return true;
		} catch (Throwable failure) {
			return false;
		}
	}

	/** Draws a white outlined circle + play triangle centered over the paused feed video. */
	private static void attachBadge(View view) {
		if (!(view instanceof ViewGroup)) return;
		final ViewGroup host = (ViewGroup) view;
		final Object existing = host.getTag(BADGE_TAG);
		if (existing instanceof View && ((View) existing).getParent() == host) {
			((View) existing).setVisibility(View.VISIBLE);
			return;
		}
		try {
			final Context context = view.getContext();
			final int size = dp(context, BADGE_SIZE_DP);
			final ImageView badge = new ImageView(context);
			badge.setImageDrawable(playBadgeDrawable(context, size));
			badge.setClickable(false);
			badge.setFocusable(false);
			badge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
			final ViewGroup.LayoutParams lp;
			if (host instanceof FrameLayout) {
				lp = new FrameLayout.LayoutParams(size, size, Gravity.CENTER);
			} else if (host instanceof RelativeLayout) {
				final RelativeLayout.LayoutParams params = new RelativeLayout.LayoutParams(size, size);
				params.addRule(RelativeLayout.CENTER_IN_PARENT);
				lp = params;
			} else {
				lp = new ViewGroup.LayoutParams(size, size);
			}
			host.addView(badge, lp);
			host.setTag(BADGE_TAG, badge);
		} catch (Throwable failure) {
			Log.w(TAG, "moments_autoplay badge failed type=" + failure.getClass().getSimpleName());
		}
	}

	private static void hideBadge(View view) {
		if (!(view instanceof ViewGroup)) return;
		final Object badge = ((ViewGroup) view).getTag(BADGE_TAG);
		if (badge instanceof View) ((View) badge).setVisibility(View.GONE);
	}

	private static int dp(Context context, int value) {
		return (int) (value * context.getResources().getDisplayMetrics().density + 0.5f);
	}

	private static Drawable playBadgeDrawable(Context context, int size) {
		final int safe = Math.max(size, 24);
		final Bitmap bitmap = Bitmap.createBitmap(safe, safe, Bitmap.Config.ARGB_8888);
		final Canvas canvas = new Canvas(bitmap);
		final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
		final float stroke = Math.max(2f, safe * 0.045f);
		final float radius = safe / 2f - stroke;
		final float center = safe / 2f;
		// Translucent dark disc + white ring (matches WeChat Moments' play affordance).
		paint.setStyle(Paint.Style.FILL);
		paint.setColor(0x33000000);
		canvas.drawCircle(center, center, radius, paint);
		paint.setStyle(Paint.Style.STROKE);
		paint.setStrokeWidth(stroke);
		paint.setColor(0xFFFFFFFF);
		canvas.drawCircle(center, center, radius, paint);
		// White play triangle.
		paint.setStyle(Paint.Style.FILL);
		paint.setColor(0xFFFFFFFF);
		final Path path = new Path();
		path.moveTo(safe * 0.40f, safe * 0.29f);
		path.lineTo(safe * 0.72f, safe * 0.50f);
		path.lineTo(safe * 0.40f, safe * 0.71f);
		path.close();
		canvas.drawPath(path, paint);
		return new BitmapDrawable(context.getResources(), bitmap);
	}

	private static void hookTouch(Class<?> clazz, SharedPreferences preferences, String key) {
		try {
			final Method onTouch = clazz.getDeclaredMethod("onTouchEvent", MotionEvent.class);
			onTouch.setAccessible(true);
			XposedBridge.hookMethod(onTouch, new XC_MethodHook() {
				private long downAt;
				private float downX, downY;
				@Override protected void beforeHookedMethod(MethodHookParam param) {
					if (!ModuleSettings.readBoolean(preferences, key)) return;
					if (!(param.args[0] instanceof MotionEvent)) return;
					final MotionEvent event = (MotionEvent) param.args[0];
					if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
						downAt = SystemClock.elapsedRealtime();
						downX = event.getX();
						downY = event.getY();
					} else if (event.getActionMasked() == MotionEvent.ACTION_UP && downAt > 0) {
						final long duration = SystemClock.elapsedRealtime() - downAt;
						final double dist = Math.hypot(event.getX() - downX, event.getY() - downY);
						if (duration < TAP_MAX_MS && dist < TAP_SLOP_PX && !isPlayerPage(((View) param.thisObject).getContext())) {
							sLastTapAt = SystemClock.elapsedRealtime();
						}
					}
				}
			});
		} catch (Throwable ignored) {
			// Video views usually delegate touch handling to child/parent controls.
		}
	}

	private static boolean isAllowed(View view) {
		if (isPlayerPage(view.getContext())) return true;
		return SystemClock.elapsedRealtime() - sLastTapAt < TAP_WINDOW_MS;
	}

	private static boolean isInsideVideoView(View view) {
		final Class<?>[] classes = sVideoClasses;
		View current = view;
		for (int depth = 0; current != null && depth < 8; depth++) {
			for (Class<?> videoClass : classes) {
				if (videoClass.isInstance(current)) return true;
			}
			final android.view.ViewParent parent = current.getParent();
			current = parent instanceof View ? (View) parent : null;
		}
		return false;
	}

	private static boolean isPlayerPage(Context context) {
		final Activity activity = findActivity(context);
		if (activity != null) return isPlayerPageName(activity.getClass().getName());
		final Activity top = topActivity();
		return top != null && isPlayerPageName(top.getClass().getName());
	}

	private static Boolean isSnsPage(Context context) {
		final Activity activity = findActivity(context);
		if (activity != null) return activity.getClass().getName().contains("Sns");
		final Activity top = topActivity();
		return top == null ? null : top.getClass().getName().contains("Sns");
	}

	private static boolean isPlayerPageName(String name) {
		for (String page : PLAYER_PAGES) if (name.contains(page)) return true;
		return false;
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

	private static Activity topActivity() {
		try {
			final Class<?> at = Class.forName("android.app.ActivityThread");
			final Object thread = at.getMethod("currentActivityThread").invoke(null);
			final Method getTop = at.getMethod("getTopActivity");
			final Object activity = getTop.invoke(thread);
			return activity instanceof Activity ? (Activity) activity : null;
		} catch (Throwable ignored) {
			return null;
		}
	}
}
