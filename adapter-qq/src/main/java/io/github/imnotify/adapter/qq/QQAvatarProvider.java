package io.github.imnotify.adapter.qq;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import io.github.imnotify.core.model.ConversationSnapshot;
import io.github.imnotify.core.notify.ConversationAvatarProvider;

/**
 * Loads the real contact/group avatar for QQ notifications from QQ's own avatar pipeline.
 * Primary source is the host FaceDecoder cache (IQQAvatarService.getInstance(AppInterface) ->
 * IFaceDecoder.getBitmapFromCache(faceType, uin)); if that cache misses, the same decoder can
 * request the avatars asynchronously (requestDecodeFace + DecodeTaskCompletionListener) and the
 * shared enhancer reposts the notification when ready. Kernel avatar file paths are kept as a
 * local fallback. Every reflection signature is validated before use; failures return null and
 * the notification keeps its original icon. No avatar bytes or paths are logged.
 */
final class QQAvatarProvider implements ConversationAvatarProvider {
	private static final String TAG = "ImNotify.QQ.Enhance";
	private static final String CONVERSATION_PREFIX = "qq|";
	private static final int FACE_TYPE_FRIEND = 1;
	private static final int FACE_TYPE_TROOP = 4;
	private static final long REQUEST_TIMEOUT_MS = 4_000L;

	private final Field sMobileQQ;
	private final Method peekAppRuntime, getRuntimeService;
	private final Method getWrapperSession, getAvatarService;
	private final Method getAvatarPath, getAvatarPathByUin, getGroupAvatarPath;
	private final Class<?> kernelServiceClass;
	private final Object smallSize;
	private final Class<?> appInterfaceClass, avatarServiceClass;
	private final Method getAvatarServiceInstance, getBitmapFromCache, requestDecodeFace;
	private final Class<?> decodeListenerClass;
	private final Method setDecodeListener;
	private final ClassLoader loader;
	private final Handler mainHandler = new Handler(Looper.getMainLooper());
	private final Map<String, PendingAvatar> pendingAvatars = new ConcurrentHashMap<>();
	private final Object decodeListener;
	private final Method getCurrentUin;
	private volatile Object avatarService;
	private volatile Object faceDecoder;
	private volatile boolean decodeListenerInstalled;

	private QQAvatarProvider(ClassLoader loader, Field sMobileQQ, Method peekAppRuntime,
			Method getRuntimeService, Method getWrapperSession, Method getAvatarService,
			Method getAvatarPath, Method getAvatarPathByUin, Method getGroupAvatarPath,
			Class<?> kernelServiceClass, Object smallSize, Class<?> appInterfaceClass,
			Class<?> avatarServiceClass, Method getAvatarServiceInstance,
			Method getBitmapFromCache, Method requestDecodeFace, Class<?> decodeListenerClass,
			Method setDecodeListener, Method getCurrentUin) {
		this.loader = loader;
		this.sMobileQQ = sMobileQQ;
		this.peekAppRuntime = peekAppRuntime;
		this.getRuntimeService = getRuntimeService;
		this.getWrapperSession = getWrapperSession;
		this.getAvatarService = getAvatarService;
		this.getAvatarPath = getAvatarPath;
		this.getAvatarPathByUin = getAvatarPathByUin;
		this.getGroupAvatarPath = getGroupAvatarPath;
		this.kernelServiceClass = kernelServiceClass;
		this.smallSize = smallSize;
		this.appInterfaceClass = appInterfaceClass;
		this.avatarServiceClass = avatarServiceClass;
		this.getAvatarServiceInstance = getAvatarServiceInstance;
		this.getBitmapFromCache = getBitmapFromCache;
		this.requestDecodeFace = requestDecodeFace;
		this.decodeListenerClass = decodeListenerClass;
		this.setDecodeListener = setDecodeListener;
		this.getCurrentUin = getCurrentUin;
		this.decodeListener = Proxy.newProxyInstance(loader, new Class<?>[]{decodeListenerClass},
				(proxy, method, args) -> {
					if ("onDecodeTaskCompleted".equals(method.getName()) && args != null
							&& args.length >= 4) {
						onDecodeCompleted(args);
					}
					return null;
				});
	}

