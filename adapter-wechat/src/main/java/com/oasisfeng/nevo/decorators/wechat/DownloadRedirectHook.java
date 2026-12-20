package com.oasisfeng.nevo.decorators.wechat;

import android.content.SharedPreferences;
import android.util.Log;

import com.oasisfeng.nevo.xposed.compat.XC_MethodHook;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.io.File;
import java.lang.reflect.Method;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.github.imnotify.core.adapter.AdapterContext;
import io.github.imnotify.core.config.ModuleSettings;

/**
 * Redirects received chat file downloads to a user-configured folder. Anchors verified against
 * WeChat 8.0.80:
 * - com.tencent.mm.vfs.t7.b(String) -> base attachment directory
 * - com.tencent.mm.pluginsdk.model.app.k0.u(long, String, String, String) -> initDownloadAttach path
 * - com.tencent.mm.pluginsdk.model.app.k0.v(String, long, String, int, String, String, long, int, String, int) -> record path
 */
final class DownloadRedirectHook {
	private static final String TAG = "WeChat.Enhance";
	private static final String DEFAULT_DIR = "/storage/emulated/0/Download/WeiXin";
	private static final Pattern TAG_TITLE = Pattern.compile("<title(?:\\s[^>]*)?>(.*?)</title>", Pattern.DOTALL);
	private static final Pattern TAG_FILENAME = Pattern.compile("<filename(?:\\s[^>]*)?>(.*?)</filename>", Pattern.DOTALL);
	private static final Pattern TAG_FILEEXT = Pattern.compile("<fileext(?:\\s[^>]*)?>(.*?)</fileext>", Pattern.DOTALL);

	private DownloadRedirectHook() {}

	static void install(AdapterContext context, SharedPreferences preferences, String key) {
		try {
			final Method baseDir = Class.forName("com.tencent.mm.vfs.t7", false, context.classLoader)
					.getDeclaredMethod("b", String.class);
			baseDir.setAccessible(true);
			XposedBridge.hookMethod(baseDir, new XC_MethodHook() {
				@Override protected void beforeHookedMethod(MethodHookParam param) {
					if (!ModuleSettings.readBoolean(preferences, key)) return;
					if (!"attachment".equals(param.args[0])) return;
					final File dir = ensureDir(preferences);
					if (dir != null) param.setResult(dir.getAbsolutePath());
				}
			});
			Log.i(TAG, "download_redirect hooked=com.tencent.mm.vfs.t7.b");
		} catch (Throwable failure) {
			Log.w(TAG, "download_redirect vfs hook unavailable type=" + failure.getClass().getSimpleName());
		}

		try {
			final Class<?> appMsg = Class.forName("com.tencent.mm.pluginsdk.model.app.k0", false, context.classLoader);
			final Method initAttach = appMsg.getDeclaredMethod("u", long.class, String.class, String.class, String.class);
			initAttach.setAccessible(true);
			XposedBridge.hookMethod(initAttach, new XC_MethodHook() {
				@Override protected void beforeHookedMethod(MethodHookParam param) {
					if (!ModuleSettings.readBoolean(preferences, key)) return;
					final File dir = ensureDir(preferences);
					if (dir == null) return;
					final String msgXml = param.args[2] instanceof String ? (String) param.args[2] : "";
					final String currentPath = param.args[3] instanceof String ? (String) param.args[3] : null;
					final String target = buildTarget(dir, msgXml, currentPath);
					if (target != null) {
						param.args[3] = target;
						Log.i(TAG, "download_redirect attach path=" + target);
					}
				}
			});
			final Method insertRecord = appMsg.getDeclaredMethod("v", String.class, long.class, String.class, int.class,
					String.class, String.class, long.class, int.class, String.class, int.class);
			insertRecord.setAccessible(true);
			XposedBridge.hookMethod(insertRecord, new XC_MethodHook() {
				@Override protected void beforeHookedMethod(MethodHookParam param) {
					if (!ModuleSettings.readBoolean(preferences, key)) return;
					if (!(param.args[0] instanceof String)) return;
					final File dir = ensureDir(preferences);
					if (dir == null) return;
					final String current = (String) param.args[0];
					if (isUnder(dir, current)) return;
					final String target = buildTarget(dir, null, current);
					if (target != null) {
						param.args[0] = target;
						Log.i(TAG, "download_redirect record path=" + target);
					}
				}
			});
			Log.i(TAG, "download_redirect hooked=AppMsgLogic.u/v");
		} catch (Throwable failure) {
			Log.w(TAG, "download_redirect appmsg hook unavailable type=" + failure.getClass().getSimpleName());
		}
	}

	private static File ensureDir(SharedPreferences preferences) {
		String configured = ModuleSettings.readString(preferences, ModuleSettings.KEY_WX_DOWNLOAD_REDIRECT_DIR).trim();
		if (configured.isEmpty()) configured = DEFAULT_DIR;
		configured = configured.replace('\\', '/');
		if (!configured.startsWith("/")) configured = "/storage/emulated/0/" + configured;
		while (configured.length() > 1 && configured.endsWith("/")) configured = configured.substring(0, configured.length() - 1);
		final File dir = new File(configured);
		if (dir.exists() && !dir.isDirectory()) return null;
		if (!dir.exists() && !dir.mkdirs() && !dir.isDirectory()) return null;
		return dir;
	}

	private static String buildTarget(File dir, String msgXml, String currentPath) {
		String name = null;
		String ext = null;
		if (msgXml != null) {
			name = xmlValue(TAG_TITLE, msgXml);
			if (name == null) name = xmlValue(TAG_FILENAME, msgXml);
			ext = xmlValue(TAG_FILEEXT, msgXml);
		}
		if (name == null && currentPath != null) name = new File(currentPath.replace('\\', '/')).getName();
		if (name == null || name.trim().isEmpty()) return null;
		name = new File(name.trim().replace('\\', '/')).getName();
		if (ext != null) {
			ext = ext.trim().replaceAll("^[.]+", "");
			final int slash = ext.indexOf('/');
			if (slash >= 0) ext = ext.substring(0, slash);
			if (!ext.isEmpty() && !name.toLowerCase(Locale.ROOT).endsWith("." + ext.toLowerCase(Locale.ROOT))) {
				name = name + "." + ext;
			}
		}
		File candidate = new File(dir, name);
		int index = 1;
		while (candidate.exists() && index < 100) candidate = new File(dir, index++ + "_" + name);
		return candidate.getAbsolutePath();
	}

	private static boolean isUnder(File dir, String path) {
		if (path == null) return false;
		final String base = dir.getAbsolutePath();
		final String target = new File(path).getAbsolutePath();
		return target.equals(base) || target.startsWith(base + File.separator);
	}

	private static String xmlValue(Pattern pattern, String xml) {
		final Matcher m = pattern.matcher(xml);
		if (!m.find()) return null;
		final String value = m.group(1).trim();
		return value.isEmpty() ? null : value.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
				.replace("&quot;", "\"").replace("&apos;", "'");
	}
}
