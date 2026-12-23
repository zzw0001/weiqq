package io.github.imnotify.core.enhance;

import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.oasisfeng.nevo.xposed.compat.XC_MethodHook;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;

/**
 * Exception-isolating wrapper for module hooks. Any non-framework exception thrown by the hook
 * body is swallowed (so the host keeps its native behavior), recorded into {@link HookFailureStore}
 * and logged without message content. Every enhancement hook must go through this guard.
 */
public final class HookGuard {
	private static final String TAG = "ImNotify.Hook";

	public interface Body {
		void run(@NonNull XC_MethodHook.MethodHookParam param) throws Throwable;
	}

	private HookGuard() {}

	@NonNull public static XC_MethodHook before(@NonNull String pluginId, @NonNull String hook,
			@Nullable HookFailureStore store, @NonNull Body body) {
		return new XC_MethodHook() {
			@Override protected void beforeHookedMethod(MethodHookParam param) {
				guarded(pluginId, hook, store, body, param);
			}
		};
	}

	@NonNull public static XC_MethodHook after(@NonNull String pluginId, @NonNull String hook,
			@Nullable HookFailureStore store, @NonNull Body body) {
		return new XC_MethodHook() {
			@Override protected void afterHookedMethod(MethodHookParam param) {
				guarded(pluginId, hook, store, body, param);
			}
		};
	}

	@NonNull public static XC_MethodHook around(@NonNull String pluginId, @NonNull String hook,
			@Nullable HookFailureStore store, @NonNull Body before, @NonNull Body after) {
		return new XC_MethodHook() {
			@Override protected void beforeHookedMethod(MethodHookParam param) {
				guarded(pluginId, hook + ".before", store, before, param);
			}

			@Override protected void afterHookedMethod(MethodHookParam param) {
				guarded(pluginId, hook + ".after", store, after, param);
			}
		};
	}

	private static void guarded(@NonNull String pluginId, @NonNull String hook,
			@Nullable HookFailureStore store, @NonNull Body body,
			@NonNull XC_MethodHook.MethodHookParam param) {
		try {
			body.run(param);
		} catch (Throwable failure) {
			XposedBridge.rethrowFrameworkError(failure);
			if (store != null) {
				try {
					store.record(pluginId, hook, failure);
				} catch (Throwable ignored) {
					// Recording must never turn an isolated hook failure into a host crash.
				}
			}
			Log.w(TAG, "hook_failed plugin=" + pluginId + " hook=" + hook
					+ " type=" + failure.getClass().getSimpleName());
		}
	}
}
