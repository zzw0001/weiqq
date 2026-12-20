package com.oasisfeng.nevo.decorators.wechat;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Pure tests for the WeChat -> normalized-model bridge used by the opt-in core pipeline. */
public class WeChatConversationNormalizerTest {
	@Test public void groupContentSplitsSenderAndMessage() {
		String[] split = WeChatConversationNormalizer.splitGroupContent("Alice: hello world");
		assertArrayEquals(new String[]{"Alice", "hello world"}, split);
		split = WeChatConversationNormalizer.splitGroupContent("张三: 图片");
		assertArrayEquals(new String[]{"张三", "图片"}, split);
	}

	@Test public void privateOrNonGroupContentIsNotSplit() {
		assertNull(WeChatConversationNormalizer.splitGroupContent("hello world"));
		assertNull(WeChatConversationNormalizer.splitGroupContent("https://example.com/a"));
		assertNull(WeChatConversationNormalizer.splitGroupContent(": no sender"));
		assertNull(WeChatConversationNormalizer.splitGroupContent("Alice: "));
		assertNull(WeChatConversationNormalizer.splitGroupContent(null));
	}

	@Test public void imagePlaceholdersAreRecognized() {
		assertTrue(WeChatConversationNormalizer.isImagePlaceholder("[图片]"));
		assertTrue(WeChatConversationNormalizer.isImagePlaceholder("图片"));
		assertTrue(WeChatConversationNormalizer.isImagePlaceholder("Alice: [图片]"));
		assertTrue(WeChatConversationNormalizer.isImagePlaceholder("[Image]"));
		assertFalse(WeChatConversationNormalizer.isImagePlaceholder("hello"));
		assertFalse(WeChatConversationNormalizer.isImagePlaceholder("[图片] 文字"));
		assertFalse(WeChatConversationNormalizer.isImagePlaceholder(null));
	}
}
