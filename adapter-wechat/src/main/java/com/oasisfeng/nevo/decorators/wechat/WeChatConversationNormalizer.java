package com.oasisfeng.nevo.decorators.wechat;

import android.app.Notification;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import io.github.imnotify.core.model.ConversationSnapshot;
import io.github.imnotify.core.model.ImageQuality;
import io.github.imnotify.core.model.ImageRef;
import io.github.imnotify.core.model.NormalizedMessage;
import io.github.imnotify.core.model.ReplyCallback;
import io.github.imnotify.core.model.Sender;
import io.github.imnotify.core.notify.ConversationExtractor;
import io.github.imnotify.core.notify.EnhancementRequest;

/**
 * Adapter-side bridge from a raw WeChat notification to the standardized conversation model.
 * Used only by the opt-in core pipeline (WeChatDecorator.core_pipeline, default off). It reads
 * standard notification fields plus WeChat's own verified extras; no core class sees them.
 *
 * <p>This is an incremental migration aid, not a full replacement for the legacy decorator:
 * multi-message history, recall and voice metadata are still produced by WeChatDecorator.Local
 * on the default path.
 */
final class WeChatConversationNormalizer implements ConversationExtractor {
	private static final String CHANNEL_MISC = "reminder_channel_id";
	private static final String CHANNEL_DND = "message_dnd_mode_channel_id";
	/** WeChat's raw notification carries no result key; same value as the verified reply profile. */
	private static final ReplyCallback UNUSED_REPLY_CALLBACK =
			(conversationId, text, completion) -> completion.onResult(false, "unused_core_reply_callback");

	@Override @Nullable
	public ConversationSnapshot extract(@NonNull EnhancementRequest request) {
		try {
			final Notification notification = request.notification;
			if (notification == null || notification.extras == null) return null;
			final Bundle extras = notification.extras;
			if (extras.getBoolean(WeChatDecorator.EXTRA_SUPPRESSED_RECALL)) return null;
			// Legacy-normalized cards are already the responsibility of the legacy decorator.
			if (extras.getBoolean(NotificationMessages.STORED)) return null;
			final String channel = notification.getChannelId();
			if (CHANNEL_MISC.equals(channel) || CHANNEL_DND.equals(channel)) return null;

			CharSequence titleValue = extras.getCharSequence(Notification.EXTRA_TITLE);
			CharSequence textValue = extras.getCharSequence(Notification.EXTRA_TEXT);
			if (titleValue == null || textValue == null) return null;
			final String title = titleValue.toString();
			if (title.isEmpty()) return null;
			String content = textValue.toString();
			if (content.isEmpty() || isCallNotification(content)) return null;

			int unread = 0;
			NotificationMessages.UnreadPrefix prefix = NotificationMessages.parseUnreadPrefix(content);
			if (prefix != null && prefix.hasUnit()) {
				unread = prefix.count();
				content = prefix.rest();
			}
			if (content.isEmpty()) return null;

			final long now = notification.when > 0 ? notification.when : System.currentTimeMillis();
			String[] split = splitGroupContent(content);
			final boolean group = split != null;
			final String messageText = group ? split[1] : content;
			if (messageText.isEmpty()) return null;
			final String senderName = group ? split[0] : title;
			final Sender sender = new Sender(group ? "member:" + senderName : "peer:" + title, senderName, false);
			final String conversationId = title;
			final String messageId = conversationId + ":" + now + ":" + messageText.length();
			final boolean imagePlaceholder = isImagePlaceholder(messageText);
			final ImageQuality quality = ImageQuality.UNKNOWN;
			final ImageRef image = imagePlaceholder
					? new ImageRef(messageId, null, null, null, 0, 0, 0,
							serverId(extras), conversationId, quality)
					: null;
			final NormalizedMessage message = new NormalizedMessage(conversationId, messageId, sender, messageText,
					now, imagePlaceholder ? NormalizedMessage.Kind.IMAGE : NormalizedMessage.Kind.TEXT,
					image, true, imagePlaceholder);
			final List<NormalizedMessage> messages = new ArrayList<>(Collections.singletonList(message));
			return new ConversationSnapshot(WeChatAdapter.ADAPTER_ID, conversationId, title, group,
					Sender.self("我"), messages, UNUSED_REPLY_CALLBACK, "回复", true);
		} catch (Throwable failure) {
			com.oasisfeng.nevo.xposed.compat.XposedBridge.rethrowFrameworkError(failure);
			return null;
		}
	}

	/** Group notifications render as {@code "sender: message"}; private chats use plain text. */
	@Nullable
	static String[] splitGroupContent(String content) {
		if (content == null) return null;
		int separator = content.indexOf(": ");
		if (separator <= 0 || separator > 48) return null;
		String sender = content.substring(0, separator).trim();
		if (sender.isEmpty()) return null;
		String text = content.substring(separator + 2);
		if (text.isEmpty()) return null;
		return new String[]{sender, text};
	}

	static boolean isImagePlaceholder(String text) {
		if (text == null) return false;
		String trimmed = text.trim();
		return "图片".equals(trimmed) || "[图片]".equals(trimmed) || trimmed.endsWith("[图片]")
				|| "[Image]".equalsIgnoreCase(trimmed) || "[Photo]".equalsIgnoreCase(trimmed);
	}

	private static boolean isCallNotification(String content) {
		if (content == null) return false;
		boolean invite = (content.contains("邀请你") || content.contains("通话中") || content.contains("calling")
				|| content.contains("Voice call") || content.contains("Video call"));
		return invite && (content.contains("语音通话") || content.contains("视频通话") || content.contains("calling")
				|| content.contains("Voice call") || content.contains("Video call") || content.contains("通话中"));
	}

	@Nullable
	private static String serverId(Bundle extras) {
		try {
			long id = extras.getLong(NotificationMessages.SERVER_ID, 0);
			return id > 0 ? Long.toString(id) : null;
		} catch (RuntimeException invalidType) {
			return null;
		}
	}
}
