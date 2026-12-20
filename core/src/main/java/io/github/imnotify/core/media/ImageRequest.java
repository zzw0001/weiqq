package io.github.imnotify.core.media;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import io.github.imnotify.core.model.ImageRef;
import io.github.imnotify.core.model.NormalizedMessage;

/** Standardized image lookup request handed to an adapter's ImagePreviewProvider. */
public final class ImageRequest {
	private final Context context;
	private final NormalizedMessage message;
	private final ImageRef image;
	private final long deadlineElapsedRealtime;

	public ImageRequest(@NonNull Context context, @NonNull NormalizedMessage message,
			@NonNull ImageRef image, long deadlineElapsedRealtime) {
		this.context = context;
		this.message = message;
		this.image = image;
		this.deadlineElapsedRealtime = deadlineElapsedRealtime;
	}

	public Context context() { return context; }
	public NormalizedMessage message() { return message; }
	public ImageRef image() { return image; }
	public long deadlineElapsedRealtime() { return deadlineElapsedRealtime; }

	@Nullable public String conversationId() {
		return image.conversationId() != null ? image.conversationId() : message.conversationId();
	}

	@Nullable public String remoteId() {
		return image.remoteId();
	}
}
