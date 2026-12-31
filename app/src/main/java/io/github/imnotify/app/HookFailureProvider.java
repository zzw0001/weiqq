package io.github.imnotify.app;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import io.github.imnotify.core.enhance.HookFailureStore;

/**
 * Receives metadata-only Hook failure records from module code injected into host processes and
 * stores them in the module app's private preferences so the diagnostics UI can display them.
 * The provider is exported because injected code runs under the host app's UID; it accepts only
 * sanitized plugin/hook/error/frame labels and never message content, file paths or transcripts.
 */
public final class HookFailureProvider extends ContentProvider {
	@Override public boolean onCreate() {
		return true;
	}

	@Override @Nullable public Cursor query(@NonNull Uri uri, @Nullable String[] projection,
			@Nullable String selection, @Nullable String[] selectionArgs,
			@Nullable String sortOrder) {
		return null;
	}

	@Override @Nullable public String getType(@NonNull Uri uri) {
		return null;
	}

	@Override @Nullable public Uri insert(@NonNull Uri uri, @Nullable ContentValues values) {
		return null;
	}

	@Override public int delete(@NonNull Uri uri, @Nullable String selection,
			@Nullable String[] selectionArgs) {
		return 0;
	}

	@Override public int update(@NonNull Uri uri, @Nullable ContentValues values,
			@Nullable String selection, @Nullable String[] selectionArgs) {
		return 0;
	}

	@Override @Nullable public synchronized Bundle call(@NonNull String method,
			@Nullable String arg, @Nullable Bundle extras) {
		if (HookFailureStore.METHOD_RECORD.equals(method) && extras != null && getContext() != null
				&& isAllowedCaller()) {
			try {
				final HookFailureStore store = HookFailureStore.forContext(getContext());
				store.recordSanitized(
						extras.getString(HookFailureStore.EXTRA_PLUGIN_ID),
						extras.getString(HookFailureStore.EXTRA_HOOK),
						extras.getString(HookFailureStore.EXTRA_ERROR_TYPE),
						extras.getString(HookFailureStore.EXTRA_FRAME));
			} catch (Throwable ignored) {
				// Provider record failures must never break the host app.
			}
		}
		return new Bundle();
	}

	private boolean isAllowedCaller() {
		final int uid = Binder.getCallingUid();
		if (uid == Process.myUid()) return true;
		final String[] packages = getContext().getPackageManager().getPackagesForUid(uid);
		if (packages == null) return false;
		for (String pkg : packages) {
			if ("com.tencent.mobileqq".equals(pkg) || "com.tencent.mm".equals(pkg)) return true;
		}
		return false;
	}
}
