package io.github.imnotify.adapter.qq;

import android.app.Notification;
import android.os.Bundle;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.reflect.Field;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Correlates QQ notification-building metadata (MsgNotifyItem / RecentContactInfo) with the final
 * NotificationManager notify call. QQNotificationManager wraps notifyId + fromUin + uinType in the
 * bundle passed to notify(...), while the NT notification builder receives the authoritative
 * peerUid/chatType from MsgNotifyMsgInfo / RecentContactInfo. No message content is retained here.
 */
final class QQNotificationTargetStore {
	private static final String TAG = "ImNotify.QQ.Target";
	private static final long CANDIDATE_TTL_MS = 15_000L;
	private static final int MAX_CANDIDATES = 12;
	private static final int MAX_BINDINGS = 64;

	static final class Target {
		final String peerUid;
		final int chatType;
		final long peerUin;
		@Nullable final String title;
		final long msgUniqueId;
		final long msgSeq;
		final long msgTime;
		@NonNull final String guildId;

		Target(String peerUid, int chatType, long peerUin, @Nullable String title,
				long msgUniqueId, long msgSeq, long msgTime, @Nullable String guildId) {
			this.peerUid = peerUid == null ? "" : peerUid;
			this.chatType = chatType;
			this.peerUin = peerUin;
			this.title = title;
			this.msgUniqueId = msgUniqueId;
			this.msgSeq = msgSeq;
			this.msgTime = msgTime;
			this.guildId = guildId == null ? "" : guildId;
		}

		String conversationKey() {
			return "qq|" + chatType + "|" + peerUid;
		}

		boolean isValid() {
			return !peerUid.isEmpty() && chatType > 0;
		}
	}

	private static final class Candidate {
		final Target target;
		final long at;
		Candidate(Target target, long at) { this.target = target; this.at = at; }
	}

	private static final Object LOCK = new Object();
	private static final Deque<Candidate> RECENT = new ArrayDeque<>();
	private static final Map<String, Target> BY_NOTIFY = new LinkedHashMap<>(32, 0.75f, true) {
		@Override protected boolean removeEldestEntry(Map.Entry<String, Target> eldest) {
			return size() > MAX_BINDINGS;
		}
	};
	private static final Map<String, Target> BY_CONVERSATION = new LinkedHashMap<>(32, 0.75f, true) {
		@Override protected boolean removeEldestEntry(Map.Entry<String, Target> eldest) {
			return size() > MAX_BINDINGS * 2;
		}
	};

	private QQNotificationTargetStore() {}

	static void recordMsgNotifyItem(@Nullable Object item) {
		if (item == null) return;
		try {
			final Object msgInfo = field(item, "msgInfo");
			if (msgInfo == null) return;
			final String peerUid = stringField(msgInfo, "peerUid");
			final int chatType = intField(msgInfo, "chatType");
			final long peerUin = longField(msgInfo, "peerUin");
			final long msgUniqueId = longField(msgInfo, "msgUniqueId");
			final long msgSeq = longField(msgInfo, "msgSeq");
			final long msgTime = longField(msgInfo, "msgTime");
			final String guildId = stringField(msgInfo, "guildId");
			String title = null;
			final Object alertInfo = field(item, "alertInfo");
			if (alertInfo != null) title = stringField(alertInfo, "alertTitle");
			record(new Target(peerUid, chatType, peerUin, title, msgUniqueId, msgSeq, msgTime, guildId));
		} catch (Throwable failure) {
			Log.w(TAG, "recordMsgNotifyItem failed type=" + failure.getClass().getSimpleName());
		}
	}

	static void recordRecentContact(@Nullable Object recent) {
		if (recent == null) return;
		try {
			final String peerUid = stringField(recent, "peerUid");
			final int chatType = intField(recent, "chatType");
			final long peerUin = longField(recent, "peerUin");
			String title = stringField(recent, "peerName");
			if (title == null || title.isEmpty()) title = stringField(recent, "remark");
			long msgUniqueId = longField(recent, "msgUniqueId");
			if (msgUniqueId <= 0) msgUniqueId = longField(recent, "msgId");
			final long msgSeq = longField(recent, "msgSeq");
			final long msgTime = longField(recent, "msgTime");
			final String guildId = stringField(recent, "guildId");
			record(new Target(peerUid, chatType, peerUin, title, msgUniqueId, msgSeq, msgTime, guildId));
		} catch (Throwable failure) {
			Log.w(TAG, "recordRecentContact failed type=" + failure.getClass().getSimpleName());
		}
	}

	private static void record(@NonNull Target target) {
		if (!target.isValid()) return;
		synchronized (LOCK) {
			final long now = System.currentTimeMillis();
			// Keep only the newest candidate per conversation so a merged notification binds to
			// the message that triggered it, not to an older row in the same chat.
			for (Iterator<Candidate> it = RECENT.iterator(); it.hasNext(); ) {
				final Candidate c = it.next();
				if (c.target.chatType == target.chatType && c.target.peerUid.equals(target.peerUid)) {
					it.remove();
				}
			}
			RECENT.addFirst(new Candidate(target, now));
			while (RECENT.size() > MAX_CANDIDATES) RECENT.removeLast();
			BY_CONVERSATION.put(target.conversationKey(), target);
			// A newer message for the same conversation must refresh any notification id/tag
			// already bound to the previous message (QQ reuses the same id for merged updates).
			for (Map.Entry<String, Target> entry : BY_NOTIFY.entrySet()) {
				if (entry.getValue() != null
						&& entry.getValue().conversationKey().equals(target.conversationKey())) {
					entry.setValue(target);
				}
			}
			Log.d(TAG, "candidate chatType=" + target.chatType
					+ " hasTitle=" + (target.title != null && !target.title.isEmpty())
					+ " hasMessage=" + (target.msgUniqueId > 0));
		}
	}

