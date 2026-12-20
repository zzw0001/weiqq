package io.github.imnotify.core.model;

import androidx.annotation.NonNull;

/**
 * Adapter-supplied callback that actually sends a reply through the host app. The shared
 * layer never knows how the reply is delivered (native PendingIntent, receiver, synthetic).
 */
public interface ReplyCallback {
	/** Called on an arbitrary thread; implementations must dispatch safely to their host. */
	void sendReply(@NonNull String conversationId, @NonNull CharSequence text, @NonNull Completion completion);

	interface Completion {
		/**
		 * @param dispatched true only when the host accepted the reply for delivery; this is not
		 *                   a delivery/network acknowledgement.
		 */
		void onResult(boolean dispatched, @NonNull String reason);
	}
}
