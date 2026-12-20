package io.github.imnotify.core.render;

import android.app.Notification;
import android.content.Context;
import android.graphics.drawable.Icon;
import android.util.Log;
import android.widget.RemoteViews;

import com.oasisfeng.nevo.xposed.compat.XC_MethodHook;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.lang.reflect.Executable;
import java.lang.reflect.Method;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

import io.github.imnotify.core.BuildConfig;

/**
 * Shared framework rendering hooks (avatar, collapsed header, compact heads-up, expanded
 * header). Host-specific layout decisions are delegated to an adapter AppearanceTransform;
 * process scoping and startup gates are decided by the caller before install().
 */
public final class AppearanceHooks {
	private static boolean avatarInstalled, collapsedInstalled, compactHeadsUpInstalled, headerInstalled;

	private AppearanceHooks() {}

	public static synchronized void install(BooleanSupplier enabled, String process,
			Predicate<Executable> deoptimize, AppearanceTransform transform) {
		if (enabled == null || transform == null || !enabled.getAsBoolean()) return;
		final String tag = transform.logTag();
		if (!avatarInstalled) try {
			final AppearanceHookProfile.Avatar profile = AppearanceHookProfile.avatar(
					Notification.MessagingStyle.class, Notification.Style.class, Notification.Builder.class,
					Context.class, Notification.class, Icon.class, RemoteViews.class);
			deoptimizeViewCallers(Notification.MessagingStyle.class, deoptimize);
			XposedBridge.hookMethod(profile.render, new XC_MethodHook() {
				@Override protected void beforeHookedMethod(MethodHookParam param) {
					try {
						if (!enabled.getAsBoolean()) return;
						Object builder = profile.builder.get(param.thisObject);
						if (builder == null) return;
						Context context = (Context) profile.context.get(builder);
						Notification notification = (Notification) profile.notification.get(builder);
						if (context != null && notification != null
								&& transform.owned(context.getPackageName(), notification))
							transform.applyAvatar(profile, param.thisObject, notification);
					} catch (Throwable failure) { fallback(tag, "avatar", failure); }
				}
			});
			avatarInstalled = true;
			Log.i(tag, "source=avatar_hook_ready process=" + process);
		} catch (Throwable failure) { fallback(tag, "avatar_hook_unavailable", failure); }

		boolean builderDeoptimized = false;
		if (!collapsedInstalled) try {
			AppearanceHookProfile.Header profile = AppearanceHookProfile.collapsed(
					Notification.Builder.class, Context.class, Notification.class, RemoteViews.class);
			deoptimizeViewCallers(Notification.Builder.class, deoptimize);
			builderDeoptimized = true;
			hookBuilderView(profile, enabled, transform, AppearanceTransform.Stage.COLLAPSED_HEADER, tag);
			collapsedInstalled = true;
			Log.i(tag, "source=collapsed_hook_ready process=" + process);
		} catch (Throwable failure) { fallback(tag, "collapsed_hook_unavailable", failure); }

		if (!compactHeadsUpInstalled) try {
			AppearanceHookProfile.Header profile = AppearanceHookProfile.compactHeadsUp(
					Notification.Builder.class, Context.class, Notification.class, RemoteViews.class);
			if (!builderDeoptimized) {
				deoptimizeViewCallers(Notification.Builder.class, deoptimize);
				builderDeoptimized = true;
			}
			hookBuilderView(profile, enabled, transform, AppearanceTransform.Stage.COMPACT_HEADS_UP, tag);
			compactHeadsUpInstalled = true;
			Log.i(tag, "source=compact_hook_ready process=" + process);
		} catch (Throwable failure) { fallback(tag, "compact_hook_unavailable", failure); }

		if (!headerInstalled) try {
			AppearanceHookProfile.Header profile = AppearanceHookProfile.header(
					Notification.Builder.class, Context.class, Notification.class, RemoteViews.class);
			transform.prepareExpandedHeader();
			if (!builderDeoptimized) deoptimizeViewCallers(Notification.Builder.class, deoptimize);
			hookBuilderView(profile, enabled, transform, AppearanceTransform.Stage.EXPANDED_HEADER, tag);
			headerInstalled = true;
			Log.i(tag, "source=header_hook_ready process=" + process + " method=" + profile.render.getName());
		} catch (Throwable failure) { fallback(tag, "header_hook_unavailable", failure); }
	}

	private static void hookBuilderView(AppearanceHookProfile.Header profile, BooleanSupplier enabled,
			final AppearanceTransform transform, final AppearanceTransform.Stage stage, final String tag) {
		XposedBridge.hookMethod(profile.render, new XC_MethodHook() {
			@Override protected void afterHookedMethod(MethodHookParam param) {
				if (param.hasThrowable() || !(param.getResult() instanceof RemoteViews)) return;
				try {
					if (!enabled.getAsBoolean()) return;
					Context context = (Context) profile.context.get(param.thisObject);
					Notification notification = (Notification) profile.notification.get(param.thisObject);
					if (context == null || notification == null
							|| !transform.owned(context.getPackageName(), notification)) return;
					RemoteViews original = (RemoteViews) param.getResult();
					RemoteViews updated = transform.transform(stage, context, notification, original);
					if (updated != null) param.setResult(updated);
				} catch (Throwable failure) { fallback(tag, "stage=" + stage, failure); }
			}
		});
	}

	private static void deoptimizeViewCallers(Class<?> type, Predicate<Executable> deoptimize) {
		for (Method method : type.getDeclaredMethods()) {
			String name = method.getName();
			if ((name.startsWith("make") || name.startsWith("create")) && name.endsWith("ContentView")
					&& method.getReturnType() == RemoteViews.class && !deoptimize.test(method))
				throw new IllegalStateException("Notification renderer deoptimization failed");
		}
	}

	private static void fallback(String tag, String stage, Throwable failure) {
		XposedBridge.rethrowFrameworkError(failure);
		Log.w(tag, "source=" + stage + " type=" + failure.getClass().getSimpleName());
	}
}
