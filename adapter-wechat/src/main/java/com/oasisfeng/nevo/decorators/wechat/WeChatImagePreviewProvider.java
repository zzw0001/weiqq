package com.oasisfeng.nevo.decorators.wechat;

import android.content.Context;
import android.graphics.BitmapFactory;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.oasisfeng.nevo.sdk.NevoDecoratorService;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import io.github.imnotify.core.adapter.AdapterContext;
import io.github.imnotify.core.config.ModuleSettings;
import io.github.imnotify.core.media.ImageCandidate;
import io.github.imnotify.core.media.ImagePreviewProvider;
import io.github.imnotify.core.media.ImageRequest;
import io.github.imnotify.core.model.ImageQuality;
import io.github.imnotify.core.model.ImageRef;

/**
 * Adapter image source backed by the migrated WeChat image pipeline.
 * Local thumbnail paths come from the normalized ImageRef. The normal compressed image is
 * requested through WeChatImageDownloader, which only reads the ImgInfo2 base row and never
 * follows the original-image reference (reserved1).
 */
final class WeChatImagePreviewProvider implements ImagePreviewProvider {
	private static final String TAG = "WeChat.ImageProvider";
	private final AdapterContext adapterContext;
	private volatile java.lang.reflect.Method realPathMethod;
	private final WeChatImageDownloader downloader = new WeChatImageDownloader();
	private final AtomicLong requestTokens = new AtomicLong();
	private volatile boolean installed;
	private volatile boolean installAttempted;

	WeChatImagePreviewProvider(@NonNull AdapterContext adapterContext) {
		this.adapterContext = adapterContext;
	}

	@Override public boolean isEnabled() {
		return ModuleSettings.readBoolean(adapterContext.preferences, ModuleSettings.KEY_IMAGE_PREVIEW);
	}

	private boolean normalFetchEnabled() {
		// Automatic: image preview enabled => normal compressed image may be fetched (never original).
		return isEnabled();
	}

	private void ensureInstalled() {
		if (installAttempted) return;
		synchronized (this) {
			if (installAttempted) return;
			installAttempted = true;
			try {
				Context context = NevoDecoratorService.getAppContext();
				if (context == null) context = adapterContext.appContext();
				if (context == null) return;
				ClassLoader loader = context.getClassLoader() != null ? context.getClassLoader() : adapterContext.classLoader;
				WeChatProfileSelector.Cache cache = null;
				try {
					cache = WeChatProfileSelector.sharedPreferencesCache(
							context.getSharedPreferences(WeChatProfileSelector.CACHE_GROUP, Context.MODE_PRIVATE));
				} catch (RuntimeException ignored) {}
				// Resolve only the VFS path helper for the exact installed profile; do NOT install
				// thumbnail pipeline hooks here (the legacy decorator may already own them).
				WeChatProfileSelector.BuildId build = WeChatProfileSelector.BuildId.ofWeChat(context);
				WeChatImageProfile imageProfile = WeChatImageProfile.forVersion(build.versionName, build.versionCode);
				if (imageProfile == null) {
					if (BuildConfig.DEBUG) Log.i(TAG, "image_provider_unavailable reason=no_exact_image_profile");
					return;
				}
				WeChatImageEvents.Resolved resolved = WeChatImageEvents.resolve(imageProfile,
						name -> Class.forName(name, false, loader));
				realPathMethod = resolved.realPath;
				downloader.install(context, loader, WeChatDecorator.Local.profileSelector(), cache);
				installed = true;
			} catch (Throwable failure) {
				XposedBridge.rethrowFrameworkError(failure);
				Log.w(TAG, "image_provider_install_failed type=" + failure.getClass().getSimpleName());
			}
		}
	}

	@Override @NonNull
	public List<ImageCandidate> candidates(@NonNull ImageRequest request) {
		ImageRef image = request.image();
		List<ImageCandidate> result = new ArrayList<>(2);
		addCandidate(result, image.thumbnailPath(), ImageQuality.THUMBNAIL);
		ImageQuality localQuality = image.availableQuality() == ImageQuality.UNKNOWN
				? ImageQuality.HD_THUMBNAIL : image.availableQuality();
		addCandidate(result, image.localPath(), localQuality);
		return result.isEmpty() ? Collections.emptyList() : result;
	}

