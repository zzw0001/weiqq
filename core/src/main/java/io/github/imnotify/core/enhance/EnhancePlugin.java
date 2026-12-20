package io.github.imnotify.core.enhance;

/**
 * One independently loadable WeChat enhancement. Implementations must not reference host classes
 * statically: resolve them lazily inside {@link #install(PluginContext)} so a disabled plugin is
 * never class-loaded or resolved.
 */
public interface EnhancePlugin {
	/** ModuleSettings boolean key controlling this plugin. */
	String key();

	/** Stable short id used in diagnostics and the UI catalog. */
	String id();

	EnhanceRisk risk();

	ProcessScope processScope();

	/**
	 * True while only the metadata skeleton exists. The manager logs it as pending and never calls
	 * {@link #install(PluginContext)}.
	 */
	default boolean pending() {
		return false;
	}

	/** Installs hooks for the current host process. Must be safe to skip when disabled. */
	default void install(PluginContext context) throws Throwable {
	}

	default void uninstall() {
	}
}
