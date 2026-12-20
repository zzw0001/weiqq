package io.github.imnotify.core.media;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.util.Objects;

import io.github.imnotify.core.model.ImageQuality;

/** A locally readable image candidate. Providers only return thumbnails or normal compressed files. */
public final class ImageCandidate {
	public final String path;
	public final long sizeBytes;
	public final long lastModified;
	public final int width;
	public final int height;
	@Nullable public final String mimeType;
	public final ImageQuality quality;

	public ImageCandidate(@NonNull String path, long sizeBytes, long lastModified, int width, int height,
			@Nullable String mimeType, @NonNull ImageQuality quality) {
		this.path = Objects.requireNonNull(path);
		this.sizeBytes = sizeBytes;
		this.lastModified = lastModified;
		this.width = width;
		this.height = height;
		this.mimeType = mimeType;
		this.quality = Objects.requireNonNull(quality);
	}

	public File file() {
		return new File(path);
	}

	public boolean isReadableFile() {
		File file = file();
		return file.isAbsolute() && file.isFile() && file.canRead()
				&& sizeBytes > 0 && sizeBytes <= ImagePolicy.MAX_SOURCE_BYTES;
	}
}
