package io.github.imnotify.core.text;

import android.app.Notification;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Parcelable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.BackgroundColorSpan;
import android.text.style.StrikethroughSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.util.Log;

import io.github.imnotify.core.BuildConfig;

import java.util.ArrayList;
import java.util.List;

/** Presentation adapter. The archive and reply/recall policies always read the retained source. */
public final class NotificationMarkdown {
    public static final String RAW_TEXT = "nevo.markdown.rawText";
    public static final String OWNER = "nevo.markdown.owner";
    /** Shared extras flag: text was produced by voice transcription and must stay plain. */
    public static final String PLAIN = "nevo.voice.transcribed";
    private static final String TAG = "WeChat.Markdown";
    // Translucent neutral gray works over light and dark backgrounds without fixing text color.
    public static final int CODE_BACKGROUND = 0x30808080;
    private static final String HEADING_2_FONT = "sans-serif-medium";

    public static CharSequence originalText(Bundle extras) {
        CharSequence raw = extras.getCharSequence(RAW_TEXT);
        return raw != null ? raw : extras.getCharSequence(Notification.EXTRA_TEXT);
    }

    public static CharSequence originalMessageText(Bundle message) {
        Bundle metadata = message.getBundle("extras");
        CharSequence raw = metadata == null ? null : metadata.getCharSequence(RAW_TEXT);
        return raw != null ? raw : message.getCharSequence("text");
    }

    public static void restoreText(Bundle extras) {
        if (!extras.containsKey(RAW_TEXT)) return;
        extras.putCharSequence(Notification.EXTRA_TEXT, originalText(extras));
        extras.remove(RAW_TEXT);
    }

