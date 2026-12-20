package com.oasisfeng.nevo.decorators.wechat;

import android.content.Context;
import android.database.Cursor;
import android.os.SystemClock;
import android.util.Log;

import com.oasisfeng.nevo.decorators.wechat.BuildConfig;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Version-profiled access to WeChat's normal (non-original) image download and its ImgInfo2 base row.
 * Every descriptor is resolved and validated before use; any mismatch disables this component.
 */
final class WeChatImageDownloader {
	private static final String SQL = "SELECT id, msglocalid, msgSvrId, msgTalker, bigImgPath, hevcPath, midImgPath, offset, totalLen, reserved1 FROM ImgInfo2 WHERE msgSvrId=?";
	private static final int MAX_TASKS = 4;
	private static final long MAX_SOURCE_BYTES = 20L * 1024 * 1024;

	interface ReadyCallback { void ready(BaseRow row); }

	private final Object databaseLock = new Object();
	private final ScheduledThreadPoolExecutor worker = new ScheduledThreadPoolExecutor(2, runnable -> {
		Thread thread = new Thread(runnable, "NX-image-download");
		thread.setDaemon(true);
		return thread;
	});
	private final Map<Long, Task> tasks = new HashMap<>();

	private volatile boolean available;
	private Object downloadService;
	private Class<?> callbackClass;
	private Class<?> imageServiceClass;
	private Class<?> downloadServiceClass;
	private Constructor<?> msgIdTalkerConstructor;
	private Method coreStorageGet;
	private Field databaseField;
	private Method databaseQuery;
	private Method serviceGet;
	private Method downloadServiceGet;
	private Method downloadMethod;
	private Method wxgfDecode;

	WeChatImageDownloader() {
		worker.setKeepAliveTime(30, TimeUnit.SECONDS);
		worker.allowCoreThreadTimeOut(true);
		worker.setRemoveOnCancelPolicy(true);
	}

	void install(Context context, ClassLoader loader, WeChatProfileSelector selector, WeChatProfileSelector.Cache cache) {
		if (available) return;
		String stage = "version";
		try {
			WeChatProfileSelector.BuildId build = WeChatProfileSelector.BuildId.ofWeChat(context);
			NameResolver resolver = name -> Class.forName(name, false, loader);
			Map<String, Resolved> resolvedByLabel = new HashMap<>();
			WeChatProfileSelector.Selection<WeChatImageProfile> choice = selector.select("image_download",
					build, WeChatImageProfile.CANDIDATES, p -> {
						Resolved resolved = resolve(p, resolver);
						resolvedByLabel.put(p.label, resolved);
						return resolved != null;
					}, cache);
			WeChatImageProfile profile = choice.profile;
			if (profile == null) {
				log("large_unavailable", "reason=" + choice.kind.name().toLowerCase());
				return;
			}

			stage = "signature";
			Resolved resolved = resolvedByLabel.get(profile.label);
			if (resolved == null) resolved = resolve(profile, resolver);
			callbackClass = resolved.callbackClass;
			imageServiceClass = resolved.imageServiceClass;
			downloadServiceClass = resolved.downloadServiceClass;
			msgIdTalkerConstructor = resolved.msgIdTalkerConstructor;
			coreStorageGet = resolved.coreStorageGet;
			databaseQuery = resolved.databaseQuery;
			serviceGet = resolved.serviceGet;
			downloadServiceGet = resolved.downloadServiceGet;
			downloadMethod = resolved.downloadMethod;
			wxgfDecode = resolved.wxgfDecode;
			databaseField = resolved.databaseField;

			available = true;
			log("large_ready", "profile=" + profile.label + " match=" + choice.kind.name().toLowerCase() + " base_row_only=true");
		} catch (Throwable failure) {
			XposedBridge.rethrowFrameworkError(failure);
			available = false;
			log("large_unavailable", "stage=" + stage + " type=" + failure.getClass().getSimpleName());
		}
	}

