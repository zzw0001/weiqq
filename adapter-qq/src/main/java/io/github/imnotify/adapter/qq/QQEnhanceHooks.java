package io.github.imnotify.adapter.qq;

import android.util.Log;

import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import io.github.imnotify.core.adapter.AdapterContext;
import io.github.imnotify.core.enhance.EnhancePlugin;
import io.github.imnotify.core.enhance.EnhancePluginManager;
import io.github.imnotify.core.enhance.PluginContext;

/**
 * QQ-side bridge between the injected process and the core plugin manager. Each enabled plugin is
 * installed independently; failures are isolated and recorded by the core failure store.
 */
public final class QQEnhanceHooks {
	private static final String TAG = "ImNotify.QQ.Enhance";
	private static boolean sInstalled;

	private QQEnhanceHooks() {}

	public static synchronized void install(AdapterContext context) {
		if (sInstalled) return;
		sInstalled = true;
		final PluginContext pluginContext = new PluginContext(context, TAG);
		final EnhancePluginManager manager = new EnhancePluginManager();
		for (EnhancePlugin plugin : QQEnhanceCatalog.plugins()) manager.register(plugin);
		manager.installForProcess(pluginContext, new EnhancePluginManager.LogSink() {
			@Override public void info(String message) {
				Log.i(TAG, message);
			}

			@Override public void warn(String message) {
				Log.w(TAG, message);
			}
		});
		// The "+" popup WQ entry is built-in navigation, not a user-facing feature module:
		// it has no settings row and installs independently of enhancement toggles.
		if (pluginContext.isPrimaryProcess()) {
			try {
				PlusMenuEntryHook.install(pluginContext);
			} catch (Throwable failure) {
				XposedBridge.rethrowFrameworkError(failure);
				try {
					pluginContext.failures().record(QQEnhanceProfile.ID_PLUS_MENU, "install", failure);
				} catch (Throwable ignored) {}
				Log.w(TAG, "install_failed key=plus_menu_entry type="
						+ failure.getClass().getSimpleName());
			}
		}
	}
}
