package com.oasisfeng.nevo.decorators.wechat;

import android.content.SharedPreferences;
import android.util.Log;

import io.github.imnotify.core.adapter.AdapterContext;
import io.github.imnotify.core.enhance.EnhancePluginManager;
import io.github.imnotify.core.enhance.PluginContext;

/**
 * Thin WeChat-side bridge between the injected process and the core plugin manager. All feature
 * logic lives in EnhancePlugin implementations listed by {@link WeChatEnhanceCatalog}.
 */
public final class WeChatEnhanceHooks {
	private static final String TAG = "WeChat.Enhance";
	private static boolean sInstalled;

	private WeChatEnhanceHooks() {}

	public static synchronized void install(AdapterContext context, SharedPreferences preferences) {
		if (sInstalled) return;
		sInstalled = true;
		final PluginContext pluginContext = new PluginContext(context, TAG);
		if (pluginContext.isPrimaryProcess()) ModuleEntryHook.install(context);
		final EnhancePluginManager manager = new EnhancePluginManager();
		for (io.github.imnotify.core.enhance.EnhancePlugin plugin : WeChatEnhanceCatalog.plugins()) {
			manager.register(plugin);
		}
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
