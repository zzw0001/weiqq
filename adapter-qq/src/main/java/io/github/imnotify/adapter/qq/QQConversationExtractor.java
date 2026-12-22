package io.github.imnotify.adapter.qq;

import android.app.Notification;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.github.imnotify.core.model.ConversationSnapshot;
import io.github.imnotify.core.model.ImageQuality;
import io.github.imnotify.core.model.ImageRef;
import io.github.imnotify.core.model.NormalizedMessage;
import io.github.imnotify.core.model.ReplyCallback;
import io.github.imnotify.core.model.Sender;
import io.github.imnotify.core.notify.ConversationExtractor;
import io.github.imnotify.core.notify.EnhancementRequest;
import io.github.imnotify.core.notify.StandardConversationExtractor;

/**
 * QQ 9.2.70 conversation extraction: reuses the standard title/text extraction and enriches the
 * conversation identity with the NT peerUid/chatType captured from the notification pipeline so
 * the QQ DirectReplyHandler can dispatch through IMsgSendHelper. The newest message also carries
 * QQ's msgUniqueId so the image notification provider can resolve the exact message without
 * reading host databases.
 */
final class QQConversationExtractor implements ConversationExtractor {
	static final String MESSAGE_ID_PREFIX = "qqmsg|";
	private static final int HISTORY_LIMIT = 6;
	private static final int HISTORY_FETCH_LIMIT = 10;
	private static final long HISTORY_TIMEOUT_MS = 180L;
	private static final long RECENT_WINDOW_MS = 15L * 60L * 1000L;
	private static final long DUPLICATE_WINDOW_MS = 5_000L;
	private static final Pattern UNREAD_SUFFIX = Pattern.compile(
			"\\s*[（(]\\s*(\\d+)\\s*条[^()（）]*[)）]\\s*$");
	private static final ReplyCallback NO_OP = (conversationId, text, completion) -> completion.onResult(false, "unused");
	private final StandardConversationExtractor delegate;
	@Nullable private final QQKernelBridge bridge;

	QQConversationExtractor() {
		this(null);
	}

	QQConversationExtractor(@Nullable QQKernelBridge bridge) {
		this.bridge = bridge;
		this.delegate = new StandardConversationExtractor(QQAdapter.ADAPTER_ID, "我", NO_OP, true);
	}

	@Override @Nullable
	public ConversationSnapshot extract(@NonNull EnhancementRequest request) {
		final ConversationSnapshot base = delegate.extract(request);
		if (base == null) return null;
		QQNotificationTargetStore.Target target = QQNotificationTargetStore.resolve(request.tag, request.id, base.title());
		if (target == null) target = QQNotificationTargetStore.resolve(null, request.id, base.title());
		if (target == null) {
			android.util.Log.d("ImNotify.QQ.Target", "extract_miss id=" + request.id + " tag=" + request.tag);
			return base;
		}
		if (target.chatType == 2) {
			// QQ group notifications are intentionally left exactly as QQ posts them.
			android.util.Log.d("ImNotify.QQ.Target", "skip_group id=" + request.id);
			return null;
		}
		android.util.Log.d("ImNotify.QQ.Target", "extract_hit id=" + request.id + " tag=" + request.tag
				+ " chatType=" + target.chatType + " hasMessage=" + (target.msgUniqueId > 0));
		final String conversationId = target.conversationKey();
		CharSequence rawTitle = null;
		if (request.notification != null && request.notification.extras != null) {
			rawTitle = request.notification.extras.getCharSequence(Notification.EXTRA_TITLE);
		}
		final int unreadCount = parseUnreadCount(rawTitle != null ? rawTitle : base.title());
		String displayTitle = target.title != null && !target.title.isEmpty()
				? cleanTitle(target.title) : cleanTitle(base.title());
		if (displayTitle.isEmpty()) displayTitle = base.title();
		final boolean group = base.isGroup() || target.chatType == 2;
		final List<NormalizedMessage> source = base.messages();
		final List<NormalizedMessage> messages = new ArrayList<>(source.size());
		for (int i = 0; i < source.size(); i++) {
			final NormalizedMessage message = source.get(i);
			final boolean latest = i == source.size() - 1;
			final String messageId = latest && target.msgUniqueId > 0
					? qqMessageId(target.msgUniqueId) : message.messageId();
			final String text = message.text();
			final boolean image = message.kind() == NormalizedMessage.Kind.IMAGE
					|| StandardConversationExtractor.isImagePlaceholder(text)
					|| (message.image() != null && message.image().isPresent());
			final boolean voice = !image && (message.kind() == NormalizedMessage.Kind.VOICE
					|| StandardConversationExtractor.isVoicePlaceholder(text));
			Sender sender = message.sender();
			if (!sender.self && !group && !displayTitle.isEmpty()) {
				sender = new Sender(sender.id, displayTitle, false);
			}
			if (image) {
				final ImageRef existing = message.image();
				final String remoteId = target.msgUniqueId > 0 ? Long.toString(target.msgUniqueId)
						: "latest";
				final ImageRef ref = new ImageRef(messageId,
						existing == null ? null : existing.thumbnailPath(),
						existing == null ? null : existing.localPath(),
						existing == null ? null : existing.mimeType(),
						existing == null ? 0 : existing.width(),
						existing == null ? 0 : existing.height(),
						existing == null ? 0 : existing.sizeBytes(),
						remoteId, conversationId, ImageQuality.UNKNOWN);
				messages.add(new NormalizedMessage(conversationId, messageId, sender, text,
						message.timestamp(), NormalizedMessage.Kind.IMAGE, ref,
						message.firstAppearance(), true));
			} else {
				messages.add(new NormalizedMessage(conversationId, messageId, sender, text,
						message.timestamp(), voice ? NormalizedMessage.Kind.VOICE : message.kind(),
						message.image(), message.firstAppearance(), message.placeholderForImage()));
			}
		}
		return new ConversationSnapshot(base.appId(), conversationId, displayTitle, group,
				base.self(), enrichWithRecentHistory(messages, base, target, conversationId,
						displayTitle, unreadCount), NO_OP, "回复", true);
	}

