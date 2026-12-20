package io.github.imnotify.adapter.qq;

import android.app.Notification;
import android.os.Bundle;
import android.service.notification.StatusBarNotification;

import androidx.annotation.NonNull;

/**
 * Read-only capability probe for QQ. It only inspects standard Notification fields
 * (template, extras key presence, actions/RemoteInput) and never logs message content,
 * contact names or account identifiers.
 */
public final class QQSignalProbe {
	public record Signals(boolean messagingStyle, boolean hasActions, boolean hasFreeFormRemoteInput,
			boolean hasPicture, boolean hasChannel, int extraKeyCount) {}

	private QQSignalProbe() {}

	@NonNull
	public static Signals inspect(@NonNull Notification notification) {
		Bundle extras = notification.extras;
		String template = extras == null ? null : extras.getString(Notification.EXTRA_TEMPLATE);
		boolean messaging = template != null && template.contains("MessagingStyle");
		boolean hasActions = notification.actions != null && notification.actions.length > 0;
		boolean freeForm = false;
		if (notification.actions != null) {
			for (Notification.Action action : notification.actions) {
				if (action == null) continue;
				android.app.RemoteInput[] inputs = action.getRemoteInputs();
				if (inputs == null) continue;
				for (android.app.RemoteInput input : inputs) {
					if (input != null && input.getAllowFreeFormInput()) freeForm = true;
				}
			}
		}
		boolean picture = extras != null && extras.get(Notification.EXTRA_PICTURE) != null;
		return new Signals(messaging, hasActions, freeForm, picture,
				notification.getChannelId() != null, extras == null ? 0 : extras.keySet().size());
	}

	@NonNull
	public static Signals inspect(@NonNull StatusBarNotification sbn) {
		return inspect(sbn.getNotification());
	}
}