	/** Queries only the base row selected by the fixed msgSvrId rule. reserved1 is never followed. */
	BaseRow queryBaseRow(long msgSvrId, String expectedTalker) {
		if (!available || msgSvrId <= 0) return null;
		Cursor cursor = null;
		try {
			synchronized (databaseLock) {
				Object core = coreStorageGet.invoke(null);
				if (core == null) return null;
				Object wrapper = databaseField.get(core);
				if (wrapper == null) return null;
				Object result = databaseQuery.invoke(wrapper, SQL, new String[]{Long.toString(msgSvrId)}, 0);
				if (!(result instanceof Cursor)) return null;
				cursor = (Cursor) result;
				List<BaseRow> rows = new ArrayList<>();
				while (cursor.moveToNext()) {
					BaseRow row = readRow(cursor);
					if (row != null) rows.add(row);
				}
				return selectBaseRow(rows, expectedTalker);
			}
		} catch (ReflectiveOperationException | RuntimeException failure) {
			log("large_query_failed", "type=" + failure.getClass().getSimpleName());
			return null;
		} finally {
			if (cursor != null) try { cursor.close(); } catch (Exception ignored) {}
		}
	}

	private BaseRow readRow(Cursor cursor) {
		try {
			return new BaseRow(
					cursor.getLong(0),
					cursor.getLong(1),
					cursor.getLong(2),
					string(cursor, 3),
					string(cursor, 4),
					string(cursor, 5),
					string(cursor, 6),
					cursor.getLong(7),
					cursor.getLong(8),
					cursor.getLong(9));
		} catch (RuntimeException failure) {
			return null;
		}
	}

	private static String string(Cursor cursor, int index) {
		return cursor.isNull(index) ? "" : cursor.getString(index);
	}

	/** Visible for unit tests: unique row, or the unique row pointing at another row. */
	static BaseRow selectBaseRow(List<BaseRow> rows, String expectedTalker) {
		if (rows == null || rows.isEmpty()) return null;
		BaseRow selected = null;
		if (rows.size() == 1) {
			selected = rows.get(0);
		} else {
			for (BaseRow row : rows) {
				if (row == null || row.reserved1 <= 0 || row.reserved1 == row.id || !containsId(rows, row.reserved1)) continue;
				if (selected != null) return null;
				selected = row;
			}
		}
		if (selected == null || selected.id <= 0 || selected.msgSvrId <= 0) return null;
		if (expectedTalker != null && !expectedTalker.isEmpty()
				&& (selected.talker == null || !expectedTalker.equals(selected.talker))) return null;
		return selected;
	}

	private static boolean containsId(List<BaseRow> rows, long id) {
		for (BaseRow row : rows) if (row != null && row.id == id && row.id != 0) return true;
		return false;
	}

	/**
	 * Starts one WeChat task per msgSvrId and polls it outside the image decode worker.
	 * Returning false means the caller must keep its normal timeout behavior.
	 */
	boolean request(BaseRow base, ImageEventIndex.Entry event, long requestToken, long deadline, ReadyCallback callback) {
		if (!available) return skipped(requestToken, "unavailable");
		if (base == null) return skipped(requestToken, "missing_row");
		if (!base.matchesEvent(event)) return skipped(requestToken, "event_identity_conflict");
		if (requestToken == 0) return skipped(requestToken, "missing_token");
		if (callback == null) return skipped(requestToken, "missing_callback");
		if (deadline <= SystemClock.elapsedRealtime()) return skipped(requestToken, "deadline");
		Task task;
		boolean created = false;
		synchronized (tasks) {
			task = tasks.get(base.msgSvrId);
			if (task != null && (!task.matches(base) || task.msgLocalId != event.msgLocalId)) return skipped(requestToken, "identity_conflict");
			if (task == null) {
				if (tasks.size() >= MAX_TASKS) return skipped(requestToken, "capacity");
				task = new Task(base, event.msgLocalId);
				tasks.put(base.msgSvrId, task);
				created = true;
			}
			task.waiters.put(requestToken, new Waiter(deadline, callback));
		}
		if (!created) {
			log("large_reused", "request=" + requestToken);
			return true;
		}
		try {
			int submitResult = submit(task.base, task.msgLocalId);
			if (submitResult < 0) {
				log("large_rejected", "request=" + requestToken + " return=" + submitResult);
				synchronized (tasks) { tasks.remove(base.msgSvrId, task); }
				return false;
			}
			Task scheduled = task;
			task.future = worker.schedule(() -> poll(scheduled), 50, TimeUnit.MILLISECONDS);
			log("large_submitted", "request=" + requestToken + " return=" + submitResult
					+ " localIdSource=" + (base.msgLocalId > 0 ? "row" : "event"));
			return true;
		} catch (ReflectiveOperationException | RuntimeException failure) {
			synchronized (tasks) { tasks.remove(base.msgSvrId, task); }
			log("large_submit_failed", "request=" + requestToken + " type=" + failure.getClass().getSimpleName());
			return false;
		}
	}