	private List<NormalizedMessage> enrichWithRecentHistory(List<NormalizedMessage> current,
			ConversationSnapshot base, QQNotificationTargetStore.Target target, String conversationId,
			String displayTitle, int unreadCount) {
		if (bridge == null || !bridge.isAvailable() || current.isEmpty()) {
			return current;
		}
		try {
			final QQKernelBridge.ContactInfo contact =
					bridge.createContact(target.chatType, target.peerUid, target.guildId);
			if (contact == null) return current;
			final List<QQKernelBridge.MessageInfo> recent =
					bridge.findLatestMessages(contact, HISTORY_FETCH_LIMIT, HISTORY_TIMEOUT_MS);
			if (recent.isEmpty()) return current;
			final List<QQKernelBridge.MessageInfo> sorted = new ArrayList<>(recent);
			sorted.sort((left, right) -> {
				if (left.msgTime != right.msgTime) return Long.compare(left.msgTime, right.msgTime);
				if (left.msgSeq != right.msgSeq) return Long.compare(left.msgSeq, right.msgSeq);
				return Long.compare(left.msgId, right.msgId);
			});
			final String selfUid = bridge.currentSelfUid();
			final long fallbackTime = current.get(current.size() - 1).timestamp();
			final List<NormalizedMessage> all = new ArrayList<>();
			String latestVoiceTranscript = null;
			for (QQKernelBridge.MessageInfo message : sorted) {
				final QQKernelBridge.ElementInfo ptt = message.firstPttElement();
				final String text;
				final NormalizedMessage.Kind kind;
				if (ptt != null) {
					final String cached = bridge.pttText(message);
					if (target.msgUniqueId > 0 && message.msgId == target.msgUniqueId
							&& cached != null && !cached.isEmpty()) {
						latestVoiceTranscript = cached;
					}
					text = voiceDisplayText(cached);
					kind = NormalizedMessage.Kind.VOICE;
				} else {
					text = bridge.textContent(message);
					kind = NormalizedMessage.Kind.TEXT;
				}
				if (text == null || text.isEmpty()) continue;
				final String senderUid = message.senderUid;
				final boolean self = isSelfMessage(message, selfUid, target);
				final String displayName = message.senderName.isEmpty()
						? displayTitle : message.senderName;
				final Sender sender = self ? base.self()
						: new Sender(senderUid.isEmpty() ? target.peerUid : senderUid,
								displayName, false);
				final long timestamp = normalizedTime(message.msgTime, fallbackTime);
				all.add(new NormalizedMessage(conversationId, qqMessageId(message.msgId),
						sender, text, timestamp, kind, null, true, false));
			}
			final NormalizedMessage latest = current.get(current.size() - 1);
			int latestIndex = findDuplicate(all, latest);
			if (latestIndex < 0) all.add(latest);
			else {
				final NormalizedMessage existing = all.get(latestIndex);
				if (existing.kind() == NormalizedMessage.Kind.VOICE
						&& latest.kind() != NormalizedMessage.Kind.IMAGE) {
					String mergedText = latest.text();
					if (latestVoiceTranscript != null && !latestVoiceTranscript.isEmpty()
							&& !mergedText.contains(latestVoiceTranscript)) {
						mergedText = mergedText.isEmpty() ? latestVoiceTranscript
								: mergedText + "\n" + latestVoiceTranscript;
					}
					all.set(latestIndex, new NormalizedMessage(latest.conversationId(),
							latest.messageId(), latest.sender(), mergedText, latest.timestamp(),
							NormalizedMessage.Kind.VOICE, latest.image(),
							latest.firstAppearance(), latest.placeholderForImage()));
				} else if (latest.kind() == NormalizedMessage.Kind.IMAGE || latest.hasImageSource()) {
					all.set(latestIndex, latest);
				}
			}
			if (all.isEmpty()) return current;

			long latestTime = fallbackTime;
			for (NormalizedMessage item : all) {
				if (item.timestamp() > latestTime) latestTime = item.timestamp();
			}
			long cutoff = latestTime - RECENT_WINDOW_MS;
			if (unreadCount > 0) {
				int seen = 0;
				for (int i = all.size() - 1; i >= 0; i--) {
					if (all.get(i).sender().self) continue;
					seen++;
					if (seen == unreadCount) {
						cutoff = all.get(i).timestamp();
						break;
					}
				}
			}
			long lastSelfTime = 0L;
			long latestPeerTime = 0L;
			for (NormalizedMessage item : all) {
				if (item.sender().self) {
					if (item.timestamp() > lastSelfTime) lastSelfTime = item.timestamp();
				} else if (item.timestamp() > latestPeerTime) {
					latestPeerTime = item.timestamp();
				}
			}
			// A self reply starts a new notification round: older messages from a previous
			// round must not be carried into the next notification.
			if (lastSelfTime > 0L && latestPeerTime > lastSelfTime) {
				cutoff = Math.max(cutoff, lastSelfTime + 1L);
			}
			final List<NormalizedMessage> out = new ArrayList<>();
			for (NormalizedMessage item : all) {
				if (item.timestamp() >= cutoff) out.add(item);
			}
			if (out.isEmpty()) return current;
			if (BuildConfig.DEBUG) {
				int selfCount = 0;
				for (NormalizedMessage item : out) if (item.sender().self) selfCount++;
				android.util.Log.i("ImNotify.QQ.Target", "history_used size=" + out.size()
						+ " self=" + selfCount + " unread=" + unreadCount);
			}
			while (out.size() > HISTORY_LIMIT) out.remove(0);
			return out;
		} catch (Throwable failure) {
			return current;
		}
	}

