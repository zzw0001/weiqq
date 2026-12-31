package io.github.imnotify.adapter.qq;

import android.app.KeyguardManager;
import android.content.Context;
import android.graphics.BitmapFactory;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.imnotify.core.media.ImageCandidate;
import io.github.imnotify.core.media.ImagePolicy;
import io.github.imnotify.core.media.ImageRequest;
import io.github.imnotify.core.model.ImageQuality;

/**
 * QQ 9.2.70 image resolver. It reads the message's PicElement through the version-profiled kernel
 * bridge, scans only non-original local thumb paths and, when needed, asks QQ for its non-original
 * BIG_THUMB tier (downloadType 2, thumbSize 720). Original fields and PIC_DOWNLOAD_ORI are never
 * read or requested. Duplicate requests share a cache/negative-cache per message + conversation.
 */
final class QQImageDownloader {
	private static final String TAG = "ImNotify.QQ.Image";
	private static final long CACHE_TTL_MS = 5 * 60_000L;
	private static final long FAILED_TTL_MS = 60_000L;
	private static final int MAX_CACHE = 32;
	private static final int MAX_FAILED = 32;
	private static final long POLL_MS = 80L;
	private static final long LOOKUP_TIMEOUT_MS = 2_000L;

	private static final class CacheEntry {
		final List<ImageCandidate> candidates;
		final long at;

		CacheEntry(List<ImageCandidate> candidates, long at) {
			this.candidates = candidates;
			this.at = at;
		}
	}

	private final Context context;
	private final QQKernelBridge bridge;
	private final QQMediaProfile profile;
	private final LinkedHashMap<String, CacheEntry> cache = new LinkedHashMap<>(16, 0.75f, true) {
		@Override protected boolean removeEldestEntry(Map.Entry<String, CacheEntry> eldest) {
			return size() > MAX_CACHE;
		}
	};
	private final LinkedHashMap<String, Long> failed = new LinkedHashMap<>(16, 0.75f, true) {
		@Override protected boolean removeEldestEntry(Map.Entry<String, Long> eldest) {
			return size() > MAX_FAILED;
		}
	};

	QQImageDownloader(@NonNull Context context, @NonNull QQKernelBridge bridge, @NonNull QQMediaProfile profile) {
		this.context = context;
		this.bridge = bridge;
		this.profile = profile;
	}

	/** Fast, cache-only lookup; never touches QQ internals or the network. */
	@NonNull
	List<ImageCandidate> cachedCandidates(@NonNull ImageRequest request) {
		final String key = key(request);
		if (key == null) return Collections.emptyList();
		synchronized (cache) {
			final CacheEntry entry = cache.get(key);
			if (entry == null) return Collections.emptyList();
			if (System.currentTimeMillis() - entry.at > CACHE_TTL_MS) {
				cache.remove(key);
				return Collections.emptyList();
			}
			return new ArrayList<>(entry.candidates);
		}
	}

