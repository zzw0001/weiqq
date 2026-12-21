package io.github.imnotify.adapter.qq;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.NonNull;

import com.oasisfeng.nevo.xposed.compat.XC_MethodHook;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Iterator;
import java.util.List;

import io.github.imnotify.core.config.ModuleSettings;
import io.github.imnotify.core.enhance.HookFailureStore;
import io.github.imnotify.core.enhance.HookGuard;
import io.github.imnotify.core.enhance.PluginContext;

/**
 * Blocks QQ hot patches (RFix / MSF dex patch / splash-config hot update). Verified on
 * 9.2.70/13350:
 * - rfix PatchDownloadTask.run() and PatchEngineBase.d(String, PatchConfig) receive/apply patches;
 * - MsfHandlePatchUtils.handlePatchConfig(int, List) / downloadAndVerifyPatch(RFixExtraConfig)
 *   consume MSF-delivered patch configs;
 * - hotpatch.DexPatchInstaller static void methods taking Context install staged dex patches;
 * - ConfigServlet methods taking RespGetConfig process config_list entries; hot patch type is 46;
 * - PatchReporter.report* only reports patch telemetry.
 * The staged MMKV keys are cleared at startup so the next launch skips an already downloaded patch.
 * Each anchor is installed independently; a missing anchor is recorded and never breaks the rest.
 */
final class DisableHotUpdateHook {
	private static final String TAG = "ImNotify.QQ.Enhance";
	private static final String MMKV_ID = "common_mmkv_configurations";
	private static final String KEY_PATCH_CONTENT = "key_msf_config_rfix_patch_content";
	private static final String KEY_PATCH_VERSION = "key_msf_config_rfix_version_patch";
	private static final String KEY_REMOVE_PATCH = "rfix_patch_info#remove_patch";

	private DisableHotUpdateHook() {}

