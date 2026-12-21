package io.github.imnotify.adapter.qq;

import android.util.Log;

import androidx.annotation.NonNull;

import com.oasisfeng.nevo.xposed.compat.XC_MethodHook;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

import io.github.imnotify.core.config.ModuleSettings;
import io.github.imnotify.core.enhance.HookGuard;
import io.github.imnotify.core.enhance.PluginContext;

/**
 * Hides the Super QQ Show icon in the message title bar. Verified on 9.2.70/13350:
 * conversationtitlebutton.a is ConversationTitleBtnConfig and its only no-arg boolean method
 * reports whether the configured title button is valid. Returning false keeps the icon hidden.
 */
final class HideQqShowHook {
	private static final String TAG = "ImNotify.QQ.Enhance";

	private HideQqShowHook() {}

	static void install(@NonNull PluginContext context, @NonNull String key) throws Throwable {
		QQEnhanceSupport.requireSupported(context, QQEnhanceProfile.ID_HIDE_QQ_SHOW);
		final Class<?> configClass = Class.forName(
				QQEnhanceProfile.TARGET_CONVERSATION_TITLE_BUTTON, false, context.classLoader());
		Method target = null;
		for (Method method : configClass.getDeclaredMethods()) {
			if (Modifier.isStatic(method.getModifiers())) continue;
			if (method.getParameterTypes().length != 0) continue;
			if (method.getReturnType() != boolean.class) continue;
			if (target != null) {
				throw new IllegalStateException("ambiguous_title_button_validity");
			}
			target = method;
		}
		if (target == null) throw new NoSuchMethodException("conversation_title_button_validity");
		target.setAccessible(true);

		final XC_MethodHook hook = HookGuard.before(QQEnhanceProfile.ID_HIDE_QQ_SHOW,
				"conversation_title_validity", context.failures(), param -> {
					if (!ModuleSettings.readBoolean(context.preferences(), key)) return;
					param.setResult(false);
				});
		XposedBridge.hookMethod(target, hook);
		Log.i(TAG, "installed id=" + QQEnhanceProfile.ID_HIDE_QQ_SHOW
				+ " target=" + QQEnhanceProfile.TARGET_CONVERSATION_TITLE_BUTTON + "." + target.getName());
	}
}
