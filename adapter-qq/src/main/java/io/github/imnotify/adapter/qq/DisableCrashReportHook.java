package io.github.imnotify.adapter.qq;

import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

import io.github.imnotify.core.config.ModuleSettings;
import io.github.imnotify.core.enhance.HookGuard;
import io.github.imnotify.core.enhance.PluginContext;

/**
 * Stops QQ's crash reporter from submitting crash logs that could carry module information.
 * Verified on QQ 9.2.70/13350: com.tencent.qqperf.monitor.crash.QQCrashReportManager exposes
 * exactly one public, non-static void two-parameter entry (String,
 * com.tencent.qqperf.monitor.crash.f). The obfuscated method name is not hardcoded; the single
 * matching signature is validated at runtime and any mismatch fails closed. When the module
 * switch is off the native crash reporter runs unchanged.
 */
final class DisableCrashReportHook {
	private static final String TAG = "ImNotify.QQ.Enhance";

	private DisableCrashReportHook() {}

	@NonNull static Method findCrashReportEntry(@NonNull Class<?> manager)
			throws NoSuchMethodException {
		Method target = null;
		for (Method method : manager.getDeclaredMethods()) {
			final int modifiers = method.getModifiers();
			if (!Modifier.isPublic(modifiers) || Modifier.isStatic(modifiers)
					|| Modifier.isAbstract(modifiers) || method.isSynthetic() || method.isBridge()) {
				continue;
			}
			if (method.getReturnType() != void.class) continue;
			final Class<?>[] params = method.getParameterTypes();
			if (params.length != 2 || params[0] != String.class) continue;
			if (target != null) throw new IllegalStateException("ambiguous_crash_report_entry");
			target = method;
		}
		if (target == null) {
			throw new NoSuchMethodException(manager.getName() + " crash report entry");
		}
		target.setAccessible(true);
		return target;
	}

	static void install(@NonNull PluginContext context, @NonNull String key) throws Throwable {
		QQEnhanceSupport.requireSupported(context, QQEnhanceProfile.ID_DISABLE_CRASH_REPORT);
		final Class<?> manager = Class.forName(
				QQEnhanceProfile.TARGET_QQ_CRASH_REPORT_MANAGER, false, context.classLoader());
		final Method entry = findCrashReportEntry(manager);
		final SharedPreferences preferences = context.preferences();

		XposedBridge.hookMethod(entry, HookGuard.before(
				QQEnhanceProfile.ID_DISABLE_CRASH_REPORT, "crash_report", context.failures(),
				param -> {
					if (!ModuleSettings.readBoolean(preferences, key)) return;
					param.setResult(null);
				}));
		Log.i(TAG, "installed id=" + QQEnhanceProfile.ID_DISABLE_CRASH_REPORT
				+ " target=" + manager.getName() + " crash_report_entry");
	}
}