	@Nullable static QQAvatarProvider create(ClassLoader loader) {
		try {
			final Class<?> mobileQQ = Class.forName(QQEnhanceProfile.TARGET_MOBILE_QQ, false, loader);
			final Class<?> appRuntime = Class.forName("mqq.app.AppRuntime", false, loader);
			final Class<?> kernelService = Class.forName(
					QQEnhanceProfile.TARGET_KERNEL_SERVICE, false, loader);
			final Class<?> wrapperSession = Class.forName(
					QQEnhanceProfile.TARGET_WRAPPER_SESSION, false, loader);
			final Class<?> kernelAvatarService = Class.forName(
					QQEnhanceProfile.TARGET_KERNEL_AVATAR_SERVICE, false, loader);
			final Class<?> avatarSize = Class.forName(
					QQEnhanceProfile.TARGET_AVATAR_SIZE, false, loader);
			final Class<?> appInterface = Class.forName(
					QQEnhanceProfile.TARGET_APP_INTERFACE, false, loader);
			final Class<?> hostAvatarService = Class.forName(
					QQEnhanceProfile.TARGET_QQ_AVATAR_SERVICE, false, loader);
			final Class<?> faceDecoder = Class.forName(
					QQEnhanceProfile.TARGET_FACE_DECODER, false, loader);
			final Class<?> faceDecoderImpl = Class.forName(
					QQEnhanceProfile.TARGET_FACE_DECODER_IMPL, false, loader);
			final Class<?> decodeListener = Class.forName(
					QQEnhanceProfile.TARGET_DECODE_LISTENER, false, loader);

			final Field sMobileQQ = mobileQQ.getField("sMobileQQ");
			final Method peekAppRuntime = mobileQQ.getMethod("peekAppRuntime");
			final Method getRuntimeService = appRuntime.getMethod("getRuntimeService",
					Class.class, String.class);
			final Method getWrapperSession = kernelService.getMethod("getWrapperSession");
			if (!wrapperSession.isAssignableFrom(getWrapperSession.getReturnType())) {
				throw new NoSuchMethodException("IKernelService.getWrapperSession");
			}
			final Method getAvatarService = wrapperSession.getMethod("getAvatarService");
			if (!kernelAvatarService.isAssignableFrom(getAvatarService.getReturnType())) {
				throw new NoSuchMethodException("IQQNTWrapperSession.getAvatarService");
			}
			final Method getAvatarPath = kernelAvatarService.getMethod("getAvatarPath",
					String.class, avatarSize);
			final Method getAvatarPathByUin = kernelAvatarService.getMethod("getAvatarPathByUin",
					long.class, avatarSize);
			final Method getGroupAvatarPath = kernelAvatarService.getMethod("getGroupAvatarPath",
					long.class, avatarSize);
			if (getAvatarPath.getReturnType() != String.class
					|| getAvatarPathByUin.getReturnType() != String.class
					|| getGroupAvatarPath.getReturnType() != String.class) {
				throw new NoSuchMethodException("avatar path signature");
			}
			final Object smallSize = avatarSize.getField("SMALL").get(null);

			final Method getAvatarServiceInstance = hostAvatarService.getMethod(
					"getInstance", appInterface);
			if (!faceDecoder.isAssignableFrom(getAvatarServiceInstance.getReturnType())) {
				throw new NoSuchMethodException("IQQAvatarService.getInstance");
			}
			final Method getBitmapFromCache = faceDecoder.getMethod("getBitmapFromCache",
					int.class, String.class);
			if (getBitmapFromCache.getReturnType() != Bitmap.class) {
				throw new NoSuchMethodException("IFaceDecoder.getBitmapFromCache");
			}
			final Method requestDecodeFace = faceDecoder.getMethod("requestDecodeFace",
					String.class, int.class, boolean.class);
			if (requestDecodeFace.getReturnType() != boolean.class) {
				throw new NoSuchMethodException("IFaceDecoder.requestDecodeFace");
			}
			final Method setDecodeListener = faceDecoderImpl.getMethod(
					"setDecodeTaskCompletionListener", decodeListener);
			final Method getCurrentUin = appInterface.getMethod(
					QQEnhanceProfile.METHOD_GET_CURRENT_UIN);
			if (getCurrentUin.getReturnType() != String.class
					|| getCurrentUin.getParameterCount() != 0) {
				throw new NoSuchMethodException("AppRuntime.getCurrentUin");
			}
			return new QQAvatarProvider(loader, sMobileQQ, peekAppRuntime, getRuntimeService,
					getWrapperSession, getAvatarService, getAvatarPath, getAvatarPathByUin,
					getGroupAvatarPath, kernelService, smallSize, appInterface, hostAvatarService,
					getAvatarServiceInstance, getBitmapFromCache, requestDecodeFace, decodeListener,
					setDecodeListener, getCurrentUin);
		} catch (Throwable failure) {
			Log.w(TAG, "avatar_provider_unavailable type=" + failure.getClass().getSimpleName());
			return null;
		}
	}

