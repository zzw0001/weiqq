package io.github.imnotify.adapter.qq;

import android.app.KeyguardManager;
import android.content.Context;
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
 * QQ image source. Local candidates come from ImageRef paths and the resolved PicElement's
 * non-original thumb paths. The normal compressed lookup asks QQ's kernel for the BIG_THUMB
 * (thumbSize 720, downloadType 2) tier only; original images are never requested.
 */
final class QQImagePreviewProvider implements ImagePreviewProvider {
	private final AdapterContext adapterContext;
	@Nullable private final Context appContext;
	@Nullable private final QQImageDownloader downloader;

	QQImagePreviewProvider(@NonNull AdapterContext adapterContext) {
		this(adapterContext, null, null, null);
	}

	QQImagePreviewProvider(@NonNull AdapterContext adapterContext, @Nullable Context appContext,
			@Nullable QQKernelBridge bridge, @Nullable QQMediaProfile profile) {
		this.adapterContext = adapterContext;
		this.appContext = appContext;
		this.downloader = appContext != null && bridge != null && profile != null
				? new QQImageDownloader(appContext, bridge, profile) : null;
	}

	@Override public boolean isEnabled() {
		return ModuleSettings.readBoolean(adapterContext.preferences, ModuleSettings.KEY_QQ_IMAGE_PREVIEW);
	}

	@Override @NonNull
	public List<ImageCandidate> candidates(@NonNull ImageRequest request) {
		if (isKeyguardLocked()) return Collections.emptyList();
		final ImageRef image = request.image();
		final List<ImageCandidate> result = new ArrayList<>(4);
		add(result, image.thumbnailPath(), ImageQuality.THUMBNAIL);
		add(result, image.localPath(), image.availableQuality() == ImageQuality.UNKNOWN
				? ImageQuality.HD_THUMBNAIL : image.availableQuality());
		if (downloader != null) {
			for (ImageCandidate candidate : downloader.cachedCandidates(request)) addUnique(result, candidate);
		}
		return result.isEmpty() ? Collections.emptyList() : result;
	}

	@Override @Nullable
	public ImageCandidate fetchNormalCompressed(@NonNull ImageRequest request, long timeoutMillis) {
		if (!isEnabled() || timeoutMillis <= 0 || downloader == null || isKeyguardLocked()) return null;
		try {
			return downloader.fetchNormalCompressed(request, timeoutMillis);
		} catch (Throwable failure) {
			return null;
		}
	}

	private boolean isKeyguardLocked() {
		if (appContext == null) return false;
		try {
			final KeyguardManager manager = (KeyguardManager) appContext.getSystemService(Context.KEYGUARD_SERVICE);
			return manager != null && manager.isKeyguardLocked();
		} catch (Throwable ignored) {
			return false;
		}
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
		addUnique(out, new ImageCandidate(path, size, file.lastModified(), options.outWidth, options.outHeight,
				options.outMimeType, quality));
	}

	private static void addUnique(List<ImageCandidate> out, ImageCandidate candidate) {
		for (ImageCandidate existing : out) if (existing.path.equals(candidate.path)) return;
		out.add(candidate);
	}
}
