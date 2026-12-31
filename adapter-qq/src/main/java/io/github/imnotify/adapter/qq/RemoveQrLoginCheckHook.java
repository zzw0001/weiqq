package io.github.imnotify.adapter.qq;

import android.os.Bundle;
import android.util.Log;

import androidx.annotation.NonNull;

import com.oasisfeng.nevo.xposed.compat.XC_MethodHook;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.lang.reflect.Method;

import io.github.imnotify.core.config.ModuleSettings;
import io.github.imnotify.core.enhance.HookGuard;
import io.github.imnotify.core.enhance.PluginContext;

/**
 * Removes the QR login risk/album check flag. Verified on 9.2.70/13350: QrAgentLoginManager has
 * a single void method matching (QrAgentLoginManager, boolean, String, Bundle) (the synthetic
 * dispatcher for the QR login check path); older layouts expose a three-argument boolean-first
 * variant. All boolean arguments are forced to false before the original method runs.
 */
final class RemoveQrLoginCheckHook {
	private static final String TAG = "ImNotify.QQ.Enhance";

	private RemoveQrLoginCheckHook() {}

	static void install(@NonNull PluginContext context, @NonNull String key) throws Throwable {
		QQEnhanceSupport.requireSupported(context, QQEnhanceProfile.ID_REMOVE_QR_LOGIN_CHECK);
		final Class<?> manager = Class.forName(
				QQEnhanceProfile.TARGET_QR_AGENT_LOGIN_MANAGER, false, context.classLoader());
		Method target = null;
		for (Method method : manager.getDeclaredMethods()) {
			if (method.getReturnType() != void.class) continue;
			final Class<?>[] params = method.getParameterTypes();
			final boolean batch4 = params.length == 4 && params[1] == boolean.class
					&& params[2] == String.class && params[3] == Bundle.class;
			final boolean legacy3 = params.length == 3 && params[0] == boolean.class;
			if (!batch4 && !legacy3) continue;
			if (target != null) throw new IllegalStateException("ambiguous_qr_login_check_method");
			target = method;
		}
		if (target == null) throw new NoSuchMethodException("QrAgentLoginManager check method");
		target.setAccessible(true);

		XposedBridge.hookMethod(target, HookGuard.before(
				QQEnhanceProfile.ID_REMOVE_QR_LOGIN_CHECK, "qr_login_check",
				context.failures(), param -> {
					if (!ModuleSettings.readBoolean(context.preferences(), key)) return;
					if (param.args == null) return;
					for (int i = 0; i < param.args.length; i++) {
						if (param.args[i] instanceof Boolean) param.args[i] = Boolean.FALSE;
					}
				}));
		Log.i(TAG, "installed id=" + QQEnhanceProfile.ID_REMOVE_QR_LOGIN_CHECK
				+ " target=" + QQEnhanceProfile.TARGET_QR_AGENT_LOGIN_MANAGER
				+ "." + target.getName());
	}
}