	@Override @Nullable public Bitmap loadAvatar(@NonNull Context context,
			@NonNull ConversationSnapshot snapshot) {
		try {
			final TargetInfo info = parse(snapshot);
			if (info == null) return null;
			final int faceType = info.chatType == 2 ? FACE_TYPE_TROOP : FACE_TYPE_FRIEND;
			final String id = info.target != null && info.target.peerUin > 0
					? Long.toString(info.target.peerUin) : null;

			// 1) Host FaceDecoder cache: the freshest avatar, shared with QQ's own chat UI.
			final Bitmap cached = cachedFaceAvatar(id, faceType);
			if (cached != null) return cached;

			// 2) Kernel avatar file path fallback.
			final Object service = avatarService();
			if (service == null) return requestFaceAvatarSync(id, faceType);
			String path = null;
			if (info.chatType == 2) {
				long groupCode = info.target == null ? 0L : info.target.peerUin;
				if (groupCode <= 0) {
					try {
						groupCode = Long.parseLong(info.peerUid);
					} catch (NumberFormatException ignored) {}
				}
				if (groupCode > 0) {
					path = (String) getGroupAvatarPath.invoke(service, groupCode, smallSize);
				}
				if (path == null || path.isEmpty()) {
					path = (String) getAvatarPath.invoke(service, info.peerUid, smallSize);
				}
			} else {
				path = (String) getAvatarPath.invoke(service, info.peerUid, smallSize);
				if ((path == null || path.isEmpty()) && info.target != null && info.target.peerUin > 0) {
					path = (String) getAvatarPathByUin.invoke(service, info.target.peerUin, smallSize);
				}
			}
			if (path == null || path.isEmpty()) return requestFaceAvatarSync(id, faceType);
			final File file = new File(path);
			if (!file.isFile() || !file.canRead()) return requestFaceAvatarSync(id, faceType);
			final Bitmap fromPath = decodeAvatar(path);
			return fromPath != null ? fromPath : requestFaceAvatarSync(id, faceType);
		} catch (Throwable failure) {
			return null;
		}
	}

	@Override @Nullable public Bitmap loadSelfAvatar(@NonNull Context context) {
		try {
			final String uin = selfUin();
			if (uin == null || uin.isEmpty() || "0".equals(uin)) return null;
			final Bitmap cached = cachedFaceAvatar(uin, FACE_TYPE_FRIEND);
			if (cached != null) return cached;
			final Object service = avatarService();
			if (service == null) return requestFaceAvatarSync(uin, FACE_TYPE_FRIEND);
			String path = null;
			try {
				path = (String) getAvatarPathByUin.invoke(service, Long.parseLong(uin), smallSize);
			} catch (NumberFormatException ignored) {
			}
			if (path == null || path.isEmpty()) return requestFaceAvatarSync(uin, FACE_TYPE_FRIEND);
			final File file = new File(path);
			if (!file.isFile() || !file.canRead()) return requestFaceAvatarSync(uin, FACE_TYPE_FRIEND);
			final Bitmap fromPath = decodeAvatar(path);
			final Bitmap result = fromPath != null ? fromPath : requestFaceAvatarSync(uin, FACE_TYPE_FRIEND);
			if (BuildConfig.DEBUG) {
				Log.i(TAG, "self_avatar_loaded=" + (result != null));
			}
			return result;
		} catch (Throwable failure) {
			return null;
		}
	}

