package io.github.imnotify.core.media;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.List;

import io.github.imnotify.core.model.ImageQuality;

/**
 * Pure timeout, sizing and candidate-selection policy shared by every adapter. Ported from
 * the upstream ImagePreviewPolicy with the same 100..30000ms bounds and 1500ms default.
 */
public final class ImagePolicy {
	public static final int DEFAULT_WAIT_MS = 1500;
	public static final int MIN_WAIT_MS = 100;
	public static final int MAX_WAIT_MS = 30000;
	static final int MAX_PIXELS = 4_000_000;
	static final int MAX_DECODE_WIDTH = 1200;
	public static final long MAX_SOURCE_BYTES = 20L * 1024 * 1024;

	private ImagePolicy() {}

	public static int waitMillis(@Nullable String stored) {
		int parsed = parseWaitMillis(stored);
		return parsed >= 0 ? parsed : DEFAULT_WAIT_MS;
	}

	public static boolean isValidWaitMillis(@Nullable String stored) {
		return parseWaitMillis(stored) >= 0;
	}

	private static int parseWaitMillis(String stored) {
		if (stored == null) return -1;
		try {
			int value = Integer.parseInt(stored.trim());
			return value >= MIN_WAIT_MS && value <= MAX_WAIT_MS ? value : -1;
		} catch (NumberFormatException invalid) {
			return -1;
		}
	}

	/** Picks the best currently known candidate for the display target. Never returns an original. */
	@Nullable
	public static ImageCandidate selectBest(@NonNull List<ImageCandidate> candidates,
			int targetWidth, int targetHeight) {
		ImageCandidate best = null;
		for (ImageCandidate candidate : candidates) {
			if (candidate == null || !candidate.isReadableFile()) continue;
			if (best == null || isBetter(candidate, best, targetWidth, targetHeight)) best = candidate;
		}
		return best;
	}

	/**
	 * True when the candidate is below the normal-compressed tier or does not cover the
	 * display target, so a normal compressed image is worth requesting within the deadline.
	 */
	public static boolean shouldRequestNormalCompressed(@Nullable ImageCandidate best,
			int targetWidth, int targetHeight) {
		if (best == null) return true;
		return best.quality.rank < ImageQuality.NORMAL_COMPRESSED.rank
				|| !coversTarget(best.width, best.height, targetWidth, targetHeight);
	}

	/**
	 * The normal compressed image is already the best tier; if it covers the target, waiting
	 * longer cannot improve the result. Otherwise wait only while within the configured window.
	 */
	public static boolean shouldWaitForQuality(@Nullable ImageCandidate best, int sourceQualityRank,
			int targetWidth, int targetHeight, long elapsedMs, boolean normalFetchComplete, long waitMillis) {
		if (normalFetchComplete && sourceQualityRank >= ImageQuality.NORMAL_COMPRESSED.rank) return false;
		return elapsedMs < waitMillis && (best == null || best.quality.rank < ImageQuality.NORMAL_COMPRESSED.rank
				|| !coversTarget(best.width, best.height, targetWidth, targetHeight));
	}

	public static boolean isBetter(@NonNull ImageCandidate candidate, @NonNull ImageCandidate current,
			int targetWidth, int targetHeight) {
		if (candidate.width <= 0 || candidate.height <= 0) return false;
		if (current.width <= 0 || current.height <= 0) return true;
		boolean covers = coversTarget(candidate.width, candidate.height, targetWidth, targetHeight);
		boolean currentCovers = coversTarget(current.width, current.height, targetWidth, targetHeight);
		if (covers != currentCovers) return covers;
		if (covers && candidate.quality != current.quality) return candidate.quality.rank > current.quality.rank;
		double quality = quality(candidate.width, candidate.height, targetWidth, targetHeight);
		double currentQuality = quality(current.width, current.height, targetWidth, targetHeight);
		if (quality != currentQuality) return quality > currentQuality;
		if (candidate.quality != current.quality) return candidate.quality.rank > current.quality.rank;
		return (long) candidate.width * candidate.height > (long) current.width * current.height;
	}

	public static boolean coversTarget(int width, int height, int targetWidth, int targetHeight) {
		return quality(width, height, targetWidth, targetHeight) >= 1d;
	}

	/** Retains image detail independently of the notification's display height. */
	public static Size decodeSize(int width, int height) {
		return fitInside(width, height, MAX_DECODE_WIDTH, Integer.MAX_VALUE, MAX_PIXELS);
	}

	public static Size fitInside(int width, int height, int maxWidth, int maxHeight, int maxPixels) {
		if (width <= 0 || height <= 0 || maxWidth <= 0 || maxHeight <= 0 || maxPixels <= 0)
			throw new IllegalArgumentException("Invalid image bounds");
		double scale = Math.min(1d, Math.min((double) maxWidth / width, (double) maxHeight / height));
		double scaledPixels = (double) width * height * scale * scale;
		if (scaledPixels > maxPixels) scale *= Math.sqrt(maxPixels / scaledPixels);
		int outputWidth = Math.min(maxPixels, Math.max(1, (int) Math.floor(width * scale)));
		int outputHeight = Math.min(maxPixels / outputWidth, Math.max(1, (int) Math.floor(height * scale)));
		return new Size(outputWidth, outputHeight);
	}

	public static int sampleSize(int width, int height, int outputWidth, int outputHeight) {
		if (width <= 0 || height <= 0 || outputWidth <= 0 || outputHeight <= 0)
			throw new IllegalArgumentException("Invalid sample bounds");
		int sample = 1;
		while (sample <= Integer.MAX_VALUE / 2
				&& width / (sample * 2) >= outputWidth && height / (sample * 2) >= outputHeight) sample *= 2;
		return sample;
	}

	private static double quality(int width, int height, int targetWidth, int targetHeight) {
		if (width <= 0 || height <= 0 || targetWidth <= 0 || targetHeight <= 0) return 0d;
		return Math.max((double) width / targetWidth, (double) height / targetHeight);
	}

	public static final class Size {
		public final int width, height;
		public Size(int width, int height) { this.width = width; this.height = height; }
	}
}
