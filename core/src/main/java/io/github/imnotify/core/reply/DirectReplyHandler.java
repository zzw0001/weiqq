package io.github.imnotify.core.reply;

import android.app.Notification;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import io.github.imnotify.core.model.ConversationSnapshot;
import io.github.imnotify.core.model.NormalizedMessage;
import io.github.imnotify.core.model.ReplyCallback;

/**
 * Adapter-provided direct reply contract. The shared layer owns the notification action,
 * RemoteInput and mutable proxy PendingIntent; the adapter only declares the reply metadata
 * and performs the actual dispatch into the host application.
 */
public interface DirectReplyHandler {
	/** Cheap capability check for this message (version gate + runtime validation already done). */
	boolean isAvailable(@NonNull NormalizedMessage message);

	/**
	 * Prepares reply metadata for the conversation's latest message. Returns null when no
	 * verifiable reply route exists; the shared layer then omits the reply action entirely.
	 */
	@Nullable Registration prepare(@NonNull ConversationSnapshot conversation, @NonNull NormalizedMessage latest,
			@NonNull Notification sourceNotification);

	interface Registration {
		@NonNull String resultKey();
		@NonNull CharSequence label();
		@Nullable CharSequence[] choices();

		/**
		 * Dispatches the user's text into the host. Implementations must report
		 * {@code dispatched=true} only after the host accepted the reply for delivery.
		 */
		void dispatch(@NonNull CharSequence text, @NonNull ReplyCallback.Completion completion);
	}
}
