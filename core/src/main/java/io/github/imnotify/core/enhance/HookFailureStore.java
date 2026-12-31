package io.github.imnotify.core.enhance;

import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Local, bounded failure log for module hook exceptions (foundation for the in-module crash
 * prompt). When a host app context is available it persists into the injected process' private
 * SharedPreferences; otherwise it stays in memory so unit tests and early startup paths still work.
 * Records are deliberately metadata-only and never contain message text, file paths or transcripts.
 */
public final class HookFailureStore {
	public static final String PREFERENCES_NAME = "imnotify_hook_failures";
	public static final int MAX_RECORDS = 30;
	public static final String PROVIDER_AUTHORITY = "io.github.imnotify.hookfailures";
	public static final String PROVIDER_URI = "content://" + PROVIDER_AUTHORITY;
	public static final String METHOD_RECORD = "record";
	public static final String EXTRA_PLUGIN_ID = "plugin_id";
	public static final String EXTRA_HOOK = "hook";
	public static final String EXTRA_ERROR_TYPE = "error_type";
	public static final String EXTRA_FRAME = "frame";
	private static final String KEY_RECORDS = "records";
	private static final int MAX_FIELD_LENGTH = 180;
	private static final String FIELD_SEPARATOR = "\t";

	@Nullable private final SharedPreferences preferences;
	@Nullable private final ContentResolver providerResolver;
	@Nullable private final Uri providerUri;
	private final List<HookFailure> memory = new ArrayList<>();

	public HookFailureStore(@Nullable SharedPreferences preferences) {
		this(preferences, null, null);
	}

	private HookFailureStore(@Nullable SharedPreferences preferences,
			@Nullable ContentResolver providerResolver, @Nullable Uri providerUri) {
		this.preferences = preferences;
		this.providerResolver = providerResolver;
		this.providerUri = providerUri;
	}

