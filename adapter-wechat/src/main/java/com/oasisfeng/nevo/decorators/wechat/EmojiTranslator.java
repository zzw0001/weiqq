package com.oasisfeng.nevo.decorators.wechat;

import android.text.SpannableStringBuilder;

import java.util.HashMap;
import java.util.Map;

/**
 * Translate Emoji markers to Emoji characters.
 *
 * Created by Oasis on 2018-8-9.
 */
public class EmojiTranslator {

	private static final Map<String, String> CHINESE_MAP = new HashMap<>(EmojiMap.MAP.length);
	private static final Map<String, String> ENGLISH_MAP = new HashMap<>(EmojiMap.MAP.length);
	static {
		for (final String[] entry : EmojiMap.MAP) {
			if (entry[0] != null)
				CHINESE_MAP.put(entry[0], entry[2]);
			if (entry[1] != null)
				ENGLISH_MAP.put(entry[1], entry[2]);
		}
	}

	static CharSequence translate(final CharSequence text) {
		return translate(text, false);
	}

	/** Media placeholders are transcript text, including when quoted inside an ordinary message. */
	static CharSequence translateMessageText(final CharSequence text) {
		return translate(text, true);
	}

	private static CharSequence translate(final CharSequence text, final boolean preserveMediaMarkers) {
		if (text == null) return null;
		final int length = text.length();
		if (length < 3) return text;

		SpannableStringBuilder builder = null;
		int offset = 0;
		int start = -1;
		for (int i = 0; i < length; i++) {
			final char c = text.charAt(i);
			if (c == '[') {
				start = i;
			} else if (c == ']' && start >= 0) {
				if (i - start > 1) { // At least 1 char between brackets
					final String marker = text.subSequence(start + 1, i).toString();
					final char first_char = marker.charAt(0);
					final String emoji = (first_char >= 'A' && first_char <= 'Z' ? ENGLISH_MAP : CHINESE_MAP).get(marker);
					if (emoji != null && !(preserveMediaMarkers && isMediaMarker(marker))) {
						if (builder == null) builder = new SpannableStringBuilder(text);
						builder.replace(start + offset, i + 1 + offset, emoji);
						offset += emoji.length() - marker.length() - 2;
					}
				}
				start = -1;
			}
		}
		return builder != null ? builder : text;
	}

	private static boolean isMediaMarker(String marker) {
		return switch (marker) {
			case "表情", "动画表情", "图片", "视频", "文件", "链接", "音乐", "位置", "红包", "转账", "小程序", "语音" -> true;
			default -> false;
		};
	}
}