	static void install(@NonNull PluginContext context, @NonNull String key) throws Throwable {
		QQEnhanceSupport.requireSupported(context, QQEnhanceProfile.ID_DISABLE_HOT_UPDATE);
		final ClassLoader loader = context.classLoader();
		final HookFailureStore failures = context.failures();
		final SharedPreferences preferences = context.preferences();

		try {
			clearStagedPatchConfig(loader);
		} catch (Throwable failure) {
			failures.record(QQEnhanceProfile.ID_DISABLE_HOT_UPDATE, "clear_staged_patch", failure);
			Log.w(TAG, "hot_update clear_staged_failed type=" + failure.getClass().getSimpleName());
		}

		int installed = 0;
		// 1) RFix download task.
		try {
			final Class<?> clazz = Class.forName(
					QQEnhanceProfile.TARGET_PATCH_DOWNLOAD_TASK, false, loader);
			final Method run = clazz.getDeclaredMethod("run");
			if (run.getReturnType() != void.class || run.getParameterTypes().length != 0) {
				throw new NoSuchMethodException("PatchDownloadTask.run()");
			}
			run.setAccessible(true);
			XposedBridge.hookMethod(run, HookGuard.before(
					QQEnhanceProfile.ID_DISABLE_HOT_UPDATE, "rfix_download_task",
					failures, param -> {
						if (!ModuleSettings.readBoolean(preferences, key)) return;
						param.setResult(null);
					}));
			installed++;
		} catch (Throwable failure) {
			anchorFailed(failures, "rfix_download_task", failure);
		}

		// 2) RFix patch engine: onPatchReceived(String, PatchConfig).
		try {
			final Class<?> engine = Class.forName(
					QQEnhanceProfile.TARGET_PATCH_ENGINE_BASE, false, loader);
			final Class<?> patchConfig = Class.forName(
					QQEnhanceProfile.TARGET_PATCH_CONFIG, false, loader);
			final Method received = engine.getDeclaredMethod("d", String.class, patchConfig);
			if (received.getReturnType() != void.class) {
				throw new NoSuchMethodException("PatchEngineBase.d(String, PatchConfig)");
			}
			received.setAccessible(true);
			XposedBridge.hookMethod(received, HookGuard.before(
					QQEnhanceProfile.ID_DISABLE_HOT_UPDATE, "rfix_patch_engine",
					failures, param -> {
						if (!ModuleSettings.readBoolean(preferences, key)) return;
						param.setResult(null);
					}));
			installed++;
		} catch (Throwable failure) {
			anchorFailed(failures, "rfix_patch_engine", failure);
		}

		// 3) MSF patch handler and download/verify path.
		try {
			final Class<?> msfPatch = Class.forName(
					QQEnhanceProfile.TARGET_MSF_PATCH_UTILS, false, loader);
			final Method handle = findDeclared(msfPatch, "handlePatchConfig",
					int.class, List.class);
			if (handle == null || handle.getReturnType() != void.class) {
				throw new NoSuchMethodException("MsfHandlePatchUtils.handlePatchConfig(int, List)");
			}
			handle.setAccessible(true);
			XposedBridge.hookMethod(handle, HookGuard.before(
					QQEnhanceProfile.ID_DISABLE_HOT_UPDATE, "msf_handle_patch_config",
					failures, param -> {
						if (!ModuleSettings.readBoolean(preferences, key)) return;
						param.setResult(null);
					}));
			installed++;

			final Class<?> extraConfig = Class.forName(
					QQEnhanceProfile.TARGET_RFIX_EXTRA_CONFIG, false, loader);
			final Method download = findDeclared(msfPatch, "downloadAndVerifyPatch", extraConfig);
			if (download != null && download.getReturnType() == void.class) {
				download.setAccessible(true);
				XposedBridge.hookMethod(download, HookGuard.before(
						QQEnhanceProfile.ID_DISABLE_HOT_UPDATE, "msf_download_verify_patch",
						failures, param -> {
							if (!ModuleSettings.readBoolean(preferences, key)) return;
							param.setResult(null);
						}));
				installed++;
			}
		} catch (Throwable failure) {
			anchorFailed(failures, "msf_patch_utils", failure);
		}

		// 4) DexPatchInstaller static void methods taking Context.
		try {
			final Class<?> installer = Class.forName(
					QQEnhanceProfile.TARGET_DEX_PATCH_INSTALLER, false, loader);
			int dexHooks = 0;
			for (Method method : installer.getDeclaredMethods()) {
				if (!Modifier.isStatic(method.getModifiers())) continue;
				if (method.getReturnType() != void.class) continue;
				final Class<?>[] params = method.getParameterTypes();
				if (params.length == 0 || params[0] != Context.class) continue;
				method.setAccessible(true);
				XposedBridge.hookMethod(method, HookGuard.before(
						QQEnhanceProfile.ID_DISABLE_HOT_UPDATE,
						"dex_patch_install_" + method.getName(), failures, param -> {
							if (!ModuleSettings.readBoolean(preferences, key)) return;
							param.setResult(null);
						}));
				dexHooks++;
			}
			if (dexHooks == 0) throw new NoSuchMethodException("DexPatchInstaller(Context, ...)");
			installed += dexHooks;
		} catch (Throwable failure) {
			anchorFailed(failures, "dex_patch_installer", failure);
		}

		// 5) ConfigServlet: strip hot patch configs (type 46) from RespGetConfig.config_list.
		try {
			final Class<?> servlet = Class.forName(
					QQEnhanceProfile.TARGET_CONFIG_SERVLET, false, loader);
			final Class<?> respClass = Class.forName(
					QQEnhanceProfile.TARGET_RESP_GET_CONFIG, false, loader);
			final Class<?> configClass = Class.forName(
					QQEnhanceProfile.TARGET_SPLASH_CONFIG, false, loader);
			final Field configListField = respClass.getField("config_list");
			final Field typeField = configClass.getField("type");
			final Method getList = configListField.getType().getMethod("get");
			final Method getType = typeField.getType().getMethod("get");
			int configHooks = 0;
			for (Method method : servlet.getDeclaredMethods()) {
				if (method.getReturnType() != void.class) continue;
				final Class<?>[] params = method.getParameterTypes();
				int respIndex = -1;
				for (int i = 0; i < params.length; i++) {
					if (params[i] == respClass) {
						respIndex = i;
						break;
					}
				}
				if (respIndex < 0) continue;
				final int index = respIndex;
				method.setAccessible(true);
				XposedBridge.hookMethod(method, HookGuard.before(
						QQEnhanceProfile.ID_DISABLE_HOT_UPDATE,
						"servlet_config_" + method.getName(), failures, param -> {
							if (!ModuleSettings.readBoolean(preferences, key)) return;
							if (param.args == null || index >= param.args.length) return;
							final Object resp = param.args[index];
							if (resp == null) return;
							final Object repeatField = configListField.get(resp);
							if (repeatField == null) return;
							final Object listObj = getList.invoke(repeatField);
							if (!(listObj instanceof List)) return;
							final List<?> list = (List<?>) listObj;
							final int removed = removeHotPatchConfigs(list, typeField, getType);
							if (removed > 0) {
								Log.i(TAG, "hot_update removed_configs=" + removed);
								if (list.isEmpty()) param.setResult(null);
							}
						}));
				configHooks++;
			}
			if (configHooks == 0) throw new NoSuchMethodException("ConfigServlet(RespGetConfig)");
			installed += configHooks;
		} catch (Throwable failure) {
			anchorFailed(failures, "config_servlet", failure);
		}

		// 6) Patch telemetry.
		try {
			final Class<?> reporter = Class.forName(
					QQEnhanceProfile.TARGET_PATCH_REPORTER, false, loader);
			int reportHooks = 0;
			for (Method method : reporter.getDeclaredMethods()) {
				if (!Modifier.isStatic(method.getModifiers())) continue;
				if (method.getReturnType() != void.class) continue;
				if (!method.getName().startsWith("report")) continue;
				method.setAccessible(true);
				XposedBridge.hookMethod(method, HookGuard.before(
						QQEnhanceProfile.ID_DISABLE_HOT_UPDATE,
						"patch_report_" + method.getName(), failures, param -> {
							if (!ModuleSettings.readBoolean(preferences, key)) return;
							param.setResult(null);
						}));
				reportHooks++;
			}
			if (reportHooks == 0) throw new NoSuchMethodException("PatchReporter.report*");
			installed += reportHooks;
		} catch (Throwable failure) {
			anchorFailed(failures, "patch_reporter", failure);
		}

		if (installed == 0) throw new IllegalStateException("no_hot_update_anchor_installed");
		Log.i(TAG, "installed id=" + QQEnhanceProfile.ID_DISABLE_HOT_UPDATE
				+ " anchors=" + installed);
	}

