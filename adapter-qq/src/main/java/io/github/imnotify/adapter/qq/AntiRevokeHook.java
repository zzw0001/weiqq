package io.github.imnotify.adapter.qq;

import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.NonNull;

import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import io.github.imnotify.core.config.ModuleSettings;
import io.github.imnotify.core.enhance.HookGuard;
import io.github.imnotify.core.enhance.PluginContext;

/**
 * Anti-revoke. Intercepts QQ's kernel MSF push entry (IQQNTWrapperSession$CppProxy.onMsfPush)
 * and removes incoming C2C/group recall pushes before the kernel can mutate local messages or
 * delete them. Self-recall and malformed/unrelated packets are left untouched so QQ keeps native
 * behavior. Blocked message metadata is marked in memory so the primary process can show a
 * "阻止撤回" badge next to the already visible message. No message content or identifiers are
 * logged.
 */
final class AntiRevokeHook {
	private static final String TAG = "ImNotify.QQ.Enhance";

	private AntiRevokeHook() {}

	static void install(@NonNull PluginContext context, @NonNull String key) throws Throwable {
		QQEnhanceSupport.requireSupported(context, QQEnhanceProfile.ID_ANTI_REVOKE);
		final ClassLoader loader = context.classLoader();
		final Class<?> proxy = Class.forName(
				QQEnhanceProfile.TARGET_WRAPPER_SESSION_PROXY, false, loader);
		Method onMsfPush = null;
		for (Method method : proxy.getDeclaredMethods()) {
			if (!"onMsfPush".equals(method.getName())) continue;
			final Class<?>[] params = method.getParameterTypes();
			if (params.length != 2 && params.length != 3) continue;
			if (params[0] != String.class || params[1] != byte[].class) continue;
			if (onMsfPush != null) throw new IllegalStateException("ambiguous_msf_push");
			onMsfPush = method;
		}
		if (onMsfPush == null) throw new NoSuchMethodException("IQQNTWrapperSession$CppProxy.onMsfPush");
		onMsfPush.setAccessible(true);

		final Class<?> mobileQQ = Class.forName(QQEnhanceProfile.TARGET_MOBILE_QQ, false, loader);
		final Field sMobileQQ = mobileQQ.getField("sMobileQQ");
		final Method peekAppRuntime = mobileQQ.getMethod("peekAppRuntime");
		final Class<?> appRuntime = Class.forName("mqq.app.AppRuntime", false, loader);
		final Method getCurrentUid = appRuntime.getMethod("getCurrentUid");
		final SharedPreferences preferences = context.preferences();

		XposedBridge.hookMethod(onMsfPush, HookGuard.before(
				QQEnhanceProfile.ID_ANTI_REVOKE, "msf_push", context.failures(), param -> {
					if (!ModuleSettings.readBoolean(preferences, key)) return;
					if (param.args == null || param.args.length < 2) return;
					if (!(param.args[0] instanceof String) || !(param.args[1] instanceof byte[])) return;
					final String cmd = (String) param.args[0];
					if (!QQRecallPacketFilter.CMD_MSG_PUSH.equals(cmd)
							&& !QQRecallPacketFilter.CMD_INFO_SYNC_PUSH.equals(cmd)) return;
					String selfUid = "";
					try {
						final Object mobile = sMobileQQ.get(null);
						if (mobile != null) {
							final Object runtime = peekAppRuntime.invoke(mobile);
							if (runtime != null) {
								final Object uid = getCurrentUid.invoke(runtime);
								if (uid instanceof String) selfUid = (String) uid;
							}
						}
					} catch (Throwable ignored) {
						// If the uid cannot be resolved, recall packets fail closed (blocked).
					}
					final byte[] payload = (byte[]) param.args[1];
					final QQRecallPacketFilter.Result result =
							QQRecallPacketFilter.filter(cmd, payload, selfUid);
					if (result.blocked > 0 && !result.targets.isEmpty()) {
						QQMessageMarks.addRecallTargets(result.targets);
					}
					if (result.drop) {
						param.setResult(null);
						Log.i(TAG, "anti_revoke blocked cmd=msg_push count=" + result.blocked);
					} else if (result.replacement != null && result.replacement != payload) {
						param.args[1] = result.replacement;
						Log.i(TAG, "anti_revoke filtered count=" + result.blocked);
					}
				}));
		Log.i(TAG, "installed id=" + QQEnhanceProfile.ID_ANTI_REVOKE
				+ " target=" + proxy.getName() + ".onMsfPush");
		if (context.isPrimaryProcess()) {
			try {
				AntiRevokeIndicator.install(context, key);
			} catch (Throwable failure) {
				XposedBridge.rethrowFrameworkError(failure);
				context.failures().record(QQEnhanceProfile.ID_ANTI_REVOKE,
						"anti_revoke_indicator_install", failure);
				Log.w(TAG, "indicator_install_failed id=" + QQEnhanceProfile.ID_ANTI_REVOKE
						+ " type=" + failure.getClass().getSimpleName());
			}
		}
	}
}
