package io.github.imnotify.adapter.qq;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class QQProfileTest {
	@Test public void exactBuildMatchOnly() {
		assertNotNull(QQMediaProfile.forVersion("9.2.70", 13350L));
		assertNull(QQMediaProfile.forVersion("9.2.70", 13351L));
		assertNull(QQMediaProfile.forVersion("9.2.71", 13350L));
		assertEquals(2, QQMediaProfile.PIC_ELEMENT_TYPE);
		assertEquals(720, QQMediaProfile.IMAGE_THUMB_SIZE_BIG);
		assertEquals(2, QQMediaProfile.IMAGE_DOWNLOAD_TYPE_THUMB);
	}

	@Test public void imageMessageIdentityPrefixIsParsed() {
		assertEquals(Long.valueOf(42L), QQConversationExtractor.parseQqMessageId("qqmsg|42"));
		assertNull(QQConversationExtractor.parseQqMessageId("other|42"));
	}

	@Test public void enhancementRegistryOnlyMatchesExactBuildAndKnownIds() {
		assertTrue(QQVersionRegistry.supportsEnhance("9.2.70", 13350L,
				QQEnhanceProfile.ID_HIDE_QQ_SHOW));
		assertTrue(QQVersionRegistry.supportsEnhance("9.2.70", 13350L,
				QQEnhanceProfile.ID_BLOCK_AI_EGG_ANIMATION));
		assertTrue(QQVersionRegistry.supportsEnhance("9.2.70", 13350L,
				QQEnhanceProfile.ID_DISABLE_RIGHT_DRAWER));
		assertTrue(QQVersionRegistry.supportsEnhance("9.2.70", 13350L,
				QQEnhanceProfile.ID_SLIM_SIDEBAR));
		assertTrue(QQVersionRegistry.supportsEnhance("9.2.70", 13350L,
				QQEnhanceProfile.ID_DISABLE_HOT_UPDATE));
		assertTrue(QQVersionRegistry.supportsEnhance("9.2.70", 13350L,
				QQEnhanceProfile.ID_SKIP_QR_LOGIN_WAIT));
		assertTrue(QQVersionRegistry.supportsEnhance("9.2.70", 13350L,
				QQEnhanceProfile.ID_REMOVE_QR_LOGIN_CHECK));
		assertTrue(QQVersionRegistry.supportsEnhance("9.2.70", 13350L,
				QQEnhanceProfile.ID_AUTO_ORIGINAL));
		assertTrue(QQVersionRegistry.supportsEnhance("9.2.70", 13350L,
				QQEnhanceProfile.ID_DOWNLOAD_REDIRECT));
		assertTrue(QQVersionRegistry.supportsEnhance("9.2.70", 13350L,
				QQEnhanceProfile.ID_CHAT_VOICE_TO_TEXT));
		assertTrue(QQVersionRegistry.supportsEnhance("9.2.70", 13350L,
				QQEnhanceProfile.ID_PLUS_MENU));
		assertTrue(QQVersionRegistry.supportsEnhance("9.2.70", 13350L,
				QQEnhanceProfile.ID_MULTI_SELECT_RECALL));
		assertTrue(QQVersionRegistry.supportsEnhance("9.2.70", 13350L,
				QQEnhanceProfile.ID_ANTI_REVOKE));
		assertTrue(QQVersionRegistry.supportsEnhance("9.2.70", 13350L,
				QQEnhanceProfile.ID_FLASH_PIC));
		assertTrue(QQVersionRegistry.supportsEnhance("9.2.70", 13350L,
				QQEnhanceProfile.ID_DISABLE_CRASH_REPORT));
		assertFalse(QQVersionRegistry.supportsEnhance("9.2.70", 13351L,
				QQEnhanceProfile.ID_HIDE_QQ_SHOW));
		assertFalse(QQVersionRegistry.supportsEnhance("9.2.71", 13350L,
				QQEnhanceProfile.ID_HIDE_QQ_SHOW));
		assertFalse(QQVersionRegistry.supportsEnhance("9.2.70", 13350L, "unknown_id"));
		assertFalse(QQVersionRegistry.supportsEnhance(null, 13350L,
				QQEnhanceProfile.ID_HIDE_QQ_SHOW));
	}
}