	private static boolean skipped(long requestToken, String reason) {
		if (BuildConfig.DEBUG) log("large_skipped", "request=" + requestToken + " reason=" + reason);
		return false;
	}

	void cancel(long requestToken) {
		if (requestToken == 0) return;
		synchronized (tasks) {
			Iterator<Map.Entry<Long, Task>> iterator = tasks.entrySet().iterator();
			while (iterator.hasNext()) {
				Task task = iterator.next().getValue();
				task.waiters.remove(requestToken);
				if (task.waiters.isEmpty()) {
					if (task.future != null) task.future.cancel(false);
					iterator.remove();
				}
			}
		}
	}

	private int submit(BaseRow base, long msgLocalId) throws ReflectiveOperationException {
		Object service = downloadService();
		if (service == null || !downloadServiceClass.isInstance(service))
			throw new IllegalStateException("Image download service unavailable");
		Object msgIdTalker = msgIdTalkerConstructor.newInstance(msgLocalId, base.talker);
		Object listener = Proxy.newProxyInstance(callbackClass.getClassLoader(), new Class<?>[]{callbackClass},
				new IgnoredCallback());
		Object result = downloadMethod.invoke(service, base.id, msgIdTalker, 0, null, 0, listener, -1, false);
		return ((Number) result).intValue();
	}

	private Object downloadService() throws ReflectiveOperationException {
		Object cached = downloadService;
		if (cached != null) return cached;
		synchronized (this) {
			if (downloadService != null) return downloadService;
			Object implementation = serviceGet.invoke(null, imageServiceClass);
			if (implementation == null) return null;
			downloadService = downloadServiceGet.invoke(implementation);
			return downloadService;
		}
	}

	private void poll(Task task) {
		long now = SystemClock.elapsedRealtime();
		synchronized (tasks) {
			if (tasks.get(task.base.msgSvrId) != task) return;
			pruneExpiredWaiters(task, now);
			if (task.waiters.isEmpty()) {
				tasks.remove(task.base.msgSvrId, task);
				return;
			}
		}

		BaseRow current = queryBaseRow(task.base.msgSvrId, task.base.talker);
		boolean complete = current != null && task.matches(current) && current.isComplete();
		List<ReadyCallback> ready = null;
		long completedAt = 0;
		synchronized (tasks) {
			if (tasks.get(task.base.msgSvrId) != task) return;
			if (complete) {
				completedAt = SystemClock.elapsedRealtime();
				pruneExpiredWaiters(task, completedAt);
				if (!task.waiters.isEmpty()) {
					ready = new ArrayList<>(task.waiters.size());
					for (Waiter waiter : task.waiters.values()) ready.add(waiter.callback);
				}
				tasks.remove(task.base.msgSvrId, task);
			} else if (worker.getQueue().size() < 16) {
				try {
					task.future = worker.schedule(() -> poll(task), 100, TimeUnit.MILLISECONDS);
					return;
				} catch (RejectedExecutionException overloaded) {
					tasks.remove(task.base.msgSvrId, task);
					return;
				}
			} else {
				tasks.remove(task.base.msgSvrId, task);
				return;
			}
		}
		if (ready != null) {
			for (ReadyCallback callback : ready) {
				try { callback.ready(current); }
				catch (Throwable failure) {
					XposedBridge.rethrowFrameworkError(failure);
					log("large_callback_failed", "type=" + failure.getClass().getSimpleName());
				}
			}
			log("large_ready", "elapsedMs=" + (completedAt - task.started));
		}
	}

	private static void pruneExpiredWaiters(Task task, long now) {
		Iterator<Map.Entry<Long, Waiter>> iterator = task.waiters.entrySet().iterator();
		while (iterator.hasNext()) if (iterator.next().getValue().deadline <= now) iterator.remove();
	}

