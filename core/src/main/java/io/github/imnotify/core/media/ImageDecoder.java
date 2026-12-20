package io.github.imnotify.core.media;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import androidx.annotation.Nullable;

import java.io.File;

/** Sampled decode with the upstream pixel budget. Returns null on any failure. */
public final class ImageDecoder {
	private ImageDecoder() {}

	@Nullable
	public static Result decode(ImageCandidate candidate) {
		if (candidate == null) return null;
		try {
			File file = candidate.file();
			if (!file.isAbsolute() || !file.isFile() || !file.canRead()) return null;
			long length = file.length();
			if (length <= 0 || length > ImagePolicy.MAX_SOURCE_BYTES) return null;
			long modified = file.lastModified();
			BitmapFactory.Options bounds = new BitmapFactory.Options();
			bounds.inJustDecodeBounds = true;
			BitmapFactory.decodeFile(candidate.path, bounds);
			if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
			ImagePolicy.Size planned = ImagePolicy.decodeSize(bounds.outWidth, bounds.outHeight);
			int sample = ImagePolicy.sampleSize(bounds.outWidth, bounds.outHeight, planned.width, planned.height);
			BitmapFactory.Options options = new BitmapFactory.Options();
			options.inSampleSize = sample;
			options.inPreferredConfig = Bitmap.Config.ARGB_8888;
			Bitmap bitmap = BitmapFactory.decodeFile(candidate.path, options);
			if (bitmap == null) return null;
			// File must not have changed while decoding.
			if (file.length() != length || file.lastModified() != modified) {
				bitmap.recycle();
				return null;
			}
			return new Result(bitmap, candidate);
		} catch (OutOfMemoryError | RuntimeException failure) {
			return null;
		}
	}

	public static final class Result {
		public final Bitmap bitmap;
		public final ImageCandidate candidate;
		Result(Bitmap bitmap, ImageCandidate candidate) {
			this.bitmap = bitmap;
			this.candidate = candidate;
		}
	}
}
