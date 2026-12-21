package io.github.imnotify.adapter.qq;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import io.github.imnotify.core.model.ConversationSnapshot;
import io.github.imnotify.core.model.ReplyCallback;
import io.github.imnotify.core.notify.ConversationExtractor;
import io.github.imnotify.core.notify.EnhancementRequest;
import io.github.imnotify.core.notify.StandardConversationExtractor;

/**
 * QQ 9.2.70 conversation extraction: reuses the standard title/text extraction and enriches the
 * conversation identity with the NT peerUid/chatType captured from the notification pipeline so
 * the QQ DirectReplyHandler can dispatch through IMsgSendHelper.
 */
final class QQConversationExtractor implements ConversationExtractor {
	private static final ReplyCallback NO_OP = (conversationId, text, completion) -> completion.onResult(false, "unused");
	private final StandardConversationExtractor delegate;

	QQConversationExtractor() {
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
				+ " chatType=" + target.chatType);
		return new ConversationSnapshot(base.appId(), target.conversationKey(), base.title(), base.isGroup(),
				base.self(), base.messages(), NO_OP, "回复", true);
	}
}
