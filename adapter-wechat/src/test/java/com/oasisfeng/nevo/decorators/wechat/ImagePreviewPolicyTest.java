package com.oasisfeng.nevo.decorators.wechat;

import org.junit.Test;

import static org.junit.Assert.*;

public class ImagePreviewPolicyTest {
	@Test public void displaySizedThumbnailStillRequestsNormalImage() {
		assertTrue(ImagePreviewPolicy.coversTarget(1920, 1080, 1080, 608));
		assertTrue(ImagePreviewPolicy.shouldRequestNormalImage(1920, 1080,
				ImagePreviewPolicy.QUALITY_THUMBNAIL, 1080, 608));
		assertTrue(ImagePreviewPolicy.shouldRequestNormalImage(1080, 608,
				ImagePreviewPolicy.QUALITY_THUMBNAIL, 1080, 608));
		assertTrue(ImagePreviewPolicy.shouldRequestNormalImage(1920, 1080,
				ImagePreviewPolicy.QUALITY_UNKNOWN, 1080, 608));
	}

	@Test public void displaySizedHdThumbnailStillRequestsAndWaitsForNormalImage() {
		assertTrue(ImagePreviewPolicy.shouldRequestNormalImage(1280, 720,
				ImagePreviewPolicy.QUALITY_HD_THUMBNAIL, 1080, 608));
		assertTrue(ImagePreviewPolicy.shouldWaitForQuality(1280, 720, ImagePreviewPolicy.QUALITY_HD_THUMBNAIL,
				1080, 608, 100, true, 1500));
		assertTrue(ImagePreviewPolicy.isBetter(1280, 720, ImagePreviewPolicy.QUALITY_HD,
				1280, 720, ImagePreviewPolicy.QUALITY_HD_THUMBNAIL, 1080, 608));
	}

	@Test public void normalImageRequestRetainsExistingHdAndMissingCandidatePolicy() {
		assertFalse(ImagePreviewPolicy.shouldRequestNormalImage(1920, 1080,
				ImagePreviewPolicy.QUALITY_HD, 1080, 608));
		assertTrue(ImagePreviewPolicy.shouldRequestNormalImage(320, 180,
				ImagePreviewPolicy.QUALITY_HD, 1080, 608));
		assertTrue(ImagePreviewPolicy.shouldRequestNormalImage(320, 180,
				ImagePreviewPolicy.QUALITY_THUMBNAIL, 1080, 608));
		assertTrue(ImagePreviewPolicy.shouldRequestNormalImage(0, 0,
				ImagePreviewPolicy.QUALITY_UNKNOWN, 1080, 608));
	}

	@Test public void customWaitParsesMillisecondsAndKeepsTheDefault() {
		assertEquals(1500, ImagePreviewPolicy.waitMillis(null));
		assertEquals(5000, ImagePreviewPolicy.waitMillis("5000"));
		assertEquals(100, ImagePreviewPolicy.waitMillis("100"));
		assertEquals(30000, ImagePreviewPolicy.waitMillis("30000"));
		assertEquals(2500, ImagePreviewPolicy.waitMillis(" 2500 "));
	}

	@Test public void invalidWaitUsesTheSafeDefault() {
		for (String value : new String[]{null, "", "garbage", "1.5", "0", "-1", "99", "30001", "99999999999999"}) {
			assertFalse(ImagePreviewPolicy.isValidWaitMillis(value));
			assertEquals(1500, ImagePreviewPolicy.waitMillis(value));
		}
		assertTrue(ImagePreviewPolicy.isValidWaitMillis("5000"));
	}

	@Test public void qualityWaitHonorsBothLongerAndShorterDeadlines() {
		assertTrue(ImagePreviewPolicy.shouldWaitForQuality(384, 216, ImagePreviewPolicy.QUALITY_THUMBNAIL,
				1080, 608, 4999, false, 5000));
		assertFalse(ImagePreviewPolicy.shouldWaitForQuality(384, 216, ImagePreviewPolicy.QUALITY_THUMBNAIL,
				1080, 608, 5000, false, 5000));
		assertFalse(ImagePreviewPolicy.shouldWaitForQuality(384, 216, ImagePreviewPolicy.QUALITY_THUMBNAIL,
				1080, 608, 500, false, 500));
		assertFalse(ImagePreviewPolicy.shouldWaitForQuality(277, 513, ImagePreviewPolicy.QUALITY_HD,
				1239, 846, 400, true, 5000));
	}

