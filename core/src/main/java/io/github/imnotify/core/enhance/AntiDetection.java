package io.github.imnotify.core.enhance;

/**
 * Core anti-detection policy hooks. Skeleton only: concrete guards are enabled in a later phase so
 * that feature plugins never carry their own detection-bypass code.
 */
public final class AntiDetection {
	/**
	 * Anchor used by host stack-trace probing (same anchor as wcx PreventXposedDetection):
	 * searchPackages("com.tencent.mm.app"), usingEqStrings("com.zte.heartyservice.SCC.FrameworkBridge").
	 */
	public static final String STACK_PROBE_ANCHOR = "com.zte.heartyservice.SCC.FrameworkBridge";

	private AntiDetection() {}

	/** Installs optional stack-trace / probing guards for the current process. */
	public static void install(PluginContext context) {
		// TODO(phase-2): hook the stack-probe predicate and force boolean results to false.
		// TODO(phase-3): optional native flag file for /proc/self/maps token hiding.
	}

	/** Redacts module paths and package markers before writing diagnostic logs. */
	public static String sanitize(String message) {
		if (message == null) return "";
		return message.replace("io.github.imnotify", "imnotify")
				.replace("/data/app/", "<app>/")
				.replace("/data/data/", "<data>/");
	}
}
