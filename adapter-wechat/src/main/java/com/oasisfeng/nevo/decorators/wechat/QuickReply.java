package com.oasisfeng.nevo.decorators.wechat;

import androidx.core.app.NotificationCompat.MessagingStyle.Message;

/** Fixed phrases for the latest incoming message in the rendered conversation. */
final class QuickReply {
    private static final CharSequence[] ORDINARY = {"好的", "收到"};
    private static final CharSequence[] CONFIRMATION = {"是的", "不是", "好的", "收到"};
    private static final String SENTENCE_BREAKS = "。！？.!?\r\n";
    private static final String[] OPEN_MARKERS = {"谁", "什么", "哪", "几", "多少", "怎么", "怎样", "如何", "为什么", "还是"};
    private static final String[] CONFIRMATION_SUFFIXES = {"吗", "对不对", "行不行"};
    private static final String[] CONFIRMATION_MARKERS = {"是不是", "有没有", "能不能", "可不可以", "是否"};

    static CharSequence[] choices(Message latest) {
        if (latest.getDataMimeType() == null && !latest.getExtras().getBoolean(VoiceNotificationText.PLAIN)
                && isConfirmationQuestion(latest.getText()))
            return CONFIRMATION;
        return ORDINARY;
    }

    private static boolean isConfirmationQuestion(CharSequence message) {
        if (message == null) return false;
        String text = message.toString().trim();
        int end = text.length();
        while (end > 0 && SENTENCE_BREAKS.indexOf(text.charAt(end - 1)) >= 0) end--;
        if (end == 0) return false;
        int start = end;
        while (start > 0 && SENTENCE_BREAKS.indexOf(text.charAt(start - 1)) < 0) start--;
        String sentence = text.substring(start, end).trim();
        if (sentence.isEmpty()) return false;
        boolean hasQuestionMark = text.indexOf('？', end) >= 0 || text.indexOf('?', end) >= 0;
        boolean confirmation = endsWithAny(sentence, CONFIRMATION_SUFFIXES)
                || (hasQuestionMark ? containsAny(sentence, CONFIRMATION_MARKERS) : startsWithAny(sentence, CONFIRMATION_MARKERS));
        return confirmation && !containsAny(sentence, OPEN_MARKERS);
    }

    private static boolean containsAny(String text, String[] markers) {
        for (String marker : markers) if (text.contains(marker)) return true;
        return false;
    }

    private static boolean startsWithAny(String text, String[] prefixes) {
        for (String prefix : prefixes) if (text.startsWith(prefix)) return true;
        return false;
    }

    private static boolean endsWithAny(String text, String[] suffixes) {
        for (String suffix : suffixes) if (text.endsWith(suffix)) return true;
        return false;
    }

    private QuickReply() {}
}
