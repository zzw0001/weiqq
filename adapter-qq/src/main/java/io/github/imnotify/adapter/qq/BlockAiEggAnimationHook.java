package io.github.imnotify.adapter.qq;

import android.util.Log;

import androidx.annotation.NonNull;

import com.oasisfeng.nevo.xposed.compat.XC_MethodHook;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;

import io.github.imnotify.core.config.ModuleSettings;
import io.github.imnotify.core.enhance.HookGuard;
import io.github.imnotify.core.enhance.PluginContext;

/**
 * Blocks game-related AIO popup animations triggered by specific text keywords. Verified on
 * 9.2.70/13350: AioAnimationDetector (aio.animation.u) receives matched animation rules in
 * q(...); each rule (aio.animation.config.a) exposes its keyword list through m(). Rules matched
 * by keywords are removed from the matched list before any animation is queued, while non-keyword
 * animations (super emoji chain stickers etc.) continue to work.
 */
final class BlockAiEggAnimationHook {
	private static final String TAG = "ImNotify.QQ.Enhance";

	private BlockAiEggAnimationHook() {}

	static void install(@NonNull PluginContext context, @NonNull String key) throws Throwable {
		QQEnhanceSupport.requireSupported(context, QQEnhanceProfile.ID_BLOCK_AI_EGG_ANIMATION);
		final ClassLoader loader = context.classLoader();
		final Class<?> detectorClass = Class.forName(
				QQEnhanceProfile.TARGET_AIO_ANIMATION_DETECTOR, false, loader);
		Method target = null;
		for (Method method : detectorClass.getDeclaredMethods()) {
			final Class<?>[] params = method.getParameterTypes();
			if (params.length != 8) continue;
			if (method.getReturnType() != void.class) continue;
			if (!params[0].getName().equals("com.tencent.common.app.business.BaseQQAppInterface")) continue;
			if (params[1] != ArrayList.class) continue;
			if (params[2] != boolean.class) continue;
			if (!params[3].getName().equals("com.tencent.mobileqq.aio.animation.data.b")) continue;
			if (params[4] != boolean.class) continue;
			if (!params[5].getName().equals("com.tencent.mobileqq.aio.animation.AIOAnimationContainer")) continue;
			if (params[6] != int.class || params[7] != boolean.class) continue;
			if (target != null) throw new IllegalStateException("ambiguous_ai_egg_trigger");
			target = method;
		}
		if (target == null) throw new NoSuchMethodException("ai_animation_rule_trigger");
		target.setAccessible(true);

		final Class<?> ruleClass = Class.forName(
				QQEnhanceProfile.TARGET_AIO_ANIMATION_RULE, false, loader);
		final Method keywordListMethod = ruleClass.getDeclaredMethod(
				QQEnhanceProfile.METHOD_RULE_KEYWORDS);
		keywordListMethod.setAccessible(true);
		if (!Collection.class.isAssignableFrom(keywordListMethod.getReturnType())) {
			throw new NoSuchMethodException("ai_animation_rule_keywords");
		}

		final XC_MethodHook hook = HookGuard.before(
				QQEnhanceProfile.ID_BLOCK_AI_EGG_ANIMATION, "ai_animation_keyword_rules",
				context.failures(), param -> {
					if (!ModuleSettings.readBoolean(context.preferences(), key)) return;
					if (param.args == null || param.args.length < 2) return;
					final Object arg = param.args[1];
					if (!(arg instanceof ArrayList)) return;
					final ArrayList<?> rules = (ArrayList<?>) arg;
					if (rules.isEmpty()) return;
					int removed = 0;
					final Iterator<?> iterator = rules.iterator();
					while (iterator.hasNext()) {
						final Object rule = iterator.next();
						if (rule == null) continue;
						final Object keywords = keywordListMethod.invoke(rule);
						if (keywords instanceof Collection && !((Collection<?>) keywords).isEmpty()) {
							iterator.remove();
							removed++;
						}
					}
					if (removed > 0) {
						if (rules.isEmpty()) param.setResult(null);
						Log.i(TAG, "blocked_ai_egg removed=" + removed
								+ " remaining=" + rules.size());
					}
				});
		XposedBridge.hookMethod(target, hook);
		Log.i(TAG, "installed id=" + QQEnhanceProfile.ID_BLOCK_AI_EGG_ANIMATION
				+ " target=" + QQEnhanceProfile.TARGET_AIO_ANIMATION_DETECTOR + "." + target.getName());
	}
}