	/** Decodes WXGF/HEVC-backed images only after the normal image decoder has rejected the file. */
	byte[] decodeWxgf(File file, long expectedSize, long expectedModified) {
		if (!available || file == null || expectedSize <= 0 || expectedSize > MAX_SOURCE_BYTES) return null;
		try {
			if (file.length() != expectedSize || file.lastModified() != expectedModified) return null;
			byte[] source = readAll(file, (int) expectedSize);
			if (source == null || file.length() != expectedSize || file.lastModified() != expectedModified) return null;
			Object result = wxgfDecode.invoke(null, source, 0, 5);
			if (!(result instanceof byte[])) return null;
			byte[] decoded = (byte[]) result;
			if (decoded.length == 0 || decoded.length > MAX_SOURCE_BYTES) return null;
			log("large_wxgf", "sourceBytes=" + source.length + " decodedBytes=" + decoded.length);
			return decoded;
		} catch (IOException | ReflectiveOperationException | RuntimeException | OutOfMemoryError failure) {
			log("large_wxgf_failed", "type=" + failure.getClass().getSimpleName());
			return null;
		}
	}

	private static byte[] readAll(File file, int size) throws IOException {
		try (FileInputStream input = new FileInputStream(file)) {
			byte[] source = new byte[size];
			int offset = 0;
			while (offset < size) {
				int count = input.read(source, offset, size - offset);
				if (count < 0) return null;
				offset += count;
			}
			return input.read() == -1 ? source : null;
		}
	}

	interface NameResolver { Class<?> find(String name) throws ClassNotFoundException; }
	static final class Resolved {
		Class<?> callbackClass,imageServiceClass,downloadServiceClass;
		Constructor<?> msgIdTalkerConstructor;
		Method coreStorageGet,databaseQuery,serviceGet,downloadServiceGet,downloadMethod,wxgfDecode;
		Field databaseField;
	}
	static Resolved resolve(WeChatImageProfile profile, NameResolver resolver) throws ReflectiveOperationException {
		Resolved r = new Resolved();

		Class<?> kernel = resolver.find(profile.kernel);
		Class<?> coreStorage = resolver.find(profile.core);
		Class<?> databaseWrapper = resolver.find(profile.database);
		r.coreStorageGet = WeChatReflect.staticMethod(kernel, profile.coreGet, coreStorage);
		for (Field field : coreStorage.getDeclaredFields()) {
			if (field.getType() != databaseWrapper) continue;
			if (Modifier.isStatic(field.getModifiers())) throw new IllegalStateException("Static database wrapper");
			if (r.databaseField != null) throw new IllegalStateException("Ambiguous database wrapper");
			r.databaseField = field;
		}
		if (r.databaseField == null) throw new IllegalStateException("Missing database wrapper");
		r.databaseField.setAccessible(true);
		// An interface/abstract query contract dispatches to the actual database receiver.
		r.databaseQuery = WeChatReflect.instanceMethod(databaseWrapper, profile.query, Cursor.class, String.class, String[].class, int.class);
		Class<?> serviceManager = resolver.find(profile.manager);
		r.imageServiceClass = resolver.find(profile.service);
		Class<?> imageServiceImplementation = resolver.find(profile.implementation);
		r.downloadServiceClass = resolver.find(profile.download);
		Class<?> msgIdTalkerClass = resolver.find("com.tencent.mm.plugin.msg.MsgIdTalker");
		r.callbackClass = resolver.find(profile.callback);
		Class<?> downloadInterface = resolver.find(profile.downloadInterface);
		Class<?> serviceBase = resolver.find(profile.serviceBase);
		if (!serviceBase.isAssignableFrom(r.imageServiceClass)
				|| !serviceBase.isAssignableFrom(imageServiceImplementation)
				|| !r.imageServiceClass.isAssignableFrom(imageServiceImplementation)
				|| !downloadInterface.isAssignableFrom(r.downloadServiceClass)
				|| !downloadInterface.isInterface() || !r.callbackClass.isInterface())
			throw new IllegalStateException("Invalid image service inheritance");
		r.serviceGet = WeChatReflect.staticMethod(serviceManager, "c", serviceBase, Class.class);
		r.downloadServiceGet = WeChatReflect.concreteMethod(imageServiceImplementation, profile.downloadGet, downloadInterface);
		if (Modifier.isAbstract(msgIdTalkerClass.getModifiers()))
			throw new IllegalStateException("Abstract message pair");
		r.msgIdTalkerConstructor = msgIdTalkerClass.getDeclaredConstructor(long.class, String.class);
		r.msgIdTalkerConstructor.setAccessible(true);
		r.downloadMethod = WeChatReflect.concreteMethod(r.downloadServiceClass, "b", int.class, long.class, msgIdTalkerClass,
				int.class, Object.class, int.class, r.callbackClass, int.class, boolean.class);
		Class<?> wxgfClass = resolver.find("com.tencent.mm.plugin.gif.MMWXGFJNI");
		r.wxgfDecode = WeChatReflect.staticMethod(wxgfClass, "wxam2PicBuf", byte[].class, byte[].class, int.class, int.class);

		return r;
	}