	private static void addCandidate(List<ImageCandidate> out, @Nullable String path, ImageQuality quality) {
		if (path == null || path.isEmpty()) return;
		File file = new File(path);
		if (!file.isAbsolute() || !file.isFile() || !file.canRead()) return;
		long size = file.length();
		if (size <= 0 || size > io.github.imnotify.core.media.ImagePolicy.MAX_SOURCE_BYTES) return;
		BitmapFactory.Options options = new BitmapFactory.Options();
		options.inJustDecodeBounds = true;
		try { BitmapFactory.decodeFile(path, options); }
		catch (RuntimeException failure) { return; }
		if (options.outWidth <= 0 || options.outHeight <= 0) return;
		out.add(new ImageCandidate(path, size, file.lastModified(), options.outWidth, options.outHeight,
				options.outMimeType, quality));
	}

	@Override @Nullable
	public ImageCandidate fetchNormalCompressed(@NonNull ImageRequest request, long timeoutMillis) {
		// Automatic with image preview: fetch only the normal compressed image (never original).
		if (!normalFetchEnabled() || timeoutMillis <= 0) return null;
		try {
			ensureInstalled();
			String remoteId = request.remoteId();
			String conversationId = request.conversationId();
			if (remoteId == null || conversationId == null || conversationId.isEmpty()) return null;
			long serverId;
			try { serverId = Long.parseLong(remoteId); }
			catch (NumberFormatException invalid) { return null; }
			if (serverId <= 0) return null;
			final WeChatImageDownloader.BaseRow row = downloader.queryBaseRow(serverId, conversationId);
			if (row == null || row.talker.isEmpty() || !row.talker.equals(conversationId)) return null;
			long now = SystemClock.elapsedRealtime();
			long deadline = now + Math.max(1, timeoutMillis);
			// The synthetic event matches the base row identity; the downloader validates it again.
			ImageEventIndex.Entry event = new ImageEventIndex.Entry(
					conversationId + ":" + row.msgLocalId, conversationId, row.msgLocalId, row.msgSvrId,
					System.currentTimeMillis(), row.paths(), now, null);
			long token = requestTokens.incrementAndGet();
			CountDownLatch latch = new CountDownLatch(1);
			AtomicReference<WeChatImageDownloader.BaseRow> ready = new AtomicReference<>();
			boolean accepted = downloader.request(row, event, token, deadline, completed -> {
				ready.set(completed);
				latch.countDown();
			});
			if (!accepted) return null;
			boolean done;
			try { done = latch.await(Math.max(1, timeoutMillis), TimeUnit.MILLISECONDS); }
			catch (InterruptedException interrupted) {
				Thread.currentThread().interrupt();
				done = false;
			}
			if (!done) {
				downloader.cancel(token);
				return null;
			}
			WeChatImageDownloader.BaseRow completed = ready.get();
			return completed == null ? null : bestCompressedCandidate(completed);
		} catch (Throwable failure) {
			XposedBridge.rethrowFrameworkError(failure);
			if (BuildConfig.DEBUG) Log.w(TAG, "normal_fetch_failed type=" + failure.getClass().getSimpleName());
			return null;
		}
	}

	@Nullable
	private ImageCandidate bestCompressedCandidate(WeChatImageDownloader.BaseRow row) {
		ImageCandidate best = null;
		// BaseRow.paths() maps bigImgPath/hevcPath to the normal compressed tier and midImgPath to thumbnail.
		for (ImageEventIndex.Path path : row.paths()) {
			String resolved;
			java.lang.reflect.Method resolver = realPathMethod;
			if (resolver == null) return null;
			try { resolved = (String) resolver.invoke(null, path.value, false); }
			catch (Throwable failure) { continue; }
			if (resolved == null || resolved.isEmpty()) continue;
			// row.paths() uses QUALITY_HD (legacy rank 3) for the normal compressed image.
			ImageQuality quality = ImageQuality.fromLegacyRank(path.quality);
			List<ImageCandidate> single = new ArrayList<>(1);
			addCandidate(single, resolved, quality == ImageQuality.UNKNOWN ? ImageQuality.NORMAL_COMPRESSED : quality);
			if (single.isEmpty()) continue;
			ImageCandidate candidate = single.get(0);
			if (best == null || candidate.quality.rank > best.quality.rank) best = candidate;
		}
		return best;
	}
}