	@NonNull public static HookFailureStore forContext(@Nullable Context context) {
		if (context == null) return new HookFailureStore(null);
		try {
			final Context app = context.getApplicationContext();
			final Context target = app != null ? app : context;
			return new HookFailureStore(
					target.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE));
		} catch (Throwable ignored) {
			return new HookFailureStore(null);
		}
	}

	/**
	 * Store used inside injected host processes: metadata is forwarded to the module app's
	 * exported provider (which owns the local record file), with the host-local preferences kept
	 * as a fallback when the provider is temporarily unavailable.
	 */
	@NonNull public static HookFailureStore forInjectedContext(@Nullable Context context) {
		if (context == null) return new HookFailureStore(null);
		try {
			final Context app = context.getApplicationContext();
			final Context target = app != null ? app : context;
			final SharedPreferences fallback =
					target.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE);
			return new HookFailureStore(fallback, target.getContentResolver(),
					Uri.parse(PROVIDER_URI));
		} catch (Throwable ignored) {
			return new HookFailureStore(null);
		}
	}

	/** Records a hook exception, coalescing identical failures and trimming to the newest records. */
	public synchronized void record(@NonNull String pluginId, @NonNull String hook,
			@NonNull Throwable failure) {
		final String safePlugin = token(pluginId, "unknown");
		final String safeHook = token(hook, "hook");
		final String errorType = token(failure.getClass().getName(), "Throwable");
		final String frame = topFrame(failure);
		if (sendToProvider(safePlugin, safeHook, errorType, frame)) return;
		recordInternal(safePlugin, safeHook, errorType, frame, System.currentTimeMillis());
	}

	/** Appends already-captured metadata; used by the module app provider after sanitizing again. */
	public synchronized void recordSanitized(@Nullable String pluginId, @Nullable String hook,
			@Nullable String errorType, @Nullable String frame) {
		recordInternal(token(pluginId, "unknown"), token(hook, "hook"),
				token(errorType, "Throwable"), token(frame, "unknown"),
				System.currentTimeMillis());
	}

	private boolean sendToProvider(@NonNull String pluginId, @NonNull String hook,
			@NonNull String errorType, @NonNull String frame) {
		if (providerResolver == null || providerUri == null) return false;
		try {
			final Bundle extras = new Bundle();
			extras.putString(EXTRA_PLUGIN_ID, pluginId);
			extras.putString(EXTRA_HOOK, hook);
			extras.putString(EXTRA_ERROR_TYPE, errorType);
			extras.putString(EXTRA_FRAME, frame);
			final Bundle result = providerResolver.call(providerUri, METHOD_RECORD, null, extras);
			return result != null;
		} catch (Throwable failure) {
			return false;
		}
	}

	private void recordInternal(@NonNull String safePlugin, @NonNull String safeHook,
			@NonNull String errorType, @NonNull String frame, long now) {
		final List<HookFailure> records = load();
		HookFailure merged = null;
		for (int i = 0; i < records.size(); i++) {
			final HookFailure existing = records.get(i);
			if (existing.pluginId.equals(safePlugin) && existing.hook.equals(safeHook)
					&& existing.errorType.equals(errorType) && existing.frame.equals(frame)) {
				records.remove(i);
				merged = new HookFailure(now, safePlugin, safeHook, errorType, frame,
						existing.count + 1);
				break;
			}
		}
		records.add(merged != null ? merged
				: new HookFailure(now, safePlugin, safeHook, errorType, frame, 1));
		while (records.size() > MAX_RECORDS) records.remove(0);
		save(records);
	}

	@NonNull public synchronized List<HookFailure> read() {
		return Collections.unmodifiableList(load());
	}

	public synchronized void clear() {
		memory.clear();
		if (preferences == null) return;
		try {
			preferences.edit().remove(KEY_RECORDS).apply();
		} catch (RuntimeException ignored) {
			// Best-effort cleanup.
		}
	}

	/** First stack frame outside reflection/bridge internals, sanitized to a single metadata token. */
	@NonNull public static String topFrame(@NonNull Throwable failure) {
		final StackTraceElement[] frames = failure.getStackTrace();
		if (frames == null) return "unknown";
		for (StackTraceElement element : frames) {
			if (element == null) continue;
			final String cls = element.getClassName();
			if (cls == null || cls.startsWith("java.lang.reflect.")
					|| cls.startsWith("com.oasisfeng.nevo.xposed.compat.")) continue;
			return token(cls + "." + element.getMethodName() + ":" + element.getLineNumber(),
					"unknown");
		}
		return "unknown";
	}

	/** Strips separators/newlines and bounds one metadata field so no payload can be smuggled in. */
	@NonNull static String token(@Nullable String value, @NonNull String fallback) {
		if (value == null) return fallback;
		final StringBuilder out = new StringBuilder(Math.min(value.length(), MAX_FIELD_LENGTH));
		for (int i = 0; i < value.length() && out.length() < MAX_FIELD_LENGTH; i++) {
			final char ch = value.charAt(i);
			if (ch == '\t' || ch == '\n' || ch == '\r') out.append(' ');
			else if (ch == '|') out.append('/');
			else out.append(ch);
		}
		final String cleaned = out.toString().trim();
		return cleaned.isEmpty() ? fallback : cleaned;
	}

	@NonNull private List<HookFailure> load() {
		final List<HookFailure> out = new ArrayList<>();
		if (preferences == null) {
			out.addAll(memory);
			return out;
		}
		try {
			final String raw = preferences.getString(KEY_RECORDS, "");
			if (raw == null || raw.isEmpty()) return out;
			for (String line : raw.split("\n")) {
				final HookFailure failure = parse(line);
				if (failure != null) out.add(failure);
			}
		} catch (RuntimeException ignored) {
			// Corrupt or unavailable store: fall back to an empty history.
		}
		return out;
	}

	private void save(@NonNull List<HookFailure> records) {
		memory.clear();
		memory.addAll(records);
		if (preferences == null) return;
		final StringBuilder raw = new StringBuilder();
		for (int i = 0; i < records.size(); i++) {
			final HookFailure failure = records.get(i);
			if (i > 0) raw.append('\n');
			raw.append(failure.timestampMillis).append(FIELD_SEPARATOR)
					.append(failure.count).append(FIELD_SEPARATOR)
					.append(failure.pluginId).append(FIELD_SEPARATOR)
					.append(failure.hook).append(FIELD_SEPARATOR)
					.append(failure.errorType).append(FIELD_SEPARATOR)
					.append(failure.frame);
		}
		try {
			preferences.edit().putString(KEY_RECORDS, raw.toString()).apply();
		} catch (RuntimeException ignored) {
			// Keep the in-memory mirror if persistence is unavailable.
		}
	}

	@Nullable private static HookFailure parse(@NonNull String line) {
		final String[] fields = line.split(FIELD_SEPARATOR, -1);
		if (fields.length != 6) return null;
		try {
			return new HookFailure(Long.parseLong(fields[0]), fields[2], fields[3], fields[4],
					fields[5], Integer.parseInt(fields[1]));
		} catch (NumberFormatException ignored) {
			return null;
		}
	}
}
