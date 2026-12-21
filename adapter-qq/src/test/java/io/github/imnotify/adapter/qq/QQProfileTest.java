package io.github.imnotify.adapter.qq;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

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
}