	/**
	 * Called from QQNotificationManager.notify/notifyUseTag before the platform notification is
	 * posted. Binds the actual notification identity (tag/id) to the matching NT conversation.
	 */
	@Nullable
	static Target bindNotification(@Nullable String tag, int notifyId, @Nullable String fromUin,
			int uinType, @Nullable String channelId) {
		synchronized (LOCK) {
			final long now = System.currentTimeMillis();
			prune(now);
			Target target = null;
			String matched = "none";
			if (fromUin != null && !fromUin.isEmpty()) {
				for (Candidate c : RECENT) {
					if (fromUin.equals(c.target.peerUid) || fromUin.equals(Long.toString(c.target.peerUin))) {
						target = c.target;
						matched = "fromUin";
						break;
					}
				}
			}
			if (target == null && isMessageChannel(channelId)) {
				for (Candidate c : RECENT) {
					if (now - c.at <= 8_000L) {
						target = c.target;
						matched = "recent";
						break;
					}
				}
			}
			if (target != null) {
				BY_NOTIFY.put(notifyKey(tag, notifyId), target);
				BY_CONVERSATION.put(target.conversationKey(), target);
			}
			Log.i(TAG, "target_bind notifyId=" + notifyId + " tag=" + tag + " uinType=" + uinType
					+ " channel=" + channelId + " matched=" + matched
					+ (target == null ? "" : " chatType=" + target.chatType));
			return target;
		}
	}

	@Nullable
	static Target resolve(@Nullable String tag, int notifyId, @Nullable String title) {
		synchronized (LOCK) {
			final long now = System.currentTimeMillis();
			prune(now);
			// Newest candidates win: a merged QQ notification title may include an unread-count
			// suffix, and the same notification id is reused for the next message in the chat.
			if (title != null && !title.isEmpty()) {
				final String normalized = normalizeTitle(title);
				for (Candidate c : RECENT) {
					if (c.target.title == null) continue;
					if (title.equals(c.target.title) || normalized.equals(normalizeTitle(c.target.title))) {
						BY_NOTIFY.put(notifyKey(tag, notifyId), c.target);
						return c.target;
					}
				}
			}
			Target target = BY_NOTIFY.get(notifyKey(tag, notifyId));
			if (target != null) return target;
			// Last resort: the notification was built immediately after this candidate. Prefer the
			// freshest row only inside a short window so unrelated chats are never guessed.
			for (Candidate c : RECENT) {
				if (now - c.at <= 8_000L) return c.target;
			}
			return null;
		}
	}

	private static String normalizeTitle(@NonNull String title) {
		// QQ appends suffixes such as "(2条)" / "（2条消息）" when unread messages merge.
		return title.trim().replaceFirst("\\s*[（(]\\d+[^()（）]*[)）]\\s*$", "");
	}

	@Nullable
	static Target find(@Nullable String conversationKey) {
		if (conversationKey == null) return null;
		synchronized (LOCK) {
			return BY_CONVERSATION.get(conversationKey);
		}
	}

	private static boolean isMessageChannel(@Nullable String channelId) {
		if (channelId == null) return false;
		return channelId.startsWith("CHANNEL_ID_SHOW_BADGE") || channelId.startsWith("CHANNEL_ID_GROUP_MSG")
				|| channelId.startsWith("CHANNEL_ID_HIDE_BADGE");
	}

	private static void prune(long now) {
		for (Iterator<Candidate> it = RECENT.iterator(); it.hasNext(); ) {
			if (now - it.next().at > CANDIDATE_TTL_MS) it.remove();
		}
	}

	private static String notifyKey(@Nullable String tag, int id) {
		return (tag == null ? "" : tag) + '\u0000' + id;
	}

	static Bundle readNotifyBundle(@Nullable Bundle bundle) {
		return bundle == null ? new Bundle() : bundle;
	}

	private static Object field(Object target, String name) throws Exception {
		for (Class<?> c = target.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
			try {
				final Field f = c.getDeclaredField(name);
				f.setAccessible(true);
				return f.get(target);
			} catch (NoSuchFieldException ignored) {}
		}
		return null;
	}

	private static String stringField(Object target, String name) throws Exception {
		final Object value = field(target, name);
		return value instanceof String ? (String) value : null;
	}

	private static int intField(Object target, String name) throws Exception {
		final Object value = field(target, name);
		return value instanceof Number ? ((Number) value).intValue() : 0;
	}

	private static long longField(Object target, String name) throws Exception {
		final Object value = field(target, name);
		return value instanceof Number ? ((Number) value).longValue() : 0L;
	}
}
