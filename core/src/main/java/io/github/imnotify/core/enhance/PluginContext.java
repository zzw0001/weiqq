package io.github.imnotify.core.enhance;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import io.github.imnotify.core.adapter.AdapterContext;
import io.github.imnotify.core.config.ModuleSettings;

/** Services shared by all enhancement plugins of one injected process. */
public final class PluginContext {
	private final AdapterContext adapter;
	private final String tag;
	private final HookRegistry hooks = new HookRegistry();
	private final boolean primaryProcess;
	private volatile HookFailureStore failures;

	public PluginContext(@NonNull AdapterContext adapter, @NonNull String tag) {
		this.adapter = adapter;
		this.tag = tag;
		this.primaryProcess = adapter.packageName.equals(adapter.processName);
	}

	public String processName() { return adapter.processName; }
	public String packageName() { return adapter.packageName; }
	public ClassLoader classLoader() { return adapter.classLoader; }
	public SharedPreferences preferences() { return adapter.preferences; }
	public AdapterContext adapter() { return adapter; }
	public String tag() { return tag; }
	public boolean isPrimaryProcess() { return primaryProcess; }
	public boolean isEnabled(String key) { return ModuleSettings.readBoolean(adapter.preferences, key); }
	public HookRegistry hooks() { return hooks; }

	@Nullable public Context appContext() { return adapter.appContext(); }

	/** Lazy failure log shared by this plugin context; safe to call from any injected thread. */
	@NonNull public HookFailureStore failures() {
		HookFailureStore current = failures;
		if (current != null) return current;
		synchronized (this) {
			if (failures == null) failures = HookFailureStore.forContext(appContext());
			return failures;
		}
	}

	/** Releases every hook tracked by this plugin through {@link #hooks()}. */
	public void release() { hooks.releaseAll(); }
}
