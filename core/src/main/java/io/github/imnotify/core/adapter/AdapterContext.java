package io.github.imnotify.core.adapter;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/** Per-process injection context handed to adapters by the module entry point. */
public final class AdapterContext {
	public final String processName;
	public final String packageName;
	public final ClassLoader classLoader;
	public final SharedPreferences preferences;
	@Nullable private volatile Context appContext;

	public AdapterContext(@NonNull String processName, @NonNull String packageName,
			@NonNull ClassLoader classLoader, @Nullable SharedPreferences preferences) {
		this.processName = processName;
		this.packageName = packageName;
		this.classLoader = classLoader;
		this.preferences = preferences;
	}

	public void attachAppContext(@Nullable Context context) {
		if (context == null) return;
		Context application = context.getApplicationContext();
		appContext = application != null ? application : context;
	}

	@Nullable public Context appContext() {
		return appContext;
	}
}