	private static void log(String stage, String detail) {
		if (BuildConfig.DEBUG) Log.i("WeChatDecorator", "NX_IMAGE stage=" + stage + " " + detail);
	}

	static final class BaseRow {
		final long id, msgLocalId, msgSvrId, offset, totalLen, reserved1;
		final String talker, bigImgPath, hevcPath, midImgPath;

		BaseRow(long id, long msgLocalId, long msgSvrId, String talker, String bigImgPath, String hevcPath, String midImgPath,
				long offset, long totalLen, long reserved1) {
			this.id = id;
			this.msgLocalId = msgLocalId;
			this.msgSvrId = msgSvrId;
			this.talker = talker == null ? "" : talker;
			this.bigImgPath = bigImgPath == null ? "" : bigImgPath;
			this.hevcPath = hevcPath == null ? "" : hevcPath;
			this.midImgPath = midImgPath == null ? "" : midImgPath;
			this.offset = offset;
			this.totalLen = totalLen;
			this.reserved1 = reserved1;
		}

		boolean isComplete() {
			return totalLen > 0 && offset >= totalLen
					&& (!bigImgPath.isEmpty() || !hevcPath.isEmpty() || !midImgPath.isEmpty());
		}

		boolean matchesEvent(ImageEventIndex.Entry event) {
			return event != null && msgSvrId > 0 && msgSvrId == event.msgSvrId && talker.equals(event.talker)
					&& (msgLocalId <= 0 || msgLocalId == event.msgLocalId);
		}

		List<ImageEventIndex.Path> paths() {
			List<ImageEventIndex.Path> result = new ArrayList<>(3);
			add(result, bigImgPath, ImagePreviewPolicy.QUALITY_HD);
			add(result, hevcPath, ImagePreviewPolicy.QUALITY_HD);
			add(result, midImgPath, ImagePreviewPolicy.QUALITY_THUMBNAIL);
			return result;
		}

		private static void add(List<ImageEventIndex.Path> paths, String value, int quality) {
			if (value != null && !value.isEmpty()) paths.add(new ImageEventIndex.Path(value, quality));
		}
	}

	private static final class Waiter {
		final long deadline;
		final ReadyCallback callback;
		Waiter(long deadline, ReadyCallback callback) { this.deadline = deadline; this.callback = callback; }
	}

	static final class Task {
		final BaseRow base;
		final long msgLocalId;
		final long started = SystemClock.elapsedRealtime();
		final Map<Long, Waiter> waiters = new HashMap<>();
		volatile ScheduledFuture<?> future;
		Task(BaseRow base, long msgLocalId) {
			this.base = base;
			this.msgLocalId = msgLocalId;
		}

		boolean matches(BaseRow current) {
			return base.id == current.id && base.msgSvrId == current.msgSvrId && base.talker.equals(current.talker)
					&& (current.msgLocalId == msgLocalId || (base.msgLocalId <= 0 && current.msgLocalId <= 0));
		}
	}

	private static final class IgnoredCallback implements InvocationHandler {
		@Override public Object invoke(Object proxy, Method method, Object[] args) {
			Class<?> type = method.getReturnType();
			if (type == boolean.class) return false;
			if (type == byte.class) return (byte) 0;
			if (type == short.class) return (short) 0;
			if (type == int.class) return 0;
			if (type == long.class) return 0L;
			if (type == float.class) return 0f;
			if (type == double.class) return 0d;
			if (type == char.class) return '\0';
			if (method.getName().equals("toString")) return "NX-image-download-callback";
			if (method.getName().equals("hashCode")) return System.identityHashCode(proxy);
			if (method.getName().equals("equals")) return proxy == (args == null ? null : args[0]);
			return null;
		}
	}
}
