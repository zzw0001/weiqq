package io.github.imnotify.adapter.qq;

import android.content.SharedPreferences;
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
 * Auto-selects the original-photo option when sending images. Verified on 9.2.70/13350:
 * - PhotoPanelVB.handleUIState(...) refreshes the chat half-screen photo panel; the single public
 *   void boolean setter toggles the original checkbox;
 * - qbasealbum.model.Config.s() is the quality/raw switch read by the full-screen album picker.
 * Each anchor is installed independently; failures are recorded and leave native behavior intact.
 */
final class AutoOriginalImageHook {
	private static final String TAG = "ImNotify.QQ.Enhance";

	private AutoOriginalImageHook() {}

	static void install(@NonNull PluginContext context, @NonNull String key) throws Throwable {
		QQEnhanceSupport.requireSupported(context, QQEnhanceProfile.ID_AUTO_ORIGINAL);
		final ClassLoader loader = context.classLoader();
		final SharedPreferences preferences = context.preferences();
		int installed = 0;

		// 1) Chat half-screen photo panel.
		try {
			final Class<?> panel = Class.forName(
					QQEnhanceProfile.TARGET_PHOTO_PANEL_VB, false, loader);
			Method handleUiState = null;
			for (Method method : panel.getDeclaredMethods()) {
				if (!QQEnhanceProfile.METHOD_HANDLE_UI_STATE.equals(method.getName())) continue;
				if (method.getReturnType() != void.class || method.getParameterCount() != 1) continue;
				handleUiState = method;
				break;
			}
			if (handleUiState == null) throw new NoSuchMethodException("PhotoPanelVB.handleUIState");

			Method originalSetter = null;
			for (Method method : panel.getDeclaredMethods()) {
				if (Modifier.isStatic(method.getModifiers())) continue;
				if (!Modifier.isPublic(method.getModifiers())) continue;
				if (method.getReturnType() != void.class) continue;
				final Class<?>[] params = method.getParameterTypes();
				if (params.length != 1 || params[0] != boolean.class) continue;
				if (originalSetter != null) {
					throw new IllegalStateException("ambiguous_photo_panel_setter");
				}
				originalSetter = method;
			}
			if (originalSetter == null) throw new NoSuchMethodException("PhotoPanelVB boolean setter");
			handleUiState.setAccessible(true);
			originalSetter.setAccessible(true);
			final Method setter = originalSetter;
			XposedBridge.hookMethod(handleUiState, HookGuard.after(
					QQEnhanceProfile.ID_AUTO_ORIGINAL, "photo_panel_ui_state",
					context.failures(), param -> {
						if (!ModuleSettings.readBoolean(preferences, key)) return;
						if (param.thisObject == null) return;
						setter.invoke(param.thisObject, Boolean.TRUE);
					}));
			installed++;
		} catch (Throwable failure) {
			context.failures().record(QQEnhanceProfile.ID_AUTO_ORIGINAL,
					"photo_panel_ui_state", failure);
			Log.w(TAG, "auto_original anchor_failed anchor=photo_panel_ui_state type="
					+ failure.getClass().getSimpleName());
		}

		// 2) Full-screen qbasealbum picker quality/raw flag.
		try {
			final Class<?> config = Class.forName(
					QQEnhanceProfile.TARGET_QBASEALBUM_CONFIG, false, loader);
			final Method qualityRaw = config.getDeclaredMethod(
					QQEnhanceProfile.METHOD_CONFIG_QUALITY_RAW);
			if (qualityRaw.getReturnType() != boolean.class
					|| qualityRaw.getParameterCount() != 0) {
				throw new NoSuchMethodException("qbasealbum.Config.s()");
			}
			qualityRaw.setAccessible(true);
			XposedBridge.hookMethod(qualityRaw, HookGuard.before(
					QQEnhanceProfile.ID_AUTO_ORIGINAL, "qbasealbum_quality_raw",
					context.failures(), param -> {
						if (!ModuleSettings.readBoolean(preferences, key)) return;
						param.setResult(Boolean.TRUE);
					}));
			installed++;
		} catch (Throwable failure) {
			context.failures().record(QQEnhanceProfile.ID_AUTO_ORIGINAL,
					"qbasealbum_quality_raw", failure);
			Log.w(TAG, "auto_original anchor_failed anchor=qbasealbum_quality_raw type="
					+ failure.getClass().getSimpleName());
		}

		if (installed == 0) throw new IllegalStateException("no_auto_original_anchor_installed");
		Log.i(TAG, "installed id=" + QQEnhanceProfile.ID_AUTO_ORIGINAL
				+ " anchors=" + installed);
	}
}
