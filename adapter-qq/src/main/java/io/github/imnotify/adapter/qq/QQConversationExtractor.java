package io.github.imnotify.adapter.qq;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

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
	private static final long HISTORY_TIMEOUT_MS = 180L;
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
		android.util.Log.d("ImNotify.QQ.Target", "extract_hit id=" + request.id + " tag=" + request.tag
				+ " chatType=" + target.chatType + " hasMessage=" + (target.msgUniqueId > 0));
		final String conversationId = target.conversationKey();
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
				messages.add(new NormalizedMessage(conversationId, messageId, message.sender(), text,
						message.timestamp(), NormalizedMessage.Kind.IMAGE, ref,
						message.firstAppearance(), true));
			} else {
				messages.add(new NormalizedMessage(conversationId, messageId, message.sender(), text,
						message.timestamp(), message.kind(), message.image(),
						message.firstAppearance(), message.placeholderForImage()));
			}
		}
		return new ConversationSnapshot(base.appId(), conversationId, base.title(), base.isGroup(),
				base.self(), enrichWithRecentHistory(messages, base, target, conversationId), NO_OP, "回复", true);
	}

	private List<NormalizedMessage> enrichWithRecentHistory(List<NormalizedMessage> current,
			ConversationSnapshot base, QQNotificationTargetStore.Target target, String conversationId) {
		if (bridge == null || !bridge.isAvailable() || current.isEmpty()) {
			return current;
		}
		try {
			final QQKernelBridge.ContactInfo contact =
					bridge.createContact(target.chatType, target.peerUid, target.guildId);
			if (contact == null) return current;
			final List<QQKernelBridge.MessageInfo> recent =
					bridge.findLatestMessages(contact, HISTORY_LIMIT, HISTORY_TIMEOUT_MS);
			if (recent.isEmpty()) return current;
			final List<QQKernelBridge.MessageInfo> sorted = new ArrayList<>(recent);
			sorted.sort((left, right) -> {
				if (left.msgTime != right.msgTime) return Long.compare(left.msgTime, right.msgTime);
				if (left.msgSeq != right.msgSeq) return Long.compare(left.msgSeq, right.msgSeq);
				return Long.compare(left.msgId, right.msgId);
			});
			final String selfUid = bridge.currentSelfUid();
			final String fallbackPeerName = target.title != null && !target.title.isEmpty()
					? target.title : base.title();
			final List<NormalizedMessage> out = new ArrayList<>();
			for (QQKernelBridge.MessageInfo message : sorted) {
				final String text = bridge.textContent(message);
				if (text == null || text.isEmpty()) continue;
				final String senderUid = message.senderUid;
				final boolean self;
				if (selfUid != null && !selfUid.isEmpty()) {
					self = selfUid.equals(senderUid);
				} else if (target.chatType == 1) {
					self = !senderUid.isEmpty() && !senderUid.equals(target.peerUid);
				} else {
					self = false;
				}
				final String displayName = message.senderName.isEmpty()
						? fallbackPeerName : message.senderName;
				final Sender sender = self ? base.self()
						: new Sender(senderUid.isEmpty() ? target.peerUid : senderUid,
								displayName, false);
				final long timestamp = message.msgTime > 0
						? (message.msgTime < 100_000_000_000L ? message.msgTime * 1000L : message.msgTime)
						: current.get(current.size() - 1).timestamp();
				out.add(new NormalizedMessage(conversationId, qqMessageId(message.msgId),
						sender, text, timestamp, NormalizedMessage.Kind.TEXT, null, true, false));
			}
			if (out.isEmpty()) return current;
			if (BuildConfig.DEBUG) {
				int selfCount = 0;
				for (NormalizedMessage item : out) if (item.sender().self) selfCount++;
				android.util.Log.i("ImNotify.QQ.Target", "history_used size=" + out.size()
						+ " self=" + selfCount);
			}
			final NormalizedMessage latest = current.get(current.size() - 1);
			int latestIndex = -1;
			for (int i = 0; i < out.size(); i++) {
				if (out.get(i).messageId().equals(latest.messageId())) {
					latestIndex = i;
					break;
				}
			}
			if (latestIndex < 0) out.add(latest);
			else if (latest.kind() == NormalizedMessage.Kind.IMAGE || latest.hasImageSource()) {
				out.set(latestIndex, latest);
			}
			while (out.size() > HISTORY_LIMIT) out.remove(0);
			return out;
		} catch (Throwable failure) {
			return current;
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