	@Test public void maximumWaitFallsBackWhileTheThumbnailIdentityIsStillValid() {
		ImageEventIndex index = new ImageEventIndex();
		index.put("synthetic-chat", 1, 0, 10000, java.util.Collections.singletonList("synthetic-thumb"), 1000);
		long started = 2000;
		long deadline = ImagePreviewPolicy.deadline(started, 30000, 1000);
		assertNotNull(index.select("synthetic-chat", 0, 10000, started, deadline));
		assertFalse(ImagePreviewPolicy.shouldWaitForQuality(384, 216, ImagePreviewPolicy.QUALITY_THUMBNAIL,
				1080, 608, deadline - started, false, deadline - started));
		assertNull(index.select("synthetic-chat", 0, 10000, started, 32000));
	}

	@Test public void identityLimitNeverExtendsTheConfiguredWait() {
		assertEquals(3500, ImagePreviewPolicy.deadline(2000, 1500, 1000));
		assertTrue(ImagePreviewPolicy.deadline(30900, 30000, 1000) <= 30900);
	}

	@Test public void higherResolutionWinsRegardlessOfOrder() {
		assertTrue(ImagePreviewPolicy.isBetter(1280, 720, ImagePreviewPolicy.QUALITY_THUMBNAIL,
				384, 216, ImagePreviewPolicy.QUALITY_THUMBNAIL, 1080, 608));
		assertFalse(ImagePreviewPolicy.isBetter(384, 216, ImagePreviewPolicy.QUALITY_THUMBNAIL,
				1280, 720, ImagePreviewPolicy.QUALITY_THUMBNAIL, 1080, 608));
		assertTrue(ImagePreviewPolicy.isBetter(800, 200, ImagePreviewPolicy.QUALITY_THUMBNAIL,
				384, 384, ImagePreviewPolicy.QUALITY_THUMBNAIL, 1080, 608));
	}

	@Test public void hdWinsWhenBothCandidatesCoverTheDisplay() {
		assertTrue(ImagePreviewPolicy.isBetter(1280, 720, ImagePreviewPolicy.QUALITY_HD,
				1920, 1080, ImagePreviewPolicy.QUALITY_THUMBNAIL, 1080, 608));
		assertFalse(ImagePreviewPolicy.isBetter(640, 360, ImagePreviewPolicy.QUALITY_HD,
				1920, 1080, ImagePreviewPolicy.QUALITY_THUMBNAIL, 1080, 608));
	}

	@Test public void waitsForUndersizedCandidateThenFallsBackAtDeadline() {
		assertTrue(ImagePreviewPolicy.shouldWaitForQuality(384, 216, ImagePreviewPolicy.QUALITY_THUMBNAIL,
				1080, 608, 1499, false, ImagePreviewPolicy.DEFAULT_WAIT_MS));
		assertFalse(ImagePreviewPolicy.shouldWaitForQuality(384, 216, ImagePreviewPolicy.QUALITY_THUMBNAIL,
				1080, 608, 1500, false, ImagePreviewPolicy.DEFAULT_WAIT_MS));
		assertFalse(ImagePreviewPolicy.shouldWaitForQuality(1280, 720, ImagePreviewPolicy.QUALITY_HD,
				1080, 608, 0, false, ImagePreviewPolicy.DEFAULT_WAIT_MS));
		assertTrue(ImagePreviewPolicy.shouldWaitForQuality(1920, 1080, ImagePreviewPolicy.QUALITY_THUMBNAIL,
				1080, 608, 100, false, ImagePreviewPolicy.DEFAULT_WAIT_MS));
	}

