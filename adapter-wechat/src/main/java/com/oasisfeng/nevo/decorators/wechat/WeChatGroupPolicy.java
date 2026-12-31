package com.oasisfeng.nevo.decorators.wechat;

import android.app.Notification;
import android.app.PendingIntent;
import android.content.Context;
import android.os.Bundle;

import androidx.core.app.NotificationCompat;

/** WeChat group conversations are intentionally left as posted by WeChat (same policy as QQ groups). */
final class WeChatGroupPolicy {
	private WeChatGroupPolicy() {}

	static boolean isGroupTalker(String talker) {
		return talker != null && (talker.endsWith("@chatroom") || talker.endsWith("@im.chatroom"));
	}

	/** True when the notification or cached conversation already identifies a group. */
	static boolean isKnownGroup(Notification n, String cachedKey, int cachedType) {
		if (isGroupTalker(cachedKey)) return true;
		if (cachedType == ConversationManager.Conversation.TYPE_GROUP_CHAT
				|| cachedType == ConversationManager.Conversation.TYPE_GC_RECALL) return true;
		if (n == null || n.extras == null) return false;
		final Bundle extras = n.extras;
		if (isGroupTalker(extras.getString(NotificationMessages.KEY))) return true;
		final int type = extras.getInt(ConversationClassification.TYPE, -1);
		if (type == ConversationManager.Conversation.TYPE_GROUP_CHAT
				|| type == ConversationManager.Conversation.TYPE_GC_RECALL) return true;
		return extras.getBoolean(NotificationCompat.EXTRA_IS_GROUP_CONVERSATION, false);
	}

	/** Read-only detection for raw host notifications (used before any mutation or decoration). */
	static boolean isGroupNotification(Context context, Notification n) {
		if (isKnownGroup(n, null, 0)) return true;
		if (context == null || n == null || n.extras == null) return false;
		final Bundle extras = n.extras;
		if (extras.getBoolean(NotificationMessages.STORED)
				|| extras.getBoolean(WeChatRecallEvents.VERIFIED_KEY)) return false;
		return isGroupTalker(resolveTalker(context, n));
	}

	/** Resolves WeChat's conversation key from the native car reply PendingIntent. */
	static String resolveTalker(Context context, Notification notification) {
		if (notification == null) return null;
		try {
			final Notification.CarExtender.UnreadConversation car =
					new Notification.CarExtender(notification).getUnreadConversation();
			if (car == null) return null;
			return resolveTalker(context, car.getReplyPendingIntent());
		} catch (Throwable ignored) {
			return null;
		}
	}

	static String resolveTalker(Context context, PendingIntent reply) {
		if (context == null || reply == null) return null;
		final String[] key = new String[1];
		try {
			reply.send(context, 0, null, (pendingIntent, intent, resultCode, resultData, resultExtras) -> {
				if (intent == null) return;
				try {
					final String value = intent.getStringExtra(WeChatReplyProfile.USERNAME_EXTRA);
					if (value != null && !value.isEmpty()) key[0] = value;
				} catch (Throwable ignored) {}
			}, null);
		} catch (Throwable ignored) {}
		return key[0];
	}
}
