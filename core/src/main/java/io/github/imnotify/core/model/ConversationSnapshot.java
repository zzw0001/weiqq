package io.github.imnotify.core.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Standardized transcript of one conversation as displayed by the shared notification layer. */
public final class ConversationSnapshot {
	private final String appId;
	private final String conversationId;
	private final String title;
	private final boolean group;
	private final Sender self;
	private final List<NormalizedMessage> messages;
	@Nullable private final ReplyCallback replyCallback;
	@Nullable private final String replyLabel;
	private final boolean replyAvailable;

	public ConversationSnapshot(@NonNull String appId, @NonNull String conversationId, @NonNull String title,
			boolean group, @NonNull Sender self, @NonNull List<NormalizedMessage> messages,
			@Nullable ReplyCallback replyCallback, @Nullable String replyLabel, boolean replyAvailable) {
		this.appId = appId;
		this.conversationId = conversationId;
		this.title = title == null ? "" : title;
		this.group = group;
		this.self = self;
		this.messages = Collections.unmodifiableList(new ArrayList<>(messages));
		this.replyCallback = replyCallback;
		this.replyLabel = replyLabel;
		this.replyAvailable = replyAvailable && replyCallback != null;
	}

	public String appId() { return appId; }
	public String conversationId() { return conversationId; }
	public String title() { return title; }
	public boolean isGroup() { return group; }
	public Sender self() { return self; }
	public List<NormalizedMessage> messages() { return messages; }
	@Nullable public ReplyCallback replyCallback() { return replyCallback; }
	@Nullable public String replyLabel() { return replyLabel; }
	public boolean isReplyAvailable() { return replyAvailable; }

	@Nullable public NormalizedMessage latestMessage() {
		return messages.isEmpty() ? null : messages.get(messages.size() - 1);
	}

	/** Latest message that asks for an inline image preview. */
	@Nullable public NormalizedMessage latestImageMessage() {
		for (int i = messages.size() - 1; i >= 0; i--) {
			NormalizedMessage message = messages.get(i);
			if (message.hasImageSource()) return message;
		}
		return null;
	}
}
