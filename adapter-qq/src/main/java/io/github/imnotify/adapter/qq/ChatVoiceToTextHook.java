package io.github.imnotify.adapter.qq;

import android.util.Log;

import androidx.annotation.NonNull;

import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.lang.reflect.Method;

import io.github.imnotify.core.config.ModuleSettings;
import io.github.imnotify.core.enhance.HookGuard;
import io.github.imnotify.core.enhance.PluginContext;

/**
 * Automatically transcribes received chat voice messages. Verified on 9.2.70/13350:
 * AIOPttContentComponent has exactly one boolean(boolean) method, the auto speech-to-text
 * predicate ({@code isAutoSpeechToText}). Forcing it true lets the native AIO PTT header trigger
 * QQ's own translatePtt2Text path when the message binds; the module never reads or logs the
 * resulting transcript text and never touches notification-side transcription.
 */
final class ChatVoiceToTextHook {
	private static final String TAG = "ImNotify.QQ.Enhance";

	private ChatVoiceToTextHook() {}

	static void install(@NonNull PluginContext context, @NonNull String key) throws Throwable {
		QQEnhanceSupport.requireSupported(context, QQEnhanceProfile.ID_CHAT_VOICE_TO_TEXT);
		final Class<?> component = Class.forName(
				QQEnhanceProfile.TARGET_AIO_PTT_CONTENT_COMPONENT, false, context.classLoader());
		Method target = null;
		for (Method method : component.getDeclaredMethods()) {
			if (method.getReturnType() != boolean.class) continue;
			final Class<?>[] params = method.getParameterTypes();
			if (params.length == 1 && params[0] == boolean.class) {
				if (target != null) {
					throw new IllegalStateException("ambiguous_auto_speech_predicate");
				}
				target = method;
			}
		}
		if (target == null) throw new NoSuchMethodException("AIOPttContentComponent boolean predicate");
		target.setAccessible(true);

		XposedBridge.hookMethod(target, HookGuard.before(
				QQEnhanceProfile.ID_CHAT_VOICE_TO_TEXT, "auto_speech_predicate",
				context.failures(), param -> {
					if (!ModuleSettings.readBoolean(context.preferences(), key)) return;
					param.setResult(Boolean.TRUE);
				}));
		Log.i(TAG, "installed id=" + QQEnhanceProfile.ID_CHAT_VOICE_TO_TEXT
				+ " target=" + QQEnhanceProfile.TARGET_AIO_PTT_CONTENT_COMPONENT
				+ "." + target.getName());
	}
}
