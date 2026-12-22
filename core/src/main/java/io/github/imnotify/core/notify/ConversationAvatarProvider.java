package io.github.imnotify.core.notify;

import android.content.Context;
import android.graphics.Bitmap;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import io.github.imnotify.core.model.ConversationSnapshot;

/**
 * Adapter-owned contact/group avatar source for rebuilt notifications. Implementations should
 * only read local/cached avatars (no network) and return a bitmap safe to hand to Notification.
 * Returning null keeps the host notification's original large icon.
 */
public interface ConversationAvatarProvider {
	@Nullable Bitmap loadAvatar(@NonNull Context context, @NonNull ConversationSnapshot snapshot);

	/**
	 * Optional avatar for the local account (the MessagingStyle "self" person). Implementations
	 * may return null; the notification then keeps the default self presentation.
	 */
	@Nullable default Bitmap loadSelfAvatar(@NonNull Context context) { return null; }

	/**
	 * Optional asynchronous fallback for a cold avatar cache. Implementations may call the
	 * callback later with a bitmap; callbacks should be ignored once the notification is stale.
	 */
	default void requestAvatar(@NonNull Context context, @NonNull ConversationSnapshot snapshot,
			@NonNull Callback callback) {}

	interface Callback {
		void onAvatar(@Nullable Bitmap bitmap);
	}
}
