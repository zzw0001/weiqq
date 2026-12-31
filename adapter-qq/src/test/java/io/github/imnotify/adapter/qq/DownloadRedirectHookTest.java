package io.github.imnotify.adapter.qq;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class DownloadRedirectHookTest {
	private static final String PREFIX =
			"/storage/emulated/0/Android/data/com.tencent.mobileqq/Tencent/QQfile_recv";

	@Test public void mapsPathsInsideDefaultReceiveDirectory() {
		assertEquals("abc/photo.jpg", DownloadRedirectHook.relativeForRedirect(
				PREFIX + "/", PREFIX + "/abc/photo.jpg"));
		assertEquals("photo.jpg", DownloadRedirectHook.relativeForRedirect(
				PREFIX, PREFIX + "\\photo.jpg"));
		assertEquals("", DownloadRedirectHook.relativeForRedirect(PREFIX, PREFIX));
	}

	@Test public void rejectsOutsidePathsAndTraversal() {
		assertNull(DownloadRedirectHook.relativeForRedirect(PREFIX,
				"/storage/emulated/0/Download/other.jpg"));
		assertNull(DownloadRedirectHook.relativeForRedirect(PREFIX,
				PREFIX + "_backup/other.jpg"));
		assertNull(DownloadRedirectHook.relativeForRedirect(PREFIX,
				PREFIX + "/../secret.txt"));
		assertNull(DownloadRedirectHook.relativeForRedirect(PREFIX, null));
		assertNull(DownloadRedirectHook.relativeForRedirect(null, PREFIX + "/a.jpg"));
	}
}
