package com.oasisfeng.nevo.decorators.wechat;

import org.junit.Test;

import static com.oasisfeng.nevo.decorators.wechat.WeChatProfileSelector.MatchKind.EXACT;
import static com.oasisfeng.nevo.decorators.wechat.WeChatProfileSelector.MatchKind.EXPERIMENTAL;
import static org.junit.Assert.*;

public class WeChat8080ProfilesTest {
    @Test public void phoneAndTabletHaveIndependentExactMappings() {
        for (long code : new long[] {3202, 3220}) {
            String label = "8.0.80/" + code;
            assertEquals(label, WeChatImageProfile.forVersion("8.0.80", code).label);
            assertEquals(label, WeChatRecallEvents.Profile.forVersion("8.0.80", code).label);
            assertTrue(WeChatReadEvents.supports("8.0.80", code));
            assertTrue(WeChatAvatar.supported("8.0.80", code));
            assertTrue(WeChatEmojiHooks.supports("8.0.80", code));
            assertEquals(code == 3202 ? "pw5" : "jv5", WeChatVoiceAdapter.profile("8.0.80", code).resource());

            assertEquals("wechat-legacy", WeChatReplyProfile.forPackage("8.0.79", code).label);
            assertNull(WeChatImageProfile.forVersion("8.0.79", code));
            assertNull(WeChatRecallEvents.Profile.forVersion("8.0.79", code));
            assertFalse(WeChatReadEvents.supports("8.0.79", code));
            assertFalse(WeChatAvatar.supported("8.0.79", code));
            assertFalse(WeChatEmojiHooks.supports("8.0.79", code));
            assertNull(WeChatVoiceAdapter.profile("8.0.79", code));
        }
    }

    @Test public void sharedPhoneSignaturesDoNotMakeUnknownBuildAmbiguous() {
        WeChatProfileSelector selector = new WeChatProfileSelector(3);
        WeChatProfileSelector.BuildId phone = new WeChatProfileSelector.BuildId("8.0.80", 3202, 1);
        WeChatProfileSelector.BuildId unknown = new WeChatProfileSelector.BuildId("8.0.80", 3201, 1);
        assertEquals(EXACT, selector.select("reply", phone, WeChatReplyProfile.candidates(), p -> true, null).kind);
        assertEquals(EXPERIMENTAL, selector.select("reply", unknown, WeChatReplyProfile.candidates(),
                p -> !p.label.endsWith("/3220"), null).kind);
        assertEquals(EXPERIMENTAL, selector.select("image", unknown, WeChatImageProfile.CANDIDATES,
                p -> !p.label.endsWith("/3220"), null).kind);
        assertEquals(EXPERIMENTAL, selector.select("recall", unknown, WeChatRecallEvents.Profile.CANDIDATES,
                p -> !p.label.endsWith("/3220"), null).kind);
    }
}
