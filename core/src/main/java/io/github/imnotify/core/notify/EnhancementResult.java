package io.github.imnotify.core.notify;

import android.app.Notification;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/** Outcome of one enhancer pass. Any failure must produce {@link #passthrough()}. */
public final class EnhancementResult {
	public enum Kind { PASSTHROUGH, REPLACE, SUPPRESS }

	public final Kind kind;
	@Nullable public final Notification notification;

	private EnhancementResult(Kind kind, @Nullable Notification notification) {
		this.kind = kind;
		this.notification = notification;
	}

	public static EnhancementResult passthrough() {
		return new EnhancementResult(Kind.PASSTHROUGH, null);
	}

	public static EnhancementResult replace(@NonNull Notification notification) {
		return new EnhancementResult(Kind.REPLACE, notification);
	}

	public static EnhancementResult suppress() {
		return new EnhancementResult(Kind.SUPPRESS, null);
	}
}