	@Override public void requestAvatar(@NonNull Context context,
			@NonNull ConversationSnapshot snapshot, @NonNull Callback callback) {
		try {
			// Synchronous load already ran while building; don't schedule a duplicate update.
			if (loadAvatar(context, snapshot) != null) return;
			final TargetInfo info = parse(snapshot);
			if (info == null || info.target == null || info.target.peerUin <= 0) return;
			final Object decoder = faceDecoder();
			if (decoder == null) return;
			final int faceType = info.chatType == 2 ? FACE_TYPE_TROOP : FACE_TYPE_FRIEND;
			final String id = Long.toString(info.target.peerUin);
			final String key = faceType + ":" + id;
			final PendingAvatar pending = new PendingAvatar(callback);
			pendingAvatars.put(key, pending);
			installDecodeListener(decoder);
			mainHandler.postDelayed(() -> {
				if (pendingAvatars.remove(key, pending)) pending.claimed = true;
			}, REQUEST_TIMEOUT_MS);
			requestDecodeFace.invoke(decoder, id, faceType, true);
		} catch (Throwable ignored) {
			// Best-effort; the notification keeps its current icon.
		}
	}

	/**
	 * Blocks the notification-building worker briefly so the very first post already carries
	 * the real avatar; SystemUI caches the collapsed conversation icon from that first post.
	 */
	@Nullable private Bitmap requestFaceAvatarSync(@NonNull String id, int faceType) {
		if (id == null || id.isEmpty()) return null;
		try {
			final Object decoder = faceDecoder();
			if (decoder == null) return null;
			final String key = faceType + ":" + id;
			final PendingAvatar pending = new PendingAvatar(null);
			pendingAvatars.put(key, pending);
			installDecodeListener(decoder);
			requestDecodeFace.invoke(decoder, id, faceType, true);
			if (!pending.latch.await(350L, TimeUnit.MILLISECONDS)) {
				pendingAvatars.remove(key, pending);
				return null;
			}
			if (pending.bitmap != null) {
				Log.i(TAG, "avatar_loaded source=face_sync faceType=" + faceType);
			}
			return pending.bitmap;
		} catch (Throwable failure) {
			if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
			return null;
		}
	}

	private void installDecodeListener(@NonNull Object decoder) throws ReflectiveOperationException {
		if (decodeListenerInstalled) return;
		synchronized (this) {
			if (decodeListenerInstalled) return;
			setDecodeListener.invoke(decoder, decodeListener);
			decodeListenerInstalled = true;
		}
	}

	private void onDecodeCompleted(@NonNull Object[] args) {
		try {
			if (!(args[1] instanceof Number) || !(args[2] instanceof String)) return;
			final int faceType = ((Number) args[1]).intValue();
			final String id = (String) args[2];
			final Object value = args[3];
			final PendingAvatar pending = pendingAvatars.remove(faceType + ":" + id);
			if (pending == null) return;
			pending.claimed = true;
			if (!(value instanceof Bitmap) || ((Bitmap) value).isRecycled()) {
				if (pending.callback != null) pending.callback.onAvatar(null);
				else pending.latch.countDown();
				return;
			}
			final Bitmap source = (Bitmap) value;
			final Bitmap copy = source.copy(Bitmap.Config.ARGB_8888, false);
			if (pending.callback == null) {
				pending.bitmap = copy;
				pending.latch.countDown();
				return;
			}
			if (copy != null) {
				Log.i(TAG, "avatar_loaded source=face_async faceType=" + faceType);
				// Let the initial notification post finish before reposting with the real avatar.
				mainHandler.postDelayed(() -> pending.callback.onAvatar(copy), 150L);
			}
		} catch (Throwable ignored) {}
	}

	@Nullable private Bitmap cachedFaceAvatar(@NonNull String id, int faceType) {
		if (id == null || id.isEmpty()) return null;
		try {
			final Object decoder = faceDecoder();
			if (decoder == null) return null;
			final Object value = getBitmapFromCache.invoke(decoder, faceType, id);
			if (!(value instanceof Bitmap)) return null;
			final Bitmap bitmap = (Bitmap) value;
			if (bitmap.isRecycled() || bitmap.getWidth() <= 0 || bitmap.getHeight() <= 0) return null;
			// The host owns its cached bitmap; keep an independent copy for the notification.
			return bitmap.copy(Bitmap.Config.ARGB_8888, false);
		} catch (Throwable failure) {
			return null;
		}
	}