	private static int removeHotPatchConfigs(@NonNull List<?> list, @NonNull Field typeField,
			@NonNull Method getType) throws Exception {
		int removed = 0;
		final Iterator<?> iterator = list.iterator();
		while (iterator.hasNext()) {
			final Object config = iterator.next();
			if (config == null) continue;
			final Object fieldValue = typeField.get(config);
			if (fieldValue == null) continue;
			final Object value = getType.invoke(fieldValue);
			if (value instanceof Integer
					&& ((Integer) value).intValue() == QQEnhanceProfile.HOT_PATCH_CONFIG_TYPE) {
				iterator.remove();
				removed++;
			}
		}
		return removed;
	}

	private static void clearStagedPatchConfig(@NonNull ClassLoader loader) throws Exception {
		final Class<?> mmkvClass = Class.forName(QQEnhanceProfile.TARGET_MMKV, false, loader);
		Method mmkvWithId = null;
		for (Method method : mmkvClass.getDeclaredMethods()) {
			if (!Modifier.isStatic(method.getModifiers()) || !Modifier.isPublic(method.getModifiers())) continue;
			if (method.getReturnType() != mmkvClass) continue;
			final Class<?>[] params = method.getParameterTypes();
			if (params.length == 2 && params[0] == String.class && params[1] == int.class) {
				mmkvWithId = method;
				break;
			}
		}
		if (mmkvWithId == null) return;
		int multiProcessMode = 2; // MMKV.MULTI_PROCESS_MODE; the constant field may be inlined/removed.
		try {
			multiProcessMode = mmkvClass.getField("MULTI_PROCESS_MODE").getInt(null);
		} catch (NoSuchFieldException ignored) {}
		final Object mmkv = mmkvWithId.invoke(null, MMKV_ID, multiProcessMode);
		final String staged = mmkvGetString(mmkv, mmkvClass, KEY_PATCH_CONTENT);
		if (staged == null || staged.isEmpty()) return;
		if (!mmkvClearKeys(mmkv, mmkvClass, KEY_PATCH_CONTENT, KEY_PATCH_VERSION)) return;
		Log.i(TAG, "hot_update staged_config_cleared");
	}

	private static String mmkvGetString(Object mmkv, Class<?> mmkvClass, String key)
			throws Exception {
		if (mmkv instanceof SharedPreferences) {
			return ((SharedPreferences) mmkv).getString(key, null);
		}
		final Object value = mmkvClass.getMethod("getString", String.class, String.class)
				.invoke(mmkv, key, null);
		return value instanceof String ? (String) value : null;
	}

	private static boolean mmkvClearKeys(Object mmkv, Class<?> mmkvClass, String... keys)
			throws Exception {
		if (mmkv instanceof SharedPreferences) {
			final SharedPreferences.Editor editor = ((SharedPreferences) mmkv).edit();
			editor.putBoolean(KEY_REMOVE_PATCH, true);
			for (String key : keys) editor.remove(key);
			return editor.commit();
		}
		final Object editor = mmkvClass.getMethod("edit").invoke(mmkv);
		final Class<?> editorClass = editor.getClass();
		final Method putBoolean = editorClass.getMethod("putBoolean", String.class, boolean.class);
		final Method remove = editorClass.getMethod("remove", String.class);
		final Method commit = editorClass.getMethod("commit");
		putBoolean.invoke(editor, KEY_REMOVE_PATCH, true);
		for (String key : keys) remove.invoke(editor, key);
		return Boolean.TRUE.equals(commit.invoke(editor));
	}

	private static Method findDeclared(@NonNull Class<?> clazz, @NonNull String name,
			@NonNull Class<?>... params) {
		try {
			return clazz.getDeclaredMethod(name, params);
		} catch (NoSuchMethodException missing) {
			return null;
		}
	}

	private static void anchorFailed(@NonNull HookFailureStore failures, @NonNull String anchor,
			@NonNull Throwable failure) {
		failures.record(QQEnhanceProfile.ID_DISABLE_HOT_UPDATE, anchor, failure);
		Log.w(TAG, "hot_update anchor_failed anchor=" + anchor
				+ " type=" + failure.getClass().getSimpleName());
	}
}