	@Test public void completedLargeDownloadPublishesLastAvailableHdCandidate() {
		assertFalse(ImagePreviewPolicy.shouldWaitForQuality(277, 513, ImagePreviewPolicy.QUALITY_HD,
				1239, 846, 400, true, ImagePreviewPolicy.DEFAULT_WAIT_MS));
		assertTrue(ImagePreviewPolicy.shouldWaitForQuality(277, 513, ImagePreviewPolicy.QUALITY_THUMBNAIL,
				1239, 846, 400, true, ImagePreviewPolicy.DEFAULT_WAIT_MS));
	}

	@Test public void fitNeverUpscalesAndStaysWithinPixelBudget() {
		ImagePreviewPolicy.Size small = ImagePreviewPolicy.fitInside(320, 240, 1080, 608, ImagePreviewPolicy.MAX_PIXELS);
		assertEquals(320, small.width);
		assertEquals(240, small.height);

		ImagePreviewPolicy.Size large = ImagePreviewPolicy.fitInside(4000, 3000, 1080, 608, ImagePreviewPolicy.MAX_PIXELS);
		assertEquals(810, large.width);
		assertEquals(608, large.height);
		assertTrue((long) large.width * large.height <= ImagePreviewPolicy.MAX_PIXELS);

		ImagePreviewPolicy.Size square = ImagePreviewPolicy.fitInside(4000, 4000, 2000, 2000, ImagePreviewPolicy.MAX_PIXELS);
		assertTrue((long) square.width * square.height <= ImagePreviewPolicy.MAX_PIXELS);
		assertEquals(square.width, square.height);
	}

	@Test public void samplingKeepsDecodeLargeEnoughForFinalScale() {
		assertEquals(4, ImagePreviewPolicy.sampleSize(4000, 3000, 810, 608));
		assertEquals(1, ImagePreviewPolicy.sampleSize(1280, 720, 1080, 608));
		assertEquals(1, ImagePreviewPolicy.sampleSize(320, 240, 320, 240));
	}

	@Test public void decodeRetainsDetailBeyondTheDisplayBox() {
		ImagePreviewPolicy.Size photo = ImagePreviewPolicy.decodeSize(4000, 3000);
		assertEquals(1200, photo.width);
		assertEquals(900, photo.height);
		ImagePreviewPolicy.Size square = ImagePreviewPolicy.decodeSize(3000, 3000);
		assertEquals(1200, square.width);
		assertEquals(1200, square.height);
		ImagePreviewPolicy.Size tall = ImagePreviewPolicy.decodeSize(1080, 6000);
		assertEquals(848, tall.width);
		assertEquals(4714, tall.height);
		assertTrue((long) tall.width * tall.height <= ImagePreviewPolicy.MAX_PIXELS);
	}

	@Test public void decodeLimitsWidthRatherThanTheLongestEdgeAndNeverUpscales() {
		ImagePreviewPolicy.Size tall = ImagePreviewPolicy.decodeSize(600, 5000);
		assertEquals(600, tall.width);
		assertEquals(5000, tall.height);
		ImagePreviewPolicy.Size small = ImagePreviewPolicy.decodeSize(320, 240);
		assertEquals(320, small.width);
		assertEquals(240, small.height);
		ImagePreviewPolicy.Size wide = ImagePreviewPolicy.decodeSize(6000, 600);
		assertEquals(1200, wide.width);
		assertEquals(120, wide.height);
	}

	@Test public void decodeBudgetHandlesExtremeDimensionsWithoutOverflow() {
		for (int[] bounds : new int[][]{{Integer.MAX_VALUE, Integer.MAX_VALUE}, {1, Integer.MAX_VALUE},
				{Integer.MAX_VALUE, 1}, {1200, 3334}, {1200, 3333}}) {
			ImagePreviewPolicy.Size size = ImagePreviewPolicy.decodeSize(bounds[0], bounds[1]);
			assertTrue(size.width >= 1 && size.width <= ImagePreviewPolicy.MAX_DECODE_WIDTH);
			assertTrue(size.height >= 1);
			assertTrue((long) size.width * size.height <= ImagePreviewPolicy.MAX_PIXELS);
		}
	}
}