	@Nullable
	ImageCandidate fetchNormalCompressed(@NonNull ImageRequest request, long timeoutMillis) {
		if (timeoutMillis <= 0 || isKeyguardLocked()) return null;
		final String key = key(request);
		if (key == null) return null;
		final long now = SystemClock.elapsedRealtime();
		if (recentlyFailed(key, now)) return null;

		final List<ImageCandidate> initial = cachedCandidates(request);
		final ImageCandidate cachedNormal = bestOfQuality(initial, ImageQuality.NORMAL_COMPRESSED);
		if (cachedNormal != null) return cachedNormal;

		final String conversationId = request.conversationId();
		long msgUniqueId = 0L;
		try {
			msgUniqueId = Long.parseLong(request.remoteId() == null ? "" : request.remoteId());
		} catch (NumberFormatException ignored) {}
		if (conversationId == null) return null;
		final QQNotificationTargetStore.Target target = QQNotificationTargetStore.find(conversationId);
		if (target == null || !target.isValid()) return null;
		final QQKernelBridge.ContactInfo contact = bridge.createContact(target.chatType, target.peerUid, target.guildId);
		if (contact == null) return null;

		final long deadline = now + Math.max(1L, timeoutMillis);
		long remaining = Math.max(1L, deadline - SystemClock.elapsedRealtime());
		QQKernelBridge.MessageInfo message = msgUniqueId > 0
				? bridge.findMessage(contact, msgUniqueId, Math.min(LOOKUP_TIMEOUT_MS, remaining))
				: null;
		if (message == null || message.firstPicElement() == null) {
			final long budget = Math.min(LOOKUP_TIMEOUT_MS,
					Math.max(1L, deadline - SystemClock.elapsedRealtime()));
			message = QQKernelBridge.pickLatestWithPic(bridge.findLatestMessages(contact, 5, budget));
			Log.i(TAG, "image_resolved_latest ok=" + (message != null));
		}
		if (message == null) {
			markFailed(key, SystemClock.elapsedRealtime());
			return null;
		}
		final QQKernelBridge.ElementInfo element = message.firstPicElement();
		if (element == null || element.picElement == null) {
			markFailed(key, SystemClock.elapsedRealtime());
			return null;
		}

		final List<ImageCandidate> local = collectLocalCandidates(contact, message, element);
		putCache(key, local);
		final ImageCandidate localNormal = bestOfQuality(local, ImageQuality.NORMAL_COMPRESSED);
		if (localNormal != null) {
			Log.i(TAG, "image_local_normal");
			return localNormal;
		}

		remaining = deadline - SystemClock.elapsedRealtime();
		if (remaining <= 0) return null;
		final Object token = bridge.requestImageDownload(contact, message, element,
				QQMediaProfile.IMAGE_THUMB_SIZE_BIG);
		if (token == null) {
			markFailed(key, SystemClock.elapsedRealtime());
			return null;
		}

		final Set<String> expected = expectedBigThumbPaths(contact, message, element);
		boolean cancelled = false;
		try {
			while (SystemClock.elapsedRealtime() < deadline) {
				final ImageCandidate ready = checkExpectedBigThumb(expected);
				if (ready != null) {
					putCache(key, merge(local, ready));
					Log.i(TAG, "image_fetch_ready");
					return ready;
				}
				long sleep = Math.min(POLL_MS, deadline - SystemClock.elapsedRealtime());
				if (sleep > 0) {
					try {
						Thread.sleep(sleep);
					} catch (InterruptedException interrupted) {
						Thread.currentThread().interrupt();
						break;
					}
				}
			}
			cancelled = true;
			bridge.cancelImageDownload(token);
			markFailed(key, SystemClock.elapsedRealtime());
			Log.i(TAG, "image_fetch_timeout local=" + local.size());
			return null;
		} catch (Throwable failure) {
			Log.w(TAG, "image_fetch_error type=" + failure.getClass().getSimpleName());
			if (!cancelled) bridge.cancelImageDownload(token);
			markFailed(key, SystemClock.elapsedRealtime());
			return null;
		}
	}

	@NonNull
	private List<ImageCandidate> collectLocalCandidates(@NonNull QQKernelBridge.ContactInfo contact,
			@NonNull QQKernelBridge.MessageInfo message, @NonNull QQKernelBridge.ElementInfo element) {
		final List<ImageCandidate> out = new ArrayList<>(4);
		final Object pic = element.picElement;
		if (pic == null) return out;
		// QQ reports all thumb paths in a map keyed by requested size; only non-original tiers are
		// consumed. 198 -> thumbnail, 720 -> the normal big-thumb tier, 0 -> local HD thumb.
		final Object rawMap = fieldValue(pic, profile.picThumbPath);
		if (rawMap instanceof Map) {
			for (Map.Entry<?, ?> entry : ((Map<?, ?>) rawMap).entrySet()) {
				final int size = intKey(entry.getKey());
				if (size != QQMediaProfile.IMAGE_THUMB_SIZE_SMALL
						&& size != QQMediaProfile.IMAGE_THUMB_SIZE_BIG
						&& size != 0) continue;
				addCandidate(out, entry.getValue() instanceof String ? (String) entry.getValue() : null,
						qualityForSize(size));
			}
		}
		addCandidate(out, bridge.assembleImagePath(contact, message, element,
				QQMediaProfile.IMAGE_THUMB_SIZE_SMALL), ImageQuality.THUMBNAIL);
		addCandidate(out, bridge.assembleImagePath(contact, message, element,
				QQMediaProfile.IMAGE_THUMB_SIZE_BIG), ImageQuality.NORMAL_COMPRESSED);
		addCandidate(out, bridge.assembleImagePath(contact, message, element, 0), ImageQuality.HD_THUMBNAIL);
		return out;
	}

	private Set<String> expectedBigThumbPaths(@NonNull QQKernelBridge.ContactInfo contact,
			@NonNull QQKernelBridge.MessageInfo message, @NonNull QQKernelBridge.ElementInfo element) {
		final Set<String> out = new HashSet<>();
		final String assembled = bridge.assembleImagePath(contact, message, element,
				QQMediaProfile.IMAGE_THUMB_SIZE_BIG);
		if (assembled != null && !assembled.isEmpty()) out.add(assembled);
		final Object rawMap = element.picElement == null ? null : fieldValue(element.picElement, profile.picThumbPath);
		if (rawMap instanceof Map) {
			final Object value = ((Map<?, ?>) rawMap).get(QQMediaProfile.IMAGE_THUMB_SIZE_BIG);
			if (value instanceof String && !((String) value).isEmpty()) out.add((String) value);
		}
		return out;
	}

