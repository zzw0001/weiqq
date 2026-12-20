package io.github.imnotify.adapter.qq;

import android.graphics.BitmapFactory;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import io.github.imnotify.core.adapter.AdapterContext;
import io.github.imnotify.core.config.ModuleSettings;
import io.github.imnotify.core.media.ImageCandidate;
import io.github.imnotify.core.media.ImagePolicy;
import io.github.imnotify.core.media.ImagePreviewProvider;
import io.github.imnotify.core.media.ImageRequest;
import io.github.imnotify.core.model.ImageQuality;
import io.github.imnotify.core.model.ImageRef;

/**
 * QQ image source placeholder. Phase 1 only understands local paths that an adapter
 * normalizer explicitly puts into the standardized ImageRef; it never touches QQ private
 * storage or databases.
 *
 * TODO(QQ): implement normal compressed image lookup after confirming:
 *  - QQ message -> local thumbnail / normal compressed file path producer
 *  - QQ normal image download API (must never request the original image)
 */
final class QQImagePreviewProvider implements ImagePreviewProvider {
	private final AdapterContext adapterContext;

	QQImagePreviewProvider(@NonNull AdapterContext adapterContext) {
		this.adapterContext = adapterContext;
	}

	@Override public boolean isEnabled() {
		return ModuleSettings.readBoolean(adapterContext.preferences, ModuleSettings.KEY_QQ_IMAGE_PREVIEW);
	}

	@Override @NonNull
	public List<ImageCandidate> candidates(@NonNull ImageRequest request) {
		ImageRef image = request.image();
		List<ImageCandidate> result = new ArrayList<>(2);
		add(result, image.thumbnailPath(), ImageQuality.THUMBNAIL);
		add(result, image.localPath(), image.availableQuality() == ImageQuality.UNKNOWN
				? ImageQuality.HD_THUMBNAIL : image.availableQuality());
		return result.isEmpty() ? Collections.emptyList() : result;
	}

	@Override @Nullable
	public ImageCandidate fetchNormalCompressed(@NonNull ImageRequest request, long timeoutMillis) {
		// TODO(QQ): requires a version-registered, signature-validated QQ media source.
		// No class names are guessed here and the original image is never requested.
		return null;
	}

	private static void add(List<ImageCandidate> out, @Nullable String path, ImageQuality quality) {
		if (path == null || path.isEmpty()) return;
		File file = new File(path);
		if (!file.isAbsolute() || !file.isFile() || !file.canRead()) return;
		long size = file.length();
		if (size <= 0 || size > ImagePolicy.MAX_SOURCE_BYTES) return;
		BitmapFactory.Options options = new BitmapFactory.Options();
		options.inJustDecodeBounds = true;
		try { BitmapFactory.decodeFile(path, options); } catch (RuntimeException failure) { return; }
		if (options.outWidth <= 0 || options.outHeight <= 0) return;
		out.add(new ImageCandidate(path, size, file.lastModified(), options.outWidth, options.outHeight,
				options.outMimeType, quality));
	}
}
