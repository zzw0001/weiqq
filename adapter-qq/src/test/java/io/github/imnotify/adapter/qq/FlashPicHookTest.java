package io.github.imnotify.adapter.qq;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class FlashPicHookTest {
	@Test public void clearsOnlyTheFlashPictureBit() {
		assertEquals(2, FlashPicHook.clearFlashBit(8194));
		assertEquals(0, FlashPicHook.clearFlashBit(8192));
		assertEquals(4096, FlashPicHook.clearFlashBit(4096));
		assertEquals(16384, FlashPicHook.clearFlashBit(16384));
	}
}