	private static String voiceDisplayText(@Nullable String cachedTranscript) {
		if (cachedTranscript == null || cachedTranscript.isEmpty()) return "[语音]";
		String text = cachedTranscript.length() > 4000
				? cachedTranscript.substring(0, 4000) : cachedTranscript;
		return "[语音]\n" + text;
	}

	private static int findDuplicate(@NonNull List<NormalizedMessage> messages,
			@NonNull NormalizedMessage latest) {
		for (int i = 0; i < messages.size(); i++) {
			if (messages.get(i).messageId().equals(latest.messageId())) return i;
		}
		if (messages.isEmpty()) return -1;
		final int last = messages.size() - 1;
		final NormalizedMessage candidate = messages.get(last);
		if (candidate.sender().self == latest.sender().self
				&& candidate.text().equals(latest.text())
				&& Math.abs(candidate.timestamp() - latest.timestamp()) <= DUPLICATE_WINDOW_MS) {
			return last;
		}
		return -1;
	}

	private static boolean isSelfMessage(QQKernelBridge.MessageInfo message, @Nullable String selfUid,
			QQNotificationTargetStore.Target target) {
		final String senderUid = message.senderUid;
		if (selfUid != null && !selfUid.isEmpty()) return selfUid.equals(senderUid);
		if (target.chatType == 1) {
			return !senderUid.isEmpty() && !senderUid.equals(target.peerUid);
		}
		return false;
	}

	private static long normalizedTime(long msgTime, long fallback) {
		if (msgTime <= 0) return fallback;
		return msgTime < 100_000_000_000L ? msgTime * 1000L : msgTime;
	}

	private static int parseUnreadCount(@Nullable CharSequence title) {
		if (title == null) return 0;
		try {
			final Matcher matcher = UNREAD_SUFFIX.matcher(title);
			if (!matcher.find()) return 0;
			return Integer.parseInt(matcher.group(1));
		} catch (Throwable failure) {
			return 0;
		}
	}

	@NonNull private static String cleanTitle(@NonNull String title) {
		try {
			return UNREAD_SUFFIX.matcher(title).replaceFirst("").trim();
		} catch (Throwable failure) {
			return title;
		}
	}

	static String qqMessageId(long msgUniqueId) {
		return MESSAGE_ID_PREFIX + msgUniqueId;
	}

	@Nullable
	static Long parseQqMessageId(@Nullable String messageId) {
		if (messageId == null || !messageId.startsWith(MESSAGE_ID_PREFIX)) return null;
		try {
			long value = Long.parseLong(messageId.substring(MESSAGE_ID_PREFIX.length()));
			return value > 0 ? value : null;
		} catch (NumberFormatException invalid) {
			return null;
		}
	}

}
