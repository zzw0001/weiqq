package io.github.imnotify.core.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Objects;

/**
 * The only message shape the shared layer understands: who sent it, what it says, when,
 * where its picture is (path/thumbnail), which conversation it belongs to, and how to reply.
 * Nothing here references WeChat or QQ classes.
 */
public final class NormalizedMessage {
	public enum Kind { TEXT, IMAGE, VOICE, RECALL, OTHER }

	private final String conversationId;
	private final String messageId;
	private final Sender sender;
	private final String text;
	private final long timestamp;
	private final Kind kind;
	@Nullable private final ImageRef image;
	private final boolean firstAppearance;
	private final boolean placeholderForImage;

	public NormalizedMessage(@NonNull String conversationId, @NonNull String messageId, @NonNull Sender sender,
			@Nullable CharSequence text, long timestamp, @NonNull Kind kind, @Nullable ImageRef image,
			boolean firstAppearance, boolean placeholderForImage) {
		this.conversationId = Objects.requireNonNull(conversationId);
		this.messageId = Objects.requireNonNull(messageId);
		this.sender = Objects.requireNonNull(sender);
		this.text = text == null ? "" : text.toString();
		this.timestamp = timestamp;
		this.kind = Objects.requireNonNull(kind);
		this.image = image;
		this.firstAppearance = firstAppearance;
		this.placeholderForImage = placeholderForImage;
	}

	public String conversationId() { return conversationId; }
	public String messageId() { return messageId; }
	public Sender sender() { return sender; }
	public String text() { return text; }
	public long timestamp() { return timestamp; }
	public Kind kind() { return kind; }
	@Nullable public ImageRef image() { return image; }
	public boolean firstAppearance() { return firstAppearance; }
	public boolean placeholderForImage() { return placeholderForImage; }

	/** True when this message can carry an inline picture preview. */
	public boolean hasImageSource() {
		return kind == Kind.IMAGE && image != null && image.isPresent();
	}

	@Override public String toString() {
		// Never include message text in logs/toString.
		return "NormalizedMessage{conversation=" + conversationId + ", id=" + messageId + ", kind=" + kind + "}";
	}
}