    public static void apply(Notification notification, boolean enabled, String ownerTag) {
        Bundle extras = notification.extras;
        restoreText(extras);
        CharSequence raw = extras.getCharSequence(Notification.EXTRA_TEXT);
        CharSequence rendered = enabled && !extras.getBoolean(PLAIN) ? render(raw) : raw;
        if (rendered != raw) {
            extras.putCharSequence(RAW_TEXT, raw);
            extras.putCharSequence(Notification.EXTRA_TEXT, rendered);
        }
        Parcelable[] messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES);
        if (messages == null) return;
        Parcelable[] output = null;
        for (int i = 0; i < messages.length; i++) {
            if (!(messages[i] instanceof Bundle)) continue;
            Bundle original = (Bundle) messages[i];
            raw = originalMessageText(original);
            Bundle metadata = original.getBundle("extras");
            rendered = enabled && (metadata == null || !metadata.getBoolean(PLAIN)) ? render(raw) : raw;
            if (rendered == raw && (metadata == null || !metadata.containsKey(RAW_TEXT))) continue;
            Bundle message = new Bundle(original);
            message.putCharSequence("text", rendered);
            metadata = metadata == null ? new Bundle() : new Bundle(metadata);
            metadata.remove(RAW_TEXT);
            metadata.remove(OWNER);
            if (rendered != raw) {
                metadata.putCharSequence(RAW_TEXT, raw);
                metadata.putString(OWNER, ownerTag);
            }
            if (!metadata.isEmpty()) message.putBundle("extras", metadata);
            else message.remove("extras");
            if (output == null) output = messages.clone();
            output[i] = message;
        }
        if (output != null) extras.putParcelableArray(Notification.EXTRA_MESSAGES, output);
    }

    /** Restore only module-owned non-style ranges after framework sanitization. */
    public static CharSequence restoreStylesAfterCleanup(CharSequence cleaned, Bundle metadata, String ownerTag) {
        if (cleaned == null || metadata == null
                || ownerTag == null || !ownerTag.equals(metadata.getString(OWNER))) return cleaned;
        CharSequence raw = metadata.getCharSequence(RAW_TEXT);
        if (raw == null || !containsCodeOrHeading(raw)) return cleaned;
        InlineMarkdown.Result parsed = InlineMarkdown.parse(raw.toString());
        if (parsed.limited || !TextUtils.equals(cleaned, parsed.text)) return cleaned;
        SpannableStringBuilder output = null;
        for (InlineMarkdown.Range range : parsed.spans) {
            if ((range.style & InlineMarkdown.HEADING_2) == 0) continue;
            for (InlineMarkdown.Range segment : mediumSegments(parsed.spans, range)) {
                if (hasTypeface(cleaned, segment, HEADING_2_FONT)) continue;
                if (output == null) output = new SpannableStringBuilder(cleaned);
                output.setSpan(new TypefaceSpan(HEADING_2_FONT), segment.start, segment.end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        for (InlineMarkdown.Range range : parsed.spans) {
            if ((range.style & InlineMarkdown.CODE) == 0) continue;
            boolean font = hasTypeface(cleaned, range, "monospace"), background = false;
            if (cleaned instanceof Spanned) {
                Spanned spans = (Spanned) cleaned;
                for (BackgroundColorSpan span : spans.getSpans(range.start, range.end, BackgroundColorSpan.class))
                    if (span.getBackgroundColor() == CODE_BACKGROUND && spans.getSpanStart(span) == range.start
                            && spans.getSpanEnd(span) == range.end) background = true;
            }
            if (font && background) continue;
            if (output == null) output = new SpannableStringBuilder(cleaned);
            if (!font) output.setSpan(new TypefaceSpan("monospace"), range.start, range.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (!background) output.setSpan(new BackgroundColorSpan(CODE_BACKGROUND), range.start, range.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return output == null ? cleaned : output;
    }

    private static boolean containsCodeOrHeading(CharSequence text) {
        for (int i = 0, length = text.length(); i < length; i++) {
            char c = text.charAt(i);
            if (c == '`' || c == '#') return true;
        }
        return false;
    }

    private static boolean hasTypeface(CharSequence text, InlineMarkdown.Range range, String family) {
        if (!(text instanceof Spanned)) return false;
        Spanned styled = (Spanned) text;
        for (TypefaceSpan span : styled.getSpans(range.start, range.end, TypefaceSpan.class))
            if (family.equals(span.getFamily()) && styled.getSpanStart(span) == range.start
                    && styled.getSpanEnd(span) == range.end) return true;
        return false;
    }

    /** Keep inline code monospace even when it appears inside an H2 line. */
    private static List<InlineMarkdown.Range> mediumSegments(List<InlineMarkdown.Range> ranges, InlineMarkdown.Range heading) {
        List<InlineMarkdown.Range> segments = new ArrayList<>();
        int start = heading.start;
        for (InlineMarkdown.Range range : ranges) {
            if ((range.style & InlineMarkdown.CODE) == 0 || range.end <= start || range.start >= heading.end) continue;
            if (start < range.start) segments.add(new InlineMarkdown.Range(start, range.start, InlineMarkdown.HEADING_2));
            start = Math.min(heading.end, range.end);
        }
        if (start < heading.end) segments.add(new InlineMarkdown.Range(start, heading.end, InlineMarkdown.HEADING_2));
        return segments;
    }

    public static CharSequence render(CharSequence source) {
        if (source == null) return null;
        try {
            InlineMarkdown.Result parsed = InlineMarkdown.parse(source.toString());
            if (parsed.limited && BuildConfig.DEBUG) Log.d(TAG, "source=markdown_skipped reason=limit");
            if (parsed.spans.isEmpty()) return source;
            // Delete only the delimiters so existing spans and emoji keep their positions.
            SpannableStringBuilder text = new SpannableStringBuilder(source);
            for (int i = parsed.removed.size() - 1; i >= 0; i--) {
                InlineMarkdown.Range range = parsed.removed.get(i);
                text.delete(range.start, range.end);
            }
            for (InlineMarkdown.Range range : parsed.spans)
                if ((range.style & InlineMarkdown.HEADING_2) != 0)
                    for (InlineMarkdown.Range segment : mediumSegments(parsed.spans, range))
                        text.setSpan(new TypefaceSpan(HEADING_2_FONT), segment.start, segment.end,
                                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            for (InlineMarkdown.Range range : parsed.spans) {
                if ((range.style & InlineMarkdown.CODE) != 0) {
                    text.setSpan(new TypefaceSpan("monospace"), range.start, range.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    text.setSpan(new BackgroundColorSpan(CODE_BACKGROUND), range.start, range.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                int style = ((range.style & (InlineMarkdown.BOLD | InlineMarkdown.HEADING_1)) != 0 ? Typeface.BOLD : 0)
                        | ((range.style & InlineMarkdown.ITALIC) != 0 ? Typeface.ITALIC : 0);
                if (style != 0) text.setSpan(new StyleSpan(style), range.start, range.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if ((range.style & InlineMarkdown.STRIKE) != 0)
                    text.setSpan(new StrikethroughSpan(), range.start, range.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            return text;
        } catch (RuntimeException failure) {
            Log.w(TAG, "source=markdown_fallback type=" + failure.getClass().getSimpleName());
            return source;
        }
    }
}