	@Nullable
	private ImageCandidate checkExpectedBigThumb(@NonNull Set<String> expected) {
		for (String path : expected) {
			final List<ImageCandidate> single = new ArrayList<>(1);
			addCandidate(single, path, ImageQuality.NORMAL_COMPRESSED);
			if (!single.isEmpty()) return single.get(0);
		}
		return null;
	}

	private void putCache(@NonNull String key, @NonNull List<ImageCandidate> candidates) {
		synchronized (cache) {
			final List<ImageCandidate> copy = new ArrayList<>(candidates);
			cache.put(key, new CacheEntry(copy, System.currentTimeMillis()));
		}
	}

	private static List<ImageCandidate> merge(@NonNull List<ImageCandidate> local,
			@NonNull ImageCandidate normal) {
		final List<ImageCandidate> out = new ArrayList<>(local.size() + 1);
		out.addAll(local);
		out.add(normal);
		return out;
	}

	private boolean recentlyFailed(@NonNull String key, long nowElapsed) {
		synchronized (failed) {
			pruneFailed();
			final Long at = failed.get(key);
			if (at == null) return false;
			if (System.currentTimeMillis() - at > FAILED_TTL_MS) {
				failed.remove(key);
				return false;
			}
			return true;
		}
	}

	private void markFailed(@NonNull String key, long ignoredElapsed) {
		synchronized (failed) {
			pruneFailed();
			failed.put(key, System.currentTimeMillis());
		}
	}

	private void pruneFailed() {
		final long now = System.currentTimeMillis();
		for (Iterator<Map.Entry<String, Long>> it = failed.entrySet().iterator(); it.hasNext(); ) {
			if (now - it.next().getValue() > FAILED_TTL_MS) it.remove();
		}
	}

	@Nullable
	private String key(@NonNull ImageRequest request) {
		final String conversation = request.conversationId();
		final String remote = request.remoteId();
		if (conversation == null || conversation.isEmpty() || remote == null || remote.isEmpty()) return null;
		if ("latest".equals(remote)) {
			final QQNotificationTargetStore.Target target = QQNotificationTargetStore.find(conversation);
			if (target != null) {
				return conversation + "|latest|" + target.msgSeq + "|" + target.msgTime;
			}
		}
		return conversation + "|" + remote;
	}

	private boolean isKeyguardLocked() {
		try {
			final KeyguardManager manager = (KeyguardManager) context.getSystemService(Context.KEYGUARD_SERVICE);
			return manager != null && manager.isKeyguardLocked();
		} catch (Throwable ignored) {
			return false;
		}
	}

	@Nullable
	private static ImageCandidate bestOfQuality(@NonNull List<ImageCandidate> candidates,
			@NonNull ImageQuality quality) {
		ImageCandidate best = null;
		for (ImageCandidate candidate : candidates) {
			if (candidate == null || candidate.quality != quality || !candidate.isReadableFile()) continue;
			if (best == null || (long) candidate.width * candidate.height > (long) best.width * best.height) {
				best = candidate;
			}
		}
		return best;
	}

	private static ImageQuality qualityForSize(int size) {
		if (size == QQMediaProfile.IMAGE_THUMB_SIZE_BIG) return ImageQuality.NORMAL_COMPRESSED;
		if (size == QQMediaProfile.IMAGE_THUMB_SIZE_SMALL) return ImageQuality.THUMBNAIL;
		return ImageQuality.HD_THUMBNAIL;
	}

	private static int intKey(Object key) {
		if (key instanceof Number) return ((Number) key).intValue();
		if (key instanceof String) {
			try { return Integer.parseInt((String) key); } catch (NumberFormatException ignored) {}
		}
		return -1;
	}

	private static void addCandidate(List<ImageCandidate> out, @Nullable String path, ImageQuality quality) {
		if (path == null || path.isEmpty()) return;
		for (ImageCandidate existing : out) if (existing.path.equals(path)) return;
		final File file = new File(path);
		if (!file.isAbsolute() || !file.isFile() || !file.canRead()) return;
		final long size = file.length();
		if (size <= 0 || size > ImagePolicy.MAX_SOURCE_BYTES) return;
		final BitmapFactory.Options options = new BitmapFactory.Options();
		options.inJustDecodeBounds = true;
		try { BitmapFactory.decodeFile(path, options); } catch (RuntimeException failure) { return; }
		if (options.outWidth <= 0 || options.outHeight <= 0) return;
		out.add(new ImageCandidate(path, size, file.lastModified(), options.outWidth, options.outHeight,
				options.outMimeType, quality));
	}

	@Nullable
	private static Object fieldValue(Object target, String name) {
		for (Class<?> c = target.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
			try {
				final java.lang.reflect.Field f = c.getDeclaredField(name);
				f.setAccessible(true);
				return f.get(target);
			} catch (Throwable ignored) {}
		}
		return null;
	}
}
