package com.oasisfeng.nevo.decorators.wechat;

import android.app.Notification;
import android.os.Bundle;
import android.util.Log;
import androidx.core.app.NotificationCompat;
import com.oasisfeng.nevo.decorators.wechat.ConversationManager.Conversation;
import com.oasisfeng.nevo.decorators.wechat.BuildConfig;

/** Reads original platform evidence and stamps only explicit provenance, not inferred layout flags. */
final class ConversationClassification {
    static final String TYPE = "nevo.verifiedType";
    static final String SOURCE = "nevo.typeSource";

    enum Source { UNKNOWN, TALKER, NATIVE_STYLE }

    static final class Decision {
        final int type;
        final Source source;
        Decision(int type, Source source) { this.type = type; this.source = source; }
    }

    /** Body/ticker text is deliberately not an input: it cannot prove a conversation's type. */
    static Decision resolve(String talker, Boolean nativeGroup, Decision cached) {
        if (talker != null && !talker.trim().isEmpty()) {
            int type = talker.endsWith("@chatroom") || talker.endsWith("@im.chatroom") ? Conversation.TYPE_GROUP_CHAT
                    : talker.startsWith("gh_") ? Conversation.TYPE_BOT : Conversation.TYPE_DIRECT_MESSAGE;
            return new Decision(type, Source.TALKER);
        }
        if (nativeGroup != null) return new Decision(nativeGroup ? Conversation.TYPE_GROUP_CHAT : Conversation.TYPE_DIRECT_MESSAGE, Source.NATIVE_STYLE);
        if (cached != null && cached.source != Source.UNKNOWN) return cached;
        return new Decision(Conversation.TYPE_UNKNOWN, Source.UNKNOWN);
    }

    static boolean sameKnownTalker(String a, String b) {
        return a != null && !a.isEmpty() && a.equals(b);
    }

    static Decision resolve(Conversation cached, Notification n) {
        Bundle extras = n.extras;
        boolean stored = extras.getBoolean(NotificationMessages.STORED);
        Boolean nativeGroup = !stored && "android.app.Notification$MessagingStyle".equals(extras.getString(Notification.EXTRA_TEMPLATE))
                && extras.containsKey(NotificationCompat.EXTRA_IS_GROUP_CONVERSATION)
                ? extras.getBoolean(NotificationCompat.EXTRA_IS_GROUP_CONVERSATION) : null;
        Decision restored = stored ? restore(extras) : null;
        Decision previous = cached.typeEvidence != null ? cached.typeEvidence : restored;
        String key = cached.key;
        if (key == null && restored != null) key = extras.getString(NotificationMessages.KEY);
        Decision decision = resolve(key, nativeGroup, previous);
        if (key != null) cached.key = key;
        cached.typeEvidence = decision;
        if (BuildConfig.DEBUG) Log.d("WeChat.Identity", "source=classification type=" + decision.type
                + " evidence=" + decision.source + " nativeFlag=" + (nativeGroup != null) + " stored=" + stored);
        return decision;
    }

    static void stamp(Conversation c, Bundle extras) {
        if (c.typeEvidence == null) return;
        extras.putInt(TYPE, c.typeEvidence.type);
        extras.putString(SOURCE, c.typeEvidence.source.name());
    }

    private static Decision restore(Bundle extras) {
        int type = extras.getInt(TYPE, -1);
        String source = extras.getString(SOURCE);
        if (type < Conversation.TYPE_DIRECT_MESSAGE || type > Conversation.TYPE_BOT) return null;
        if (!"TALKER".equals(source) && !"NATIVE_STYLE".equals(source)) return null;
        return new Decision(type, Source.valueOf(source));
    }
}
