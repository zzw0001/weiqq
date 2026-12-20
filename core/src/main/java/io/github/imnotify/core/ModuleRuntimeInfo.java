package io.github.imnotify.core;

/**
 * Process-wide runtime identity of the module APK. Library modules cannot read the final
 * applicationId from their own BuildConfig, so the injection entry point publishes it once.
 */
public final class ModuleRuntimeInfo {
	private static volatile String sModulePackage = "";

	private ModuleRuntimeInfo() {}

	public static void setModulePackage(String packageName) {
		sModulePackage = packageName == null ? "" : packageName;
	}

	public static String modulePackage() {
		return sModulePackage;
	}
}
