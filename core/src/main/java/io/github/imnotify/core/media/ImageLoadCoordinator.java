package io.github.imnotify.core.media;

import android.os.SystemClock;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Adapter-independent image loading with a strict deadline. Flow:
 * 1. scan local candidates immediately;
 * 2. if the best one is not a normal compressed image covering the target, ask the provider
 *    for the normal compressed image inside the remaining wait window;
 * 3. on timeout return the best available candidate, or null so the original notification stays.
 */
public final class ImageLoadCoordinator {
	public interface Callback {
		/** Invoked at most once, on a worker thread. {@code bitmap} is null when nothing is usable. */
		void onLoaded(long requestToken, @Nullable BitmapResult result);
	}

	public static final class BitmapResult {
		public final android.graphics.Bitmap bitmap;
		public final ImageCandidate candidate;
		BitmapResult(android.graphics.Bitmap bitmap, ImageCandidate candidate) {
			this.bitmap = bitmap;
			this.candidate = candidate;
		}
	}

	private final ImagePreviewProvider provider;
	private final ExecutorService worker;
	private final AtomicLong tokens = new AtomicLong();
	private final Set<Long> cancelled = Collections.newSetFromMap(new ConcurrentHashMap<>());
	private final Set<Long> active = Collections.newSetFromMap(new ConcurrentHashMap<>());

	public ImageLoadCoordinator(@NonNull ImagePreviewProvider provider) {
		this.provider = provider;
		this.worker = Executors.newSingleThreadExecutor(runnable -> {
			Thread thread = new Thread(runnable, "imnotify-image");
			thread.setDaemon(true);
			return thread;
		});
	}

	/**
	 * @param waitMillis configured timeout (clamped by caller through ImagePolicy); default 1500.
	 * @return request token for {@link #cancel(long)}.
	 */
	public long request(@NonNull ImageRequest request, int targetWidth, int targetHeight,
			int waitMillis, @NonNull Callback callback) {
		long token = tokens.incrementAndGet();
		long started = SystemClock.elapsedRealtime();
		long wait = Math.max(0, waitMillis);
		long deadline = started + wait;
		active.add(token);
		try {
			worker.execute(() -> load(token, request, targetWidth, targetHeight, deadline, callback));
		} catch (RejectedExecutionException rejected) {
			active.remove(token);
			notifySafely(callback, token, null);
		}
		return token;
	}

	public void cancel(long token) {
		if (token <= 0) return;
		cancelled.add(token);
		active.remove(token);
		while (cancelled.size() > 256) cancelled.remove(cancelled.iterator().next());
	}

	public boolean isActive(long token) {
		return active.contains(token) && !cancelled.contains(token);
	}

	private void load(long token, ImageRequest request, int targetWidth, int targetHeight,
			long deadline, Callback callback) {
		try {
			if (isCancelled(token)) return;
			List<ImageCandidate> initial = safeCandidates(request);
			ImageCandidate best = ImagePolicy.selectBest(initial, targetWidth, targetHeight);
			boolean normalFetchComplete = false;
			if (provider.isEnabled() && ImagePolicy.shouldRequestNormalCompressed(best, targetWidth, targetHeight)) {
				long remaining = deadline - SystemClock.elapsedRealtime();
				if (remaining > 0) {
					ImageCandidate normal = null;
					try {
						normal = provider.fetchNormalCompressed(request, remaining);
					} catch (Throwable ignored) {
						// Provider failures only degrade to the locally available best candidate.
					}
					normalFetchComplete = true;
					if (isCancelled(token)) return;
					if (normal != null && normal.quality == io.github.imnotify.core.model.ImageQuality.NORMAL_COMPRESSED
							&& normal.isReadableFile()
							&& (best == null || ImagePolicy.isBetter(normal, best, targetWidth, targetHeight))) {
						best = normal;
					}
					// The fetch may have materialized new local files; rescan under the same deadline.
					List<ImageCandidate> refreshed = safeCandidates(request);
					best = mergeBest(best, ImagePolicy.selectBest(refreshed, targetWidth, targetHeight), targetWidth, targetHeight);
				}
			}
			if (isCancelled(token)) return;
			// A candidate that is still not the normal tier is the best-effort fallback once the deadline passed.
			if (best == null) {
				notifySafely(callback, token, null);
				return;
			}
			ImageDecoder.Result decoded = ImageDecoder.decode(best);
			if (decoded == null) {
				// Try the next readable candidate only if it is at least as good as the failed one.
				notifySafely(callback, token, null);
				return;
			}
			if (isCancelled(token)) {
				decoded.bitmap.recycle();
				return;
			}
			notifySafely(callback, token, new BitmapResult(decoded.bitmap, decoded.candidate));
		} catch (Throwable failure) {
			if (!isCancelled(token)) notifySafely(callback, token, null);
		} finally {
			active.remove(token);
		}
	}

	private static ImageCandidate mergeBest(@Nullable ImageCandidate a, @Nullable ImageCandidate b,
			int targetWidth, int targetHeight) {
		if (a == null) return b;
		if (b == null) return a;
		return ImagePolicy.isBetter(b, a, targetWidth, targetHeight) ? b : a;
	}

	private List<ImageCandidate> safeCandidates(ImageRequest request) {
		try {
			List<ImageCandidate> candidates = provider.candidates(request);
			return candidates == null ? Collections.emptyList() : candidates;
		} catch (Throwable failure) {
			return Collections.emptyList();
		}
	}

	private boolean isCancelled(long token) {
		return cancelled.contains(token);
	}

	private void notifySafely(Callback callback, long token, @Nullable BitmapResult result) {
		if (isCancelled(token) || !active.remove(token)) return;
		try {
			callback.onLoaded(token, result);
		} catch (RuntimeException ignored) {}
	}

	public void shutdown() {
		worker.shutdownNow();
		active.clear();
		cancelled.clear();
	}

	/** Exposed for tests that need deterministic waits. */
	static boolean await(Future<?> future, long millis) {
		try {
			future.get(millis, TimeUnit.MILLISECONDS);
			return true;
		} catch (Exception failure) {
			return false;
		}
	}

}
