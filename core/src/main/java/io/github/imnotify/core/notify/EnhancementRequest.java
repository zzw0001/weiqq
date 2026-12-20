package io.github.imnotify.core.notify;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/** Standard inputs of one NotificationManager.notify call. Contains no host-specific classes. */
public final class EnhancementRequest {
	public final Context context;
	public final NotificationManager notificationManager;
	@Nullable public final String tag;
	public final int id;
	public final Notification notification;
	@Nullable public final SharedPreferences preferences;

	public EnhancementRequest(@NonNull Context context, @NonNull NotificationManager notificationManager,
			@Nullable String tag, int id, @NonNull Notification notification, @Nullable SharedPreferences preferences) {
		this.context = context;
		this.notificationManager = notificationManager;
		this.tag = tag;
		this.id = id;
		this.notification = notification;
		this.preferences = preferences;
	}
}
