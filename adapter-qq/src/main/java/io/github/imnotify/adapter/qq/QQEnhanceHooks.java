package io.github.imnotify.adapter.qq;

import android.util.Log;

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
	}
}
