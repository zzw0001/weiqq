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
 * Blocks the AIO chat right drawer without touching global touch/scroll dispatch. Verified on
 * 9.2.70/13350: DrawerFrameViewGroup has one private boolean (float, String) interception
 * decision and a negative dx is the left swipe that pulls the right drawer.
 */
final class DisableRightDrawerHook {
	private static final String TAG = "ImNotify.QQ.Enhance";

	private DisableRightDrawerHook() {}

	static void install(@NonNull PluginContext context, @NonNull String key) throws Throwable {
		QQEnhanceSupport.requireSupported(context, QQEnhanceProfile.ID_DISABLE_RIGHT_DRAWER);
		final Class<?> drawerClass = Class.forName(
				QQEnhanceProfile.TARGET_DRAWER_FRAME, false, context.classLoader());
		Method target = null;
		for (Method method : drawerClass.getDeclaredMethods()) {
			if (!Modifier.isPrivate(method.getModifiers())) continue;
			if (method.getReturnType() != boolean.class) continue;
			final Class<?>[] params = method.getParameterTypes();
			if (params.length != 2 || params[0] != float.class || params[1] != String.class) continue;
			if (target != null) throw new IllegalStateException("ambiguous_drawer_decision");
			target = method;
		}
		if (target == null) throw new NoSuchMethodException("drawer_intercept_decision");
		target.setAccessible(true);

		final XC_MethodHook hook = HookGuard.before(QQEnhanceProfile.ID_DISABLE_RIGHT_DRAWER,
				"drawer_intercept_decision", context.failures(), param -> {
					if (!ModuleSettings.readBoolean(context.preferences(), key)) return;
					if (param.args == null || param.args.length == 0) return;
					if (!(param.args[0] instanceof Float)) return;
					if (((Float) param.args[0]).floatValue() < 0f) param.setResult(false);
				});
		XposedBridge.hookMethod(target, hook);
		Log.i(TAG, "installed id=" + QQEnhanceProfile.ID_DISABLE_RIGHT_DRAWER
				+ " target=" + QQEnhanceProfile.TARGET_DRAWER_FRAME + "." + target.getName());
	}
}
