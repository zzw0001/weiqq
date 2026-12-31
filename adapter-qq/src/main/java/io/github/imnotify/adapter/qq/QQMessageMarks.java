package io.github.imnotify.adapter.qq;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * In-memory, bounded metadata marks used only to decorate already visible QQ message views:
 * - blocked incoming recalls (anti-revoke), matched by chat/sequence/random/sender;
 * - flash pictures whose subMsgType bit was cleared, matched by local msgId.
 * No message text, content, file path, or UID is persisted or written to logs. The store is reset
 * with the process and keeps only the most recent metadata entries.
 */
final class QQMessageMarks {
	private static final int MAX_RECALL_MARKS = 512;
	private static final int MAX_FLASH_MARKS = 512;

	static final class MessageSnapshot {
		final int chatType;
		@NonNull final String peerUid;
		@NonNull final String guildId;
		@NonNull final String senderUid;
		final long msgId;
		final long msgSeq;
		final long msgRandom;
		final long msgTime;

		MessageSnapshot(int chatType, @Nullable String peerUid, @Nullable String guildId,
				@Nullable String senderUid, long msgId, long msgSeq, long msgRandom, long msgTime) {
			this.chatType = chatType;
			this.peerUid = peerUid == null ? "" : peerUid;
			this.guildId = guildId == null ? "" : guildId;
			this.senderUid = senderUid == null ? "" : senderUid;
			this.msgId = msgId;
			this.msgSeq = msgSeq;
			this.msgRandom = msgRandom;
			this.msgTime = msgTime;
		}
	}

	private static final LinkedHashMap<String, QQRecallPacketFilter.BlockedTarget> RECALL_MARKS =
			new LinkedHashMap<>();
	private static final LinkedHashSet<Long> FLASH_MSG_IDS = new LinkedHashSet<>();
	private static volatile Runnable sRecallListener;

	private QQMessageMarks() {}

	static void setRecallListener(@Nullable Runnable listener) {
		sRecallListener = listener;
	}

	static void addRecallTargets(@NonNull List<QQRecallPacketFilter.BlockedTarget> targets) {
		if (targets.isEmpty()) return;
		boolean changed = false;
		synchronized (QQMessageMarks.class) {
			for (QQRecallPacketFilter.BlockedTarget target : targets) {
				if (target.msgSeq <= 0 && target.msgId <= 0) continue;
				final String key = target.chatType + "|" + target.peerUid + "|"
						+ target.msgSeq + "|" + target.msgRandom;
				RECALL_MARKS.remove(key);
				RECALL_MARKS.put(key, target);
				changed = true;
			}
			trim(RECALL_MARKS, MAX_RECALL_MARKS);
		}
		final Runnable listener = sRecallListener;
		if (changed && listener != null) listener.run();
	}

	static synchronized boolean matchesRecall(@Nullable MessageSnapshot message) {
		if (message == null || RECALL_MARKS.isEmpty()) return false;
		for (QQRecallPacketFilter.BlockedTarget target : RECALL_MARKS.values()) {
			if (matches(target, message)) return true;
		}
		return false;
	}

	private static boolean matches(@NonNull QQRecallPacketFilter.BlockedTarget target,
			@NonNull MessageSnapshot message) {
		if (target.chatType != message.chatType) return false;
		if (target.msgSeq > 0 && message.msgSeq > 0) {
			if (target.msgSeq != message.msgSeq) return false;
		} else if (target.msgId > 0 && message.msgId > 0) {
			if (target.msgId != message.msgId) return false;
		} else {
			return false;
		}
		if (target.msgRandom != 0 && message.msgRandom != 0
				&& unsigned(target.msgRandom) != unsigned(message.msgRandom)) {
			return false;
		}
		if (!target.senderUid.isEmpty() && !message.senderUid.isEmpty()
				&& !target.senderUid.equals(message.senderUid)) {
			return false;
		}
		if (target.chatType == 1 && !target.peerUid.isEmpty() && !message.peerUid.isEmpty()
				&& !target.peerUid.equals(message.peerUid)) {
			return false;
		}
		if (target.msgRandom == 0 && target.msgTime != 0 && message.msgTime != 0
				&& target.msgTime != message.msgTime) {
			return false;
		}
		return true;
	}

	static synchronized void markFlash(long msgId) {
		if (msgId <= 0) return;
		FLASH_MSG_IDS.remove(msgId);
		FLASH_MSG_IDS.add(msgId);
		trim(FLASH_MSG_IDS, MAX_FLASH_MARKS);
	}

	static synchronized boolean isFlash(long msgId) {
		return msgId > 0 && FLASH_MSG_IDS.contains(msgId);
	}

	@NonNull static synchronized List<QQRecallPacketFilter.BlockedTarget> recallSnapshot() {
		return new ArrayList<>(RECALL_MARKS.values());
	}

	private static long unsigned(long value) {
		return value & 0xffffffffL;
	}

	private static void trim(@NonNull Map<?, ?> map, int max) {
		final Iterator<?> iterator = map.keySet().iterator();
		while (map.size() > max && iterator.hasNext()) {
			iterator.next();
			iterator.remove();
		}
	}

	private static void trim(@NonNull LinkedHashSet<Long> set, int max) {
		final Iterator<Long> iterator = set.iterator();
		while (set.size() > max && iterator.hasNext()) {
			iterator.next();
			iterator.remove();
		}
	}

	static synchronized void clearAll() {
		RECALL_MARKS.clear();
		FLASH_MSG_IDS.clear();
		sRecallListener = null;
	}
}
