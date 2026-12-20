package io.github.imnotify.core.adapter;

import android.service.notification.StatusBarNotification;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import io.github.imnotify.core.media.ImagePreviewProvider;
import io.github.imnotify.core.notify.NotificationEnhancer;
import io.github.imnotify.core.reply.DirectReplyHandler;

/**
 * One IM application integration. Implementations own every host-specific class name,
 * version profile and reflection call; the shared layer only sees this contract.
 */
public interface ImAdapter {
	@NonNull AdapterDescriptor descriptor();

	@NonNull VersionSupport versionSupport();

	/**
	 * Installs the adapter's hooks for the current injection process. Must be wrapped in
	 * try/catch internally and degrade instead of crashing the host on any failure.
	 */
	void install(@NonNull AdapterContext context);

	/**
	 * Installs lightweight hooks in secondary host processes (e.g. WeChat's push process).
	 * Called instead of {@link #install(AdapterContext)} for non-primary processes of the package.
	 */
	default void installSecondaryProcess(@NonNull AdapterContext context) {}

	/**
	 * Optional SystemUI-process hooks contributed by this adapter (e.g. rendering transforms
	 * for notifications this adapter owns). Called once per adapter in the SystemUI process.
	 */
	default void installSystemUiHooks(@NonNull AdapterContext context) {}

	/** Shared-layer enhancer for this adapter, or null when the adapter handles hooks itself. */
	@Nullable default NotificationEnhancer notificationEnhancer(@NonNull AdapterContext context) {
		return null;
	}

	/** Adapter-owned image source for the normalized model, or null when unavailable. */
	@Nullable default ImagePreviewProvider imagePreviewProvider(@NonNull AdapterContext context) {
		return null;
	}

	/** Adapter-owned direct reply dispatcher for the normalized model. */
	@Nullable default DirectReplyHandler directReplyHandler(@NonNull AdapterContext context) {
		return null;
	}

	/**
	 * SystemUI removal callback routed by the removed notification's package. Implementations
	 * validate the round token and must ignore anything they do not own.
	 */
	default void onNotificationRemoved(@NonNull AdapterContext context,
			@NonNull StatusBarNotification removed, int reason) {}

	default void uninstall() {}
}
