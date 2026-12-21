package io.github.imnotify.adapter.qq;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.oasisfeng.nevo.xposed.compat.XC_MethodHook;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.imnotify.core.config.ModuleSettings;
import io.github.imnotify.core.enhance.HookGuard;
import io.github.imnotify.core.enhance.PluginContext;

/**
 * Redirects received QQ file downloads to a user-configured folder. Verified on 9.2.70/13350:
 * - VFSAssistantUtils.getSDKPrivatePath(String) resolves QQ's received-file paths under
 *   .../Tencent/QQfile_recv; existing files are left untouched;
 * - GuildMsgApiImpl.getNTKernelExtDataPath() returns the file save root for guild/NT paths.
 * The default redirect folder is /storage/emulated/0/Download/QQ; path creation and canonical
 * containment checks run before redirecting, otherwise the original path is preserved. Logs never
 * contain file paths.
 */
final class DownloadRedirectHook {
	private static final String TAG = "ImNotify.QQ.Enhance";
	static final String DEFAULT_DIR = "/storage/emulated/0/Download/QQ";
	private static final AtomicBoolean LOGGED = new AtomicBoolean();

	private DownloadRedirectHook() {}

	static void install(@NonNull PluginContext context, @NonNull String key) throws Throwable {
		QQEnhanceSupport.requireSupported(context, QQEnhanceProfile.ID_DOWNLOAD_REDIRECT);
		final ClassLoader loader = context.classLoader();
		final SharedPreferences preferences = context.preferences();
		final String defaultPrefix = defaultRecvPrefix(context.appContext());
		int installed = 0;

		// 1) VFS private path resolution used by file downloads.
		try {
			final Class<?> vfs = Class.forName(
					QQEnhanceProfile.TARGET_VFS_ASSISTANT_UTILS, false, loader);
			final Method getPrivatePath = vfs.getDeclaredMethod(
					QQEnhanceProfile.METHOD_GET_SDK_PRIVATE_PATH, String.class);
			if (getPrivatePath.getReturnType() != String.class) {
				throw new NoSuchMethodException("VFSAssistantUtils.getSDKPrivatePath(String)");
			}
			getPrivatePath.setAccessible(true);
			XposedBridge.hookMethod(getPrivatePath, HookGuard.after(
					QQEnhanceProfile.ID_DOWNLOAD_REDIRECT, "vfs_private_path",
					context.failures(), param -> {
						if (!ModuleSettings.readBoolean(preferences, key)) return;
						final Object raw = param.getResult();
						if (!(raw instanceof String)) return;
						final String original = (String) raw;
						if (original.isEmpty()) return;
						final File existing = new File(original);
						if (existing.exists() && existing.isFile()) return;
						final String redirected = redirect(preferences, defaultPrefix, original);
						if (redirected == null) return;
						param.setResult(redirected);
						if (LOGGED.compareAndSet(false, true)) {
							Log.i(TAG, "download_redirect applied");
						}
					}));
			installed++;
		} catch (Throwable failure) {
			context.failures().record(QQEnhanceProfile.ID_DOWNLOAD_REDIRECT,
					"vfs_private_path", failure);
			Log.w(TAG, "download_redirect anchor_failed anchor=vfs_private_path type="
					+ failure.getClass().getSimpleName());
		}

		// 2) Guild/NT external data root.
		try {
			final Class<?> guild = Class.forName(
					QQEnhanceProfile.TARGET_GUILD_MSG_API_IMPL, false, loader);
			final Method extDataPath = guild.getDeclaredMethod(
					QQEnhanceProfile.METHOD_GET_NT_KERNEL_EXT_DATA_PATH);
			if (extDataPath.getReturnType() != String.class || extDataPath.getParameterCount() != 0) {
				throw new NoSuchMethodException("GuildMsgApiImpl.getNTKernelExtDataPath()");
			}
			extDataPath.setAccessible(true);
			XposedBridge.hookMethod(extDataPath, HookGuard.after(
					QQEnhanceProfile.ID_DOWNLOAD_REDIRECT, "guild_ext_data_path",
					context.failures(), param -> {
						if (!ModuleSettings.readBoolean(preferences, key)) return;
						final File dir = ensureTargetDir(preferences);
						if (dir != null) param.setResult(dir.getAbsolutePath());
					}));
			installed++;
		} catch (Throwable failure) {
			context.failures().record(QQEnhanceProfile.ID_DOWNLOAD_REDIRECT,
					"guild_ext_data_path", failure);
			Log.w(TAG, "download_redirect anchor_failed anchor=guild_ext_data_path type="
					+ failure.getClass().getSimpleName());
		}

		if (installed == 0) throw new IllegalStateException("no_download_redirect_anchor_installed");
		Log.i(TAG, "installed id=" + QQEnhanceProfile.ID_DOWNLOAD_REDIRECT
				+ " anchors=" + installed);
	}