	@Nullable private static TargetInfo parse(@NonNull ConversationSnapshot snapshot) {
		final String conversationId = snapshot.conversationId();
		if (conversationId == null || !conversationId.startsWith(CONVERSATION_PREFIX)) return null;
		final String[] parts = conversationId.split("\\|", 3);
		if (parts.length < 3) return null;
		final int chatType;
		try {
			chatType = Integer.parseInt(parts[1]);
		} catch (NumberFormatException invalid) {
			return null;
		}
		final String peerUid = parts[2];
		if (peerUid.isEmpty()) return null;
		return new TargetInfo(chatType, peerUid, QQNotificationTargetStore.find(conversationId));
	}

	@Nullable private String selfUin() {
		try {
			final Object mobile = sMobileQQ.get(null);
			if (mobile == null) return null;
			final Object runtime = peekAppRuntime.invoke(mobile);
			if (runtime == null || !appInterfaceClass.isInstance(runtime)) return null;
			final Object value = getCurrentUin.invoke(runtime);
			return value instanceof String ? (String) value : null;
		} catch (Throwable failure) {
			return null;
		}
	}

	@Nullable private Object faceDecoder() {
		Object current = faceDecoder;
		if (current != null) return current;
		synchronized (this) {
			if (faceDecoder != null) return faceDecoder;
			try {
				final Object mobile = sMobileQQ.get(null);
				if (mobile == null) return null;
				final Object runtime = peekAppRuntime.invoke(mobile);
				if (runtime == null || !appInterfaceClass.isInstance(runtime)) return null;
				final Object service = getRuntimeService.invoke(runtime, avatarServiceClass, "");
				if (service == null) return null;
				final Object decoder = getAvatarServiceInstance.invoke(service, runtime);
				if (decoder != null) faceDecoder = decoder;
				return decoder;
			} catch (Throwable failure) {
				return null;
			}
		}
	}

	@Nullable private Object avatarService() {
		Object current = avatarService;
		if (current != null) return current;
		synchronized (this) {
			if (avatarService != null) return avatarService;
			try {
				final Object mobile = sMobileQQ.get(null);
				if (mobile == null) return null;
				final Object runtime = peekAppRuntime.invoke(mobile);
				if (runtime == null) return null;
				final Object kernelService = getRuntimeService.invoke(runtime, kernelServiceClass, "");
				if (kernelService == null) return null;
				final Object session = getWrapperSession.invoke(kernelService);
				if (session == null) return null;
				final Object service = getAvatarService.invoke(session);
				if (service != null) avatarService = service;
				return service;
			} catch (Throwable failure) {
				return null;
			}
		}
	}

	@Nullable private static Bitmap decodeAvatar(@NonNull String path) {
		final BitmapFactory.Options bounds = new BitmapFactory.Options();
		bounds.inJustDecodeBounds = true;
		BitmapFactory.decodeFile(path, bounds);
		if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
		int sample = 1;
		while (bounds.outWidth / sample > 256 || bounds.outHeight / sample > 256) sample *= 2;
		final BitmapFactory.Options options = new BitmapFactory.Options();
		options.inSampleSize = sample;
		final Bitmap bitmap = BitmapFactory.decodeFile(path, options);
		return bitmap == null || bitmap.isRecycled() ? null : bitmap;
	}

	private static final class TargetInfo {
		final int chatType;
		final String peerUid;
		@Nullable final QQNotificationTargetStore.Target target;

		TargetInfo(int chatType, @NonNull String peerUid,
				@Nullable QQNotificationTargetStore.Target target) {
			this.chatType = chatType;
			this.peerUid = peerUid;
			this.target = target;
		}
	}

	private static final class PendingAvatar {
		@Nullable final Callback callback;
		@NonNull final CountDownLatch latch = new CountDownLatch(1);
		@Nullable volatile Bitmap bitmap;
		boolean claimed;

		PendingAvatar(@Nullable Callback callback) {
			this.callback = callback;
		}
	}
}
