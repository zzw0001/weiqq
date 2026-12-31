package io.github.imnotify.core.notify;

import androidx.annotation.NonNull;

/**
 * Notification enhancement entry point. The shared hook calls this for notifications posted
 * by the owning target process; implementations must never throw across this boundary.
 */
public interface NotificationEnhancer {
	String OWNED_EXTRA = "imnotify.owned";
	String ADAPTER_EXTRA = "imnotify.adapter";
	String GENERATION_EXTRA = "imnotify.generation";
	String CONVERSATION_EXTRA = "imnotify.conversation";

	@NonNull EnhancementResult enhance(@NonNull EnhancementRequest request);
}
