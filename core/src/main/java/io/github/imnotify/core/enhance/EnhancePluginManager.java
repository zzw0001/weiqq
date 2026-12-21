package io.github.imnotify.core.enhance;

import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Core-only plugin lifecycle: registration, process-scope gating, config lookup, isolated install
 * and cleanup. It knows nothing about WeChat class names or feature implementations.
 */
public final class EnhancePluginManager {
	public interface LogSink {
		void info(String message);
		void warn(String message);
	}

	private final List<EnhancePlugin> plugins = new ArrayList<>();
	private final List<EnhancePlugin> installed = new ArrayList<>();

	public synchronized void register(EnhancePlugin plugin) {
		plugins.add(plugin);
	}

	public synchronized List<EnhancePlugin> plugins() {
		return Collections.unmodifiableList(new ArrayList<>(plugins));
	}

	/** Installs only plugins enabled in preferences and allowed in the current process. */
	public synchronized void installForProcess(PluginContext context, LogSink log) {
		final List<EnhancePlugin> enabled = new ArrayList<>();
		for (EnhancePlugin plugin : plugins) {
			if (!plugin.processScope().matches(context.isPrimaryProcess())) continue;
			if (!context.isEnabled(plugin.key())) continue;
			enabled.add(plugin);
		}
		if (enabled.isEmpty()) return;

		final StringBuilder ids = new StringBuilder("[");
		for (int i = 0; i < enabled.size(); i++) {
			if (i > 0) ids.append(", ");
			ids.append(enabled.get(i).id());
		}
		ids.append(']');
		log.info("config process=" + context.processName() + " enabled=" + ids);

		for (EnhancePlugin plugin : enabled) {
			if (plugin.pending()) {
				log.info("pending key=" + plugin.key());
				continue;
			}
			try {
				plugin.install(context);
				installed.add(plugin);
				log.info("installed key=" + plugin.key());
			} catch (Throwable failure) {
				XposedBridge.rethrowFrameworkError(failure);
				try {
					context.failures().record(plugin.id(), "install", failure);
				} catch (Throwable ignored) {
					// Failure recording must never break plugin lifecycle handling.
				}
				log.warn("install_failed key=" + plugin.key() + " type=" + failure.getClass().getSimpleName());
			}
		}
	}

	public synchronized void uninstallAll() {
		for (int i = installed.size() - 1; i >= 0; i--) {
			try {
				installed.get(i).uninstall();
			} catch (Throwable ignored) {}
		}
		installed.clear();
	}
}
