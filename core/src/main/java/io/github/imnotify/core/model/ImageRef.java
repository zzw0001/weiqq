package io.github.imnotify.core.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Objects;

/**
 * Standardized picture reference attached to a message. {@code remoteId} is an opaque host
 * identifier used only by the owning adapter to request the normal compressed image.
 */
public final class ImageRef {
	@Nullable private final String messageId;
	@Nullable private final String thumbnailPath;
	@Nullable private final String localPath;
	@Nullable private final String mimeType;
	private final int width;
	private final int height;
	private final long sizeBytes;
	@Nullable private final String remoteId;
	@Nullable private final String conversationId;
	private final ImageQuality availableQuality;

	public ImageRef(@Nullable String messageId, @Nullable String thumbnailPath, @Nullable String localPath,
			@Nullable String mimeType, int width, int height, long sizeBytes, @Nullable String remoteId,
			@Nullable String conversationId, @NonNull ImageQuality availableQuality) {
		this.messageId = messageId;
		this.thumbnailPath = emptyToNull(thumbnailPath);
		this.localPath = emptyToNull(localPath);
		this.mimeType = emptyToNull(mimeType);
		this.width = Math.max(0, width);
		this.height = Math.max(0, height);
		this.sizeBytes = Math.max(0, sizeBytes);
		this.remoteId = emptyToNull(remoteId);
		this.conversationId = emptyToNull(conversationId);
		this.availableQuality = Objects.requireNonNull(availableQuality);
	}

	@Nullable public String messageId() { return messageId; }
	@Nullable public String thumbnailPath() { return thumbnailPath; }
	@Nullable public String localPath() { return localPath; }
	@Nullable public String mimeType() { return mimeType; }
	public int width() { return width; }
	public int height() { return height; }
	public long sizeBytes() { return sizeBytes; }
	@Nullable public String remoteId() { return remoteId; }
	@Nullable public String conversationId() { return conversationId; }
	public ImageQuality availableQuality() { return availableQuality; }

	public boolean isPresent() {
		return thumbnailPath != null || localPath != null || remoteId != null;
	}

	private static String emptyToNull(String value) {
		return value == null || value.isEmpty() ? null : value;
	}
}
