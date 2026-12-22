package io.github.imnotify.core.notify;

import android.app.Notification;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.app.Person;

import java.util.ArrayList;
import java.util.List;

import io.github.imnotify.core.model.ConversationSnapshot;
import io.github.imnotify.core.model.ImageQuality;
import io.github.imnotify.core.model.ImageRef;
import io.github.imnotify.core.model.NormalizedMessage;
import io.github.imnotify.core.model.ReplyCallback;
import io.github.imnotify.core.model.Sender;

/**
 * Standard-Notification-only extractor used by the generic fallback. It understands
 * MessagingStyle and title/text notifications; hosts without validated internal hooks can
 * still get a normalized transcript without any host class references.
 */
public final class StandardConversationExtractor implements ConversationExtractor {
	private final String appId;
	private final String selfName;
	@Nullable private final ReplyCallback replyCallback;
	private final boolean replyAvailable;

	public StandardConversationExtractor(@NonNull String appId, @NonNull String selfName,
			@Nullable ReplyCallback replyCallback, boolean replyAvailable) {
		this.appId = appId;
		this.selfName = selfName == null || selfName.isEmpty() ? "我" : selfName;
		this.replyCallback = replyCallback;
		this.replyAvailable = replyAvailable;
	}

	@Override @Nullable
	public ConversationSnapshot extract(EnhancementRequest request) {
		Notification notification = request.notification;
		if (notification == null || notification.extras == null) return null;
		Bundle extras = notification.extras;
		CharSequence channelId = notification.getChannelId();
		if (channelId != null && channelId.toString().startsWith("misc")) return null;

		NotificationCompat.MessagingStyle style = null;
		try { style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification); }
		catch (RuntimeException ignored) {}

		String title = null;
		boolean group = false;
		if (style != null) {
			if (style.getConversationTitle() != null) title = style.getConversationTitle().toString();
			group = style.isGroupConversation();
		}
		if (title == null || title.isEmpty()) {
			CharSequence t = extras.getCharSequence(Notification.EXTRA_TITLE);
			title = t == null ? "" : t.toString();
		}
		if (title.isEmpty()) return null;
		String conversationId = title;

		Sender self = Sender.self(selfName);
		List<NormalizedMessage> messages = new ArrayList<>();
		long now = notification.when > 0 ? notification.when : System.currentTimeMillis();
		if (style != null && !style.getMessages().isEmpty()) {
			Person user = style.getUser();
			if (user != null && user.getName() != null && user.getName().length() > 0)
				self = Sender.self(user.getName().toString());
			int index = 0;
			for (NotificationCompat.MessagingStyle.Message message : style.getMessages()) {
				CharSequence text = message.getText();
				long timestamp = message.getTimestamp() > 0 ? message.getTimestamp() : now;
				Person person = message.getPerson();
				Sender sender;
				if (person == null) {
					// AndroidX stores self-authored messages with a null Person.
					sender = self;
				} else {
					String name = person.getName() == null ? "" : person.getName().toString();
					String key = person.getKey();
					if (key == null) key = name;
					// Person equality is not reliable across parceling; compare by name/key with the user.
					boolean fromSelf = user != null && user.getName() != null && name.contentEquals(user.getName())
							&& (user.getKey() == null || user.getKey().equals(key));
					sender = fromSelf ? self : new Sender(key, name, false);
				}
				String textValue = text == null ? "" : text.toString();
				boolean imagePlaceholder = isImagePlaceholder(textValue);
				NormalizedMessage.Kind kind = imagePlaceholder ? NormalizedMessage.Kind.IMAGE : NormalizedMessage.Kind.TEXT;
				ImageRef image = imagePlaceholder
						? new ImageRef(conversationId + ":" + timestamp + ":" + index, null, null, null,
								0, 0, 0, null, conversationId, ImageQuality.UNKNOWN)
						: null;
				messages.add(new NormalizedMessage(conversationId, conversationId + ":" + timestamp + ":" + index++,
						sender, textValue, timestamp, kind, image, true, imagePlaceholder));
			}
		} else {
			CharSequence text = extras.getCharSequence(Notification.EXTRA_TEXT);
			if (text == null) text = extras.getCharSequence(Notification.EXTRA_BIG_TEXT);
			if (text == null || text.length() == 0) return null;
			String value = text.toString();
			boolean imagePlaceholder = isImagePlaceholder(value);
			ImageRef image = imagePlaceholder
					? new ImageRef(conversationId + ":0", null, null, null, 0, 0, 0,
							null, conversationId, ImageQuality.UNKNOWN)
					: null;
			messages.add(new NormalizedMessage(conversationId, conversationId + ":0",
					new Sender("peer", title, false), value, now,
					imagePlaceholder ? NormalizedMessage.Kind.IMAGE : NormalizedMessage.Kind.TEXT,
					image, true, imagePlaceholder));
		}
		if (messages.isEmpty()) return null;
		return new ConversationSnapshot(appId, conversationId, title, group, self, messages,
				replyCallback, "回复", replyAvailable);
	}

	public static boolean isVoicePlaceholder(@Nullable CharSequence text) {
		if (text == null) return false;
		String value = text.toString().trim();
		return "[语音]".equals(value) || value.startsWith("[语音]")
				|| "语音".equals(value) || "语音消息".equals(value)
				|| "[语音消息]".equals(value) || "[Voice]".equalsIgnoreCase(value)
				|| "[Audio]".equalsIgnoreCase(value);
	}

	public static boolean isImagePlaceholder(@Nullable CharSequence text) {
		if (text == null) return false;
		String value = text.toString().trim();
		return "[图片]".equals(value) || "图片".equals(value) || "[Image]".equalsIgnoreCase(value)
				|| "[Photo]".equalsIgnoreCase(value);
	}
}
