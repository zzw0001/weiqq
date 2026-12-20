package io.github.imnotify.core.reply;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/** Shared action builders with the required PendingIntent mutability rules. */
public final class NotificationActions {
	private NotificationActions() {}

	/**
	 * PendingIntent flags for intents that receive RemoteInput fill-ins.
	 * Android 12+ requires an explicit mutability flag; such intents must be explicit (package set).
	 */
	public static int mutablePendingIntentFlags() {
		return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
				? PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE
				: PendingIntent.FLAG_UPDATE_CURRENT;
	}

	public static int immutablePendingIntentFlags() {
		return PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
	}

	@NonNull
	public static Notification.Action buildReplyAction(@NonNull PendingIntent target, @NonNull String resultKey,
			@Nullable CharSequence label, @Nullable CharSequence[] choices, @Nullable android.os.Bundle extras) {
		CharSequence actionLabel = label == null || label.length() == 0 ? "回复" : label;
		RemoteInput.Builder input = new RemoteInput.Builder(resultKey)
				.setAllowFreeFormInput(true)
				.setLabel(actionLabel);
		if (extras != null) input.addExtras(extras);
		if (choices != null && choices.length > 0) {
			input.setChoices(choices);
			if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
				input.setEditChoicesBeforeSending(RemoteInput.EDIT_CHOICES_BEFORE_SENDING_DISABLED);
		}
		Notification.Action.Builder action = new Notification.Action.Builder(null, actionLabel, target)
				.addRemoteInput(input.build())
				.setAllowGeneratedReplies(true);
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
			action.setSemanticAction(Notification.Action.SEMANTIC_ACTION_REPLY);
		return action.build();
	}

	/** Finds the first free-form RemoteInput in an existing action array. */
	@Nullable
	public static RemoteInput findFreeFormRemoteInput(@Nullable Notification.Action[] actions) {
		if (actions == null) return null;
		for (Notification.Action action : actions) {
			RemoteInput input = findFreeFormRemoteInput(action);
			if (input != null) return input;
		}
		return null;
	}

	@Nullable
	public static RemoteInput findFreeFormRemoteInput(@Nullable Notification.Action action) {
		if (action == null || action.actionIntent == null) return null;
		RemoteInput[] inputs = action.getRemoteInputs();
		if (inputs == null) return null;
		for (RemoteInput input : inputs) {
			if (input != null && input.getAllowFreeFormInput()) return input;
		}
		return null;
	}

	/** True when an action array already contains a free-form reply input. */
	public static boolean hasFreeFormRemoteInput(@Nullable Notification.Action[] actions) {
		return findFreeFormRemoteInput(actions) != null;
	}
}
