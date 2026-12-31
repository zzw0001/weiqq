package com.oasisfeng.nevo.decorators.wechat;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** WeChat group chats stay native, so only the talker-key classifier is pure enough for JVM tests. */
public class WeChatGroupPolicyTest {
	@Test public void groupTalkerKeysAreRecognized() {
		assertTrue(WeChatGroupPolicy.isGroupTalker("12345678@chatroom"));
		assertTrue(WeChatGroupPolicy.isGroupTalker("work@im.chatroom"));
		assertFalse(WeChatGroupPolicy.isGroupTalker("wxid_abcdef"));
		assertFalse(WeChatGroupPolicy.isGroupTalker("wxid_foo@chatroom.extra"));
		assertFalse(WeChatGroupPolicy.isGroupTalker(""));
		assertFalse(WeChatGroupPolicy.isGroupTalker(null));
	}
}
