package io.github.imnotify.core.media;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.List;

/**
 * Adapter-owned picture source. The shared layer only asks for local candidates and, when
 * thumbnails are not good enough, one normal compressed image. Original images are never requested.
 */
public interface ImagePreviewProvider {
	/** Whether image previews are enabled in the current configuration snapshot. */
	boolean isEnabled();

	/**
	 * Quick, non-blocking scan of currently available local candidates for this request.
	 * Must not perform network or host download work.
	 */
	@NonNull List<ImageCandidate> candidates(@NonNull ImageRequest request);

	/**
	 * Requests the host's normal compressed image (never the original) and waits up to
	 * {@code timeoutMillis}. Returns null when unavailable, unsupported, or timed out.
	 * Implementations must return only candidates with {@code ImageQuality.NORMAL_COMPRESSED}.
	 */
	@Nullable ImageCandidate fetchNormalCompressed(@NonNull ImageRequest request, long timeoutMillis);
}
