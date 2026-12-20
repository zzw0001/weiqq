package io.github.imnotify.core.media;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;

import io.github.imnotify.core.model.ImageQuality;

public class ImagePolicyTest {
	@Test public void waitTimeoutDefaultsTo1500AndAcceptsValidRange() {
		assertEquals(1500, ImagePolicy.waitMillis(null));
		assertEquals(1500, ImagePolicy.waitMillis("not-a-number"));
		assertEquals(1500, ImagePolicy.waitMillis("99"));
		assertEquals(1500, ImagePolicy.waitMillis("30001"));
		assertEquals(100, ImagePolicy.waitMillis("100"));
		assertEquals(30000, ImagePolicy.waitMillis("30000"));
		assertEquals(2500, ImagePolicy.waitMillis(" 2500 "));
		assertTrue(ImagePolicy.isValidWaitMillis("1500"));
		assertFalse(ImagePolicy.isValidWaitMillis("50"));
	}

	@Test public void qualityTiersNeverExposeOriginal() {
		assertEquals(4, ImageQuality.values().length);
		assertEquals(ImageQuality.NORMAL_COMPRESSED, ImageQuality.fromLegacyRank(3));
		assertEquals(ImageQuality.NORMAL_COMPRESSED, ImageQuality.fromLegacyRank(99));
		for (ImageQuality quality : ImageQuality.values()) {
			assertFalse(quality.name().contains("ORIGINAL"));
		}
	}

	@Test public void normalCompressedImageIsRequestedOnlyWhenBestIsInsufficient() throws Exception {
		File small = Files.createTempFile("imnotify-thumb", ".jpg").toFile();
		File normal = Files.createTempFile("imnotify-normal", ".jpg").toFile();
		try {
			ImageCandidate thumbnail = new ImageCandidate(small.getAbsolutePath(), 10, 1, 300, 200, "image/jpeg",
					ImageQuality.THUMBNAIL);
			ImageCandidate compressed = new ImageCandidate(normal.getAbsolutePath(), 10, 1, 1600, 1200, "image/jpeg",
					ImageQuality.NORMAL_COMPRESSED);
			assertTrue(ImagePolicy.shouldRequestNormalCompressed(thumbnail, 1024, 768));
			assertTrue(ImagePolicy.shouldRequestNormalCompressed(null, 1024, 768));
			assertFalse(ImagePolicy.shouldRequestNormalCompressed(compressed, 1024, 768));

			ImageCandidate best = ImagePolicy.selectBest(Arrays.asList(thumbnail, compressed), 1024, 768);
			assertNotNull(best);
			assertEquals(compressed, best);
			assertEquals(ImageQuality.NORMAL_COMPRESSED, best.quality);
			assertNull(ImagePolicy.selectBest(Collections.emptyList(), 1024, 768));
		} finally {
			// Files are empty; read-only tests never need real image bytes.
			small.delete();
			normal.delete();
		}
	}

	@Test public void oversizedTargetStillPrefersCompressedImageWithHigherQuality() throws Exception {
		File small = Files.createTempFile("imnotify-thumb", ".jpg").toFile();
		File normal = Files.createTempFile("imnotify-normal", ".jpg").toFile();
		try {
			ImageCandidate thumbnail = new ImageCandidate(small.getAbsolutePath(), 10, 1, 600, 400, "image/jpeg",
					ImageQuality.HD_THUMBNAIL);
			ImageCandidate compressed = new ImageCandidate(normal.getAbsolutePath(), 10, 1, 600, 400, "image/jpeg",
					ImageQuality.NORMAL_COMPRESSED);
			assertTrue(ImagePolicy.isBetter(compressed, thumbnail, 2000, 2000));
			assertFalse(ImagePolicy.isBetter(thumbnail, compressed, 2000, 2000));
		} finally {
			small.delete();
			normal.delete();
		}
	}

	@Test public void decodeSizingRespectsPixelBudgetAndSample() {
		ImagePolicy.Size size = ImagePolicy.decodeSize(6000, 4000);
		assertTrue((long) size.width * size.height <= 4_000_000L);
		assertTrue(size.width <= 1200);
		ImagePolicy.Size tiny = ImagePolicy.fitInside(10, 10, 100, 100, 1000);
		assertEquals(10, tiny.width);
		assertEquals(10, tiny.height);
		assertEquals(2, ImagePolicy.sampleSize(400, 400, 200, 200));
		assertEquals(4, ImagePolicy.sampleSize(800, 800, 200, 200));
		assertEquals(1, ImagePolicy.sampleSize(100, 100, 100, 100));
	}

	@Test public void waitingStopsWhenNormalCompressedCoversTargetOrDeadlinePasses() {
		// A thumbnail that already covers the target still waits for the normal compressed tier.
		assertTrue(ImagePolicy.shouldWaitForQuality(null, 0, 512, 512, 0, false, 1500));
		assertFalse(ImagePolicy.shouldWaitForQuality(null, 3, 512, 512, 10, true, 1500));
		assertFalse(ImagePolicy.shouldWaitForQuality(null, 0, 512, 512, 1500, false, 1500));
	}
}
