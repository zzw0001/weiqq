package io.github.imnotify.core.notify;

import androidx.annotation.Nullable;

import io.github.imnotify.core.model.ConversationSnapshot;

/**
 * Adapter hook that turns a host notification into the normalized transcript model.
 * Returning null skips enhancement and keeps the original notification untouched.
 */
public interface ConversationExtractor {
	@Nullable ConversationSnapshot extract(EnhancementRequest request);
}