	@NonNull static String defaultRecvPrefix(@Nullable Context appContext) {
		if (appContext != null) {
			try {
				File ext = appContext.getExternalFilesDir(null);
				if (ext == null) ext = appContext.getExternalCacheDir();
				if (ext != null) {
					final File parent = ext.getParentFile();
					if (parent != null) {
						return new File(parent, QQEnhanceProfile.QQ_RECV_RELATIVE_DIR)
								.getAbsolutePath().replace('\\', '/');
					}
				}
			} catch (Throwable ignored) {
				// Fall through to the standard QQ external path below.
			}
		}
		return "/storage/emulated/0/Android/data/com.tencent.mobileqq/"
				+ QQEnhanceProfile.QQ_RECV_RELATIVE_DIR;
	}

	@Nullable static String relativeForRedirect(@Nullable String defaultPrefix,
			@Nullable String original) {
		if (defaultPrefix == null || original == null) return null;
		final String prefix = normalizeSlash(defaultPrefix);
		final String path = normalizeSlash(original);
		if (path.equals(prefix)) return "";
		final String prefixWithSlash = prefix.endsWith("/") ? prefix : prefix + "/";
		if (!path.startsWith(prefixWithSlash)) return null;
		final String relative = path.substring(prefixWithSlash.length());
		if (relative.isEmpty() || relative.startsWith("/") || relative.contains("..")) return null;
		return relative;
	}

	@Nullable private static String redirect(@NonNull SharedPreferences preferences,
			@NonNull String defaultPrefix, @NonNull String original) {
		final String relative = relativeForRedirect(defaultPrefix, original);
		if (relative == null) return null;
		final File dir = ensureTargetDir(preferences);
		if (dir == null) return null;
		try {
			final String root = dir.getCanonicalPath();
			final File target = relative.isEmpty() ? dir : new File(dir, relative);
			final String targetPath = target.getCanonicalPath();
			if (!targetPath.equals(root) && !targetPath.startsWith(root + File.separator)) {
				return null;
			}
			final File parent = target.getParentFile();
			if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.isDirectory()) {
				return null;
			}
			return targetPath;
		} catch (IOException | SecurityException invalid) {
			return null;
		}
	}

	@Nullable private static File ensureTargetDir(@NonNull SharedPreferences preferences) {
		String configured = ModuleSettings.readString(
				preferences, ModuleSettings.KEY_QQ_DOWNLOAD_REDIRECT_DIR).trim();
		if (configured.isEmpty()) configured = DEFAULT_DIR;
		configured = configured.replace('\\', '/');
		if (!configured.startsWith("/")) configured = "/storage/emulated/0/" + configured;
		while (configured.length() > 1 && configured.endsWith("/")) {
			configured = configured.substring(0, configured.length() - 1);
		}
		final File dir = new File(configured);
		if (dir.exists() && !dir.isDirectory()) return null;
		if (!dir.exists() && !dir.mkdirs() && !dir.isDirectory()) return null;
		return dir.isDirectory() && dir.canWrite() ? dir : null;
	}

	@NonNull private static String normalizeSlash(@NonNull String value) {
		String out = value.replace('\\', '/');
		while (out.length() > 1 && out.endsWith("/")) out = out.substring(0, out.length() - 1);
		return out;
	}
}
