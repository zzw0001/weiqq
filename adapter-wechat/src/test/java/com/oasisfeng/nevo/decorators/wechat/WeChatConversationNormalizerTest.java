package com.oasisfeng.nevo.decorators.wechat;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Pure tests for the WeChat -> normalized-model bridge used by the opt-in core pipeline. */
public class WeChatConversationNormalizerTest {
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
