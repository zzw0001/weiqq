package io.github.imnotify.core.render;

import android.app.Notification;
import android.content.Context;
import android.widget.RemoteViews;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Adapter-owned layout transforms plugged into the shared framework rendering hooks. The
 * shared layer only knows the framework entry points and ownership stamp; every host-specific
 * RemoteViews decision lives behind this interface.
 */
public interface AppearanceTransform {
	enum Stage { COLLAPSED_HEADER, COMPACT_HEADS_UP, EXPANDED_HEADER }

	/** True only for notifications rendered by this module and owned by this adapter. */
	boolean owned(@NonNull String packageName, @NonNull Notification notification);

	/** Called before MessagingStyle.render; may adjust the framework style object (e.g. avatar). */
	default void applyAvatar(@NonNull AppearanceHookProfile.Avatar profile, @NonNull Object style,
			@NonNull Notification notification) throws Throwable {}

	/** Optional preparation before the expanded-header hook is installed. */
	default void prepareExpandedHeader() throws Throwable {}

	/**
	 * Applies a layout transform after the framework produced the default RemoteViews.
	 * Returning null or throwing keeps the original RemoteViews.
	 */
	@Nullable RemoteViews transform(@NonNull Stage stage, @NonNull Context context,
			@NonNull Notification notification, @NonNull RemoteViews original) throws Throwable;

	@NonNull default String logTag() {
		return "ImNotify.Appearance";
	}
}
