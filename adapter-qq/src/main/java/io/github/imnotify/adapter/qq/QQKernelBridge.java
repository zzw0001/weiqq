package io.github.imnotify.adapter.qq;

import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Version-profiled reflection bridge for QQ's NT kernel message/media APIs. Every host class,
 * method, constructor and field is resolved and validated from {@link QQMediaProfile} before use;
 * any mismatch disables the bridge and the caller falls back to the original notification. No QQ
 * obfuscated short class names live here.
 */
final class QQKernelBridge {
	private static final String TAG = "ImNotify.QQ.Kernel";

	static final class ContactInfo {
		final int chatType;
		final String peerUid;
		final String guildId;
		final Object contact;

		ContactInfo(int chatType, String peerUid, String guildId, Object contact) {
			this.chatType = chatType;
			this.peerUid = peerUid == null ? "" : peerUid;
			this.guildId = guildId == null ? "" : guildId;
			this.contact = contact;
		}
	}

	static final class ElementInfo {
		final long elementId;
		final int elementType;
		final Object raw;
		@Nullable final Object picElement;
		@Nullable final Object pttElement;

		ElementInfo(long elementId, int elementType, Object raw, @Nullable Object picElement) {
			this(elementId, elementType, raw, picElement, null);
		}

		ElementInfo(long elementId, int elementType, Object raw, @Nullable Object picElement,
				@Nullable Object pttElement) {
			this.elementId = elementId;
			this.elementType = elementType;
			this.raw = raw;
			this.picElement = picElement;
			this.pttElement = pttElement;
		}
	}

	static final class MessageInfo {
		final long msgId;
		final long msgSeq;
		final long msgTime;
		final int chatType;
		final String peerUid;
		final String guildId;
		final String senderUid;
		final String senderName;
		final List<ElementInfo> elements;
		final Object raw;

		MessageInfo(long msgId, long msgSeq, long msgTime, int chatType, String peerUid, String guildId,
				String senderUid, String senderName, List<ElementInfo> elements, Object raw) {
			this.msgId = msgId;
			this.msgSeq = msgSeq;
			this.msgTime = msgTime;
			this.chatType = chatType;
			this.peerUid = peerUid == null ? "" : peerUid;
			this.guildId = guildId == null ? "" : guildId;
			this.senderUid = senderUid == null ? "" : senderUid;
			this.senderName = senderName == null ? "" : senderName;
			this.elements = elements;
			this.raw = raw;
		}

		@Nullable ElementInfo firstPicElement() {
			for (ElementInfo element : elements) if (element.picElement != null) return element;
			return null;
		}

		@Nullable ElementInfo firstPttElement() {
			for (ElementInfo element : elements) if (element.pttElement != null) return element;
			return null;
		}
	}

	private final ClassLoader loader;
	private final QQMediaProfile mediaProfile;
	private volatile Resolved resolved;
	private volatile boolean resolveAttempted;
	private volatile Object msgService;

	QQKernelBridge(@NonNull ClassLoader loader, @NonNull QQMediaProfile mediaProfile) {
		this.loader = loader;
		this.mediaProfile = mediaProfile;
	}

	boolean isAvailable() {
		return resolved() != null;
	}

	/** True when the runtime profile exposes the PTT element text and translation entry points. */
	boolean isVoiceTranscriptionAvailable() {
		Resolved r = resolved();
		return r != null && r.translatePtt2Text != null && r.pttText != null
				&& r.elementPttElement != null && r.pttTranslateStatus != null;
	}

	@Nullable
	private Resolved resolved() {
		Resolved current = resolved;
		if (current != null) return current;
		if (resolveAttempted) return null;
		synchronized (this) {
			if (resolved != null) return resolved;
			if (resolveAttempted) return null;
			resolveAttempted = true;
			try {
				resolved = new Resolved(loader, mediaProfile);
				Log.i(TAG, "bridge_ready profile=" + mediaProfile.label
						+ " voice=" + isVoiceTranscriptionAvailable());
			} catch (Throwable failure) {
				Log.w(TAG, "bridge_unavailable type=" + failure.getClass().getSimpleName()
						+ (failure.getMessage() != null ? " msg=" + failure.getMessage() : ""));
				resolved = null;
			}
			return resolved;
		}
	}

	@Nullable String currentSelfUid() {
		Resolved r = resolved();
		if (r == null) return null;
		try {
			final Object mobile = r.sMobileQQ.get(null);
			if (mobile == null) return null;
			final Object runtime = r.peekAppRuntime.invoke(mobile);
			if (runtime == null || !r.appRuntimeClass.isInstance(runtime)) return null;
			final Object value = r.getCurrentUid.invoke(runtime);
			return value instanceof String ? (String) value : null;
		} catch (Throwable failure) {
			Log.w(TAG, "self_uid_unavailable type=" + failure.getClass().getSimpleName());
			return null;
		}
	}

	@Nullable
	ContactInfo createContact(int chatType, String peerUid, String guildId) {
		Resolved r = resolved();
		if (r == null) return null;
		try {
			Object contact = r.contactCtor.newInstance();
			r.contactChatType.setInt(contact, chatType);
			r.contactPeerUid.set(contact, peerUid == null ? "" : peerUid);
			r.contactGuildId.set(contact, guildId == null ? "" : guildId);
			return new ContactInfo(chatType, peerUid, guildId, contact);
		} catch (Throwable failure) {
			Log.w(TAG, "contact_failed type=" + failure.getClass().getSimpleName());
			return null;
		}
	}

	@Nullable
	private Object msgService(Resolved r) {
		Object service = msgService;
		if (service != null) return service;
		synchronized (this) {
			if (msgService != null) return msgService;
			try {
				Object created = r.qrouteApi.invoke(null, r.msgServiceInterface);
				if (!r.kernelMsgInterface.isInstance(created)) created = null;
				if (created == null) created = fallbackKernelMsgService(r);
				if (created != null) msgService = created;
				return created;
			} catch (Throwable failure) {
				Log.w(TAG, "msg_service_unavailable type=" + failure.getClass().getSimpleName());
				return null;
			}
		}
	}

	@Nullable
	private static Object fallbackKernelMsgService(Resolved r) {
		try {
			Class<?> runtimeClass = Class.forName(r.profile.appRuntimeClass, false, r.loader);
			Object mobileQQ = r.mobileQQClass.getField("sMobileQQ").get(null);
			if (mobileQQ == null) return null;
			Object appRuntime = r.mobileQQClass.getMethod("peekAppRuntime").invoke(mobileQQ);
			if (appRuntime == null || !runtimeClass.isInstance(appRuntime)) return null;
			Object kernelService = runtimeClass.getMethod(r.profile.getRuntimeService, Class.class, String.class)
					.invoke(appRuntime, r.kernelServiceInterface, "");
			if (kernelService == null) return null;
			Object service = r.kernelServiceInterface.getMethod(r.profile.kernelGetMsgService).invoke(kernelService);
			return r.kernelMsgInterface.isInstance(service) ? service : null;
		} catch (Throwable failure) {
			return null;
		}
	}

	@Nullable
	MessageInfo findMessage(@NonNull ContactInfo contact, long msgId, long timeoutMs) {
		Resolved r = resolved();
		if (r == null || contact == null || msgId <= 0 || timeoutMs <= 0) return null;
		Object service = msgService(r);
		if (service == null) return null;
		final CountDownLatch latch = new CountDownLatch(1);
		final AtomicInteger code = new AtomicInteger(-1);
		final AtomicReference<List<?>> records = new AtomicReference<>();
		try {
			Object callback = newMessageCallback(r, latch, code, records);
			ArrayList<Long> ids = new ArrayList<>(1);
			ids.add(msgId);
			r.getMsgsByMsgId.invoke(service, contact.contact, ids, callback);
			if (!latch.await(Math.max(1, timeoutMs), TimeUnit.MILLISECONDS)) {
				Log.i(TAG, "msg_lookup_timeout");
				return null;
			}
			List<?> list = records.get();
			if (code.get() != 0 || list == null || list.isEmpty()) {
				Log.i(TAG, "msg_lookup_empty code=" + code.get() + " count=" + (list == null ? 0 : list.size()));
				return null;
			}
			MessageInfo message = parseMessage(r, list.get(0));
			if (message == null) {
				Log.i(TAG, "msg_lookup_parse_failed");
				return null;
			}
			return message;
		} catch (Throwable failure) {
			Log.w(TAG, "msg_lookup_failed type=" + failure.getClass().getSimpleName());
			return null;
		}
	}

	/**
	 * Fallback when a notification is built from RecentContactInfo without msgUniqueId: query the
	 * newest database rows for the conversation and let the caller pick the matching media element.
	 * No host database is accessed directly; only the profiled kernel API is used.
	 */
	@NonNull
	List<MessageInfo> findLatestMessages(@NonNull ContactInfo contact, int count, long timeoutMs) {
		Resolved r = resolved();
		final List<MessageInfo> out = new ArrayList<>();
		if (r == null || contact == null || timeoutMs <= 0) return out;
		Object service = msgService(r);
		if (service == null) return out;
		final CountDownLatch latch = new CountDownLatch(1);
		final AtomicInteger code = new AtomicInteger(-1);
		final AtomicReference<List<?>> records = new AtomicReference<>();
		try {
			Object callback = newMessageCallback(r, latch, code, records);
			r.getLatestDbMsgs.invoke(service, contact.contact, Math.max(1, Math.min(count, 10)), callback);
			if (!latch.await(Math.max(1, timeoutMs), TimeUnit.MILLISECONDS)) {
				Log.i(TAG, "latest_lookup_timeout");
				return out;
			}
			List<?> list = records.get();
			if (code.get() != 0 || list == null || list.isEmpty()) {
				Log.i(TAG, "latest_lookup_empty code=" + code.get() + " count=" + (list == null ? 0 : list.size()));
				return out;
			}
			for (Object raw : list) {
				MessageInfo message = parseMessage(r, raw);
				if (message != null) out.add(message);
			}
			return out;
		} catch (Throwable failure) {
			Log.w(TAG, "latest_lookup_failed type=" + failure.getClass().getSimpleName());
			return out;
		}
	}

	private Object newMessageCallback(Resolved r, CountDownLatch latch, AtomicInteger code,
			AtomicReference<List<?>> records) {
		return Proxy.newProxyInstance(loader, new Class<?>[]{r.msgOperateCallbackClass},
				(proxy, method, args) -> {
					if ("onResult".equals(method.getName()) && args != null && args.length >= 3) {
						if (args[0] instanceof Number) code.set(((Number) args[0]).intValue());
						if (args[2] instanceof List) records.set((List<?>) args[2]);
						latch.countDown();
						return null;
					}
					return defaultReturnValue(method);
				});
	}

	@Nullable
	static MessageInfo pickLatestWithPic(@NonNull List<MessageInfo> messages) {
		MessageInfo best = null;
		for (MessageInfo message : messages) {
			if (message.firstPicElement() == null) continue;
			if (best == null || isNewer(message, best)) best = message;
		}
		return best;
	}

	private static boolean isNewer(MessageInfo candidate, MessageInfo current) {
		if (candidate.msgTime != current.msgTime) return candidate.msgTime > current.msgTime;
		if (candidate.msgSeq != current.msgSeq) return candidate.msgSeq > current.msgSeq;
		return candidate.msgId > current.msgId;
	}

	@Nullable
	private MessageInfo parseMessage(Resolved r, Object record) {
		try {
			long msgId = longField(r.recordMsgId, record);
			long msgSeq = longField(r.recordMsgSeq, record);
			long msgTime = longField(r.recordMsgTime, record);
			int chatType = intField(r.recordChatType, record);
			String peerUid = stringField(r.recordPeerUid, record);
			String guildId = stringField(r.recordGuildId, record);
			String senderUid = stringField(r.recordSenderUid, record);
			String senderName = nonNull(stringField(r.recordSendRemarkName, record));
			if (senderName.isEmpty()) senderName = nonNull(stringField(r.recordSendNickName, record));
			if (senderName.isEmpty()) senderName = nonNull(stringField(r.recordSendMemberName, record));
			if (senderName.isEmpty()) senderName = nonNull(stringField(r.recordPeerName, record));
			Object rawElements = r.recordElements.get(record);
			List<ElementInfo> elements = new ArrayList<>();
			if (rawElements instanceof List) {
				for (Object rawElement : (List<?>) rawElements) {
					if (rawElement == null) continue;
					Object ptt = null;
					if (r.elementPttElement != null) {
						try { ptt = r.elementPttElement.get(rawElement); } catch (Throwable ignored) {}
					}
					elements.add(new ElementInfo(
							longField(r.elementElementId, rawElement),
							intField(r.elementElementType, rawElement),
							rawElement,
							r.elementPicElement.get(rawElement),
							ptt));
				}
			}
			return new MessageInfo(msgId, msgSeq, msgTime, chatType, peerUid, guildId, senderUid,
					senderName, elements, record);
		} catch (Throwable failure) {
			Log.w(TAG, "parse_message_failed type=" + failure.getClass().getSimpleName());
			return null;
		}
	}

	/** Extracts the plain text from the first text element of a message; null when unavailable. */
	@Nullable String textContent(@NonNull MessageInfo message) {
		Resolved r = resolved();
		if (r == null || message.elements.isEmpty()) return null;
		try {
			for (ElementInfo element : message.elements) {
				if (element.elementType != 1) continue;
				final Object textElement = r.elementTextElement.get(element.raw);
				if (textElement == null) continue;
				final Object content = r.textElementContent.get(textElement);
				if (content instanceof String && !((String) content).isEmpty()) {
					return (String) content;
				}
			}
		} catch (Throwable failure) {
			Log.w(TAG, "text_extract_failed type=" + failure.getClass().getSimpleName());
		}
		return null;
	}

	/** True when the message carries a PTT element (voice message). */
	boolean hasPtt(@NonNull MessageInfo message) {
		return message.firstPttElement() != null;
	}

	/**
	 * Returns the cached/transcribed text of a PTT element only when QQ marks translation successful.
	 * Never logs the content.
	 */
	@Nullable String pttText(@NonNull MessageInfo message) {
		Resolved r = resolved();
		if (r == null || r.pttText == null) return null;
		ElementInfo element = message.firstPttElement();
		if (element == null || element.pttElement == null) return null;
		try {
			if (r.pttTranslateStatus != null) {
				Object status = r.pttTranslateStatus.get(element.pttElement);
				if (!(status instanceof Number)
						|| ((Number) status).intValue() != QQMediaProfile.PTT_TRANSLATE_STATUS_SUCCESS) {
					return null;
				}
			}
			Object value = r.pttText.get(element.pttElement);
			if (value instanceof String && !((String) value).isEmpty()) return (String) value;
		} catch (Throwable ignored) {}
		return null;
	}

	/** True when QQ already reports the PTT translation succeeded. */
	boolean pttTranslationSucceeded(@NonNull MessageInfo message) {
		Resolved r = resolved();
		ElementInfo element = message.firstPttElement();
		if (r == null || element == null || element.pttElement == null || r.pttTranslateStatus == null) return false;
		try {
			Object status = r.pttTranslateStatus.get(element.pttElement);
			return status instanceof Number
					&& ((Number) status).intValue() == QQMediaProfile.PTT_TRANSLATE_STATUS_SUCCESS;
		} catch (Throwable ignored) {
			return false;
		}
	}

	interface PttCallback { void onResult(boolean ok); }

	/** Asks QQ's own kernel to translate a received PTT message. Never logs content. */
	boolean requestPttTranscription(@NonNull ContactInfo contact, @NonNull MessageInfo message,
			@NonNull ElementInfo element, @Nullable PttCallback callback) {
		Resolved r = resolved();
		if (r == null || r.translatePtt2Text == null || element.pttElement == null) return false;
		Object service = msgService(r);
		if (service == null) return false;
		try {
			int autoConvert = 0;
			boolean canConvert = true;
			if (r.pttAutoConvertText != null) {
				Object value = r.pttAutoConvertText.get(element.pttElement);
				if (value instanceof Number) autoConvert = ((Number) value).intValue();
			}
			if (r.pttCanConvertText != null) {
				Object value = r.pttCanConvertText.getBoolean(element.pttElement);
				if (value instanceof Boolean) canConvert = (Boolean) value;
			}
			Log.i(TAG, "ptt_capability autoConvert=" + (autoConvert > 0) + " canConvert=" + canConvert);
			Object proxy = Proxy.newProxyInstance(loader, new Class<?>[]{r.operateCallbackClass},
					(proxyObj, method, args) -> {
						if ("onResult".equals(method.getName()) && args != null && args.length >= 1
								&& args[0] instanceof Number) {
							int code = ((Number) args[0]).intValue();
							Log.i(TAG, "ptt_translate_result code=" + code + " hasMessage="
									+ (args.length >= 2 && args[1] instanceof String
									&& !((String) args[1]).isEmpty()));
							if (callback != null) callback.onResult(code == 0);
						}
						return defaultReturnValue(method);
					});
			r.translatePtt2Text.invoke(service, message.msgId, contact.contact, element.raw, proxy);
			Log.i(TAG, "ptt_translate_requested");
			return true;
		} catch (Throwable failure) {
			Log.w(TAG, "ptt_translate_failed type=" + failure.getClass().getSimpleName());
			return false;
		}
	}

	/** Builds QQ's deterministic local path for a non-original thumbnail tier. */
	@Nullable
	String assembleImagePath(@NonNull ContactInfo contact, @NonNull MessageInfo message,
			@NonNull ElementInfo element, int thumbSize) {
		Resolved r = resolved();
		if (r == null || element.picElement == null) return null;
		Object service = msgService(r);
		if (service == null) return null;
		try {
			Object pic = element.picElement;
			Object info = r.pathInfoCtor.newInstance();
			r.pathInfoElementType.setInt(info, QQMediaProfile.PIC_ELEMENT_TYPE);
			r.pathInfoElementSubType.setInt(info, intField(r.picSubType, pic));
			r.pathInfoMd5HexStr.set(info, nonNull(stringField(r.picMd5HexStr, pic)));
			r.pathInfoFileName.set(info, nonNull(stringField(r.picFileName, pic)));
			r.pathInfoDownloadType.setInt(info, QQMediaProfile.IMAGE_DOWNLOAD_TYPE_THUMB);
			r.pathInfoThumbSize.setInt(info, thumbSize);
			Object context = r.picImportRichMediaContext.get(pic);
			r.pathInfoImportRichMediaContext.set(info, context instanceof byte[] ? (byte[]) context : null);
			r.pathInfoFileUuid.set(info, nonNull(stringField(r.picFileUuid, pic)));
			r.pathInfoNeedCreate.setBoolean(info, false);
			Object inApp = r.picIsInApplicationDataPath.get(pic);
			if (inApp instanceof Boolean) r.pathInfoIsInApplicationDataPath.set(info, inApp);
			Object path = r.assembleRichMediaFilePath.invoke(service, info);
			return path instanceof String && !((String) path).isEmpty() ? (String) path : null;
		} catch (Throwable failure) {
			Log.w(TAG, "assemble_path_failed type=" + failure.getClass().getSimpleName());
			return null;
		}
	}

	/** Starts a non-original thumbnail download. Returns the request token for cancellation. */
	@Nullable
	Object requestImageDownload(@NonNull ContactInfo contact, @NonNull MessageInfo message,
			@NonNull ElementInfo element, int thumbSize) {
		Resolved r = resolved();
		if (r == null || element.picElement == null) return null;
		Object service = msgService(r);
		if (service == null) return null;
		try {
			Object req = r.richReqCtor.newInstance();
			r.reqMsgId.setLong(req, message.msgId);
			r.reqPeerUid.set(req, message.peerUid.isEmpty() ? contact.peerUid : message.peerUid);
			r.reqChatType.setInt(req, message.chatType > 0 ? message.chatType : contact.chatType);
			r.reqElementId.setLong(req, element.elementId);
			r.reqDownloadType.setInt(req, QQMediaProfile.IMAGE_DOWNLOAD_TYPE_THUMB);
			r.reqThumbSize.setInt(req, thumbSize);
			r.reqDownSourceType.setInt(req, QQMediaProfile.IMAGE_DOWN_SOURCE_TYPE);
			r.reqTriggerType.setInt(req, QQMediaProfile.IMAGE_TRIGGER_TYPE);
			r.getRichMediaElement.invoke(service, req);
			Log.i(TAG, "image_fetch_requested thumb=" + thumbSize);
			return req;
		} catch (Throwable failure) {
			Log.w(TAG, "image_fetch_failed type=" + failure.getClass().getSimpleName());
			return null;
		}
	}

	interface RecallCallback {
		void onResult(int code);
	}

	boolean recallMessage(@Nullable ContactInfo contact, long msgId, @Nullable RecallCallback callback) {
		Resolved r = resolved();
		if (r == null || contact == null || msgId <= 0) return false;
		Object service = msgService(r);
		if (service == null) return false;
		try {
			final Object proxy = callback == null ? null : Proxy.newProxyInstance(loader,
					new Class<?>[]{r.operateCallbackClass}, (p, method, args) -> {
						if ("onResult".equals(method.getName()) && args != null && args.length >= 1
								&& args[0] instanceof Number) {
							callback.onResult(((Number) args[0]).intValue());
						}
						return defaultReturnValue(method);
					});
			r.recallMsg.invoke(service, contact.contact, msgId, proxy);
			return true;
		} catch (Throwable failure) {
			Log.w(TAG, "recall_failed type=" + failure.getClass().getSimpleName());
			return false;
		}
	}

	void cancelImageDownload(@Nullable Object request) {
		if (request == null) return;
		Resolved r = resolved();
		if (r == null) return;
		Object service = msgService(r);
		if (service == null) return;
		try {
			r.cancelGetRichMediaElement.invoke(service, request);
		} catch (Throwable ignored) {}
	}

	@Nullable
	private static Object defaultReturnValue(Method method) {
		Class<?> type = method.getReturnType();
		if (type == boolean.class) return Boolean.FALSE;
		if (type == int.class) return 0;
		if (type == long.class) return 0L;
		if (type == float.class) return 0f;
		if (type == double.class) return 0d;
		return null;
	}

	private static String nonNull(@Nullable String value) {
		return value == null ? "" : value;
	}

	private static int intField(Field field, Object target) throws IllegalAccessException {
		return field.getInt(target);
	}

	private static long longField(Field field, Object target) throws IllegalAccessException {
		return field.getLong(target);
	}

	private static String stringField(Field field, Object target) throws IllegalAccessException {
		Object value = field.get(target);
		return value instanceof String ? (String) value : null;
	}

	private static Field field(Class<?> type, String name) throws NoSuchFieldException {
		for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
			try {
				Field f = c.getDeclaredField(name);
				f.setAccessible(true);
				return f;
			} catch (NoSuchFieldException ignored) {}
		}
		throw new NoSuchFieldException(type.getName() + "." + name);
	}

	private static void requireField(Class<?> type, String name) throws NoSuchFieldException {
		field(type, name);
	}

	private static void requireMethod(Class<?> type, String name, Class<?>... params) throws NoSuchMethodException {
		Method method = type.getMethod(name, params);
		method.setAccessible(true);
	}

	private static final class Resolved {
		final ClassLoader loader;
		final QQMediaProfile profile;
		final Class<?> msgServiceInterface;
		final Class<?> kernelMsgInterface;
		final Class<?> kernelServiceInterface;
		final Class<?> contactClass;
		final Class<?> msgRecordClass;
		final Class<?> msgElementClass;
		final Class<?> msgOperateCallbackClass;
		final Class<?> operateCallbackClass;
		final Class<?> picElementClass;
		final Class<?> textElementClass;
		final Class<?> richReqClass;
		final Class<?> pathInfoClass;
		Class<?> pttElementClass;
		final Class<?> mobileQQClass;
		final Class<?> appRuntimeClass;
		final Field sMobileQQ;
		final Method qrouteApi;
		final Method peekAppRuntime;
		final Method getCurrentUid;
		final Method getMsgsByMsgId;
		final Method getLatestDbMsgs;
		final Method getRichMediaElement;
		final Method cancelGetRichMediaElement;
		final Method assembleRichMediaFilePath;
		final Method recallMsg;
		Method translatePtt2Text;

		final java.lang.reflect.Constructor<?> contactCtor;
		final java.lang.reflect.Constructor<?> richReqCtor;
		final java.lang.reflect.Constructor<?> pathInfoCtor;

		final Field contactChatType, contactPeerUid, contactGuildId;
		final Field recordMsgId, recordMsgSeq, recordMsgTime, recordChatType, recordPeerUid,
				recordGuildId, recordSenderUid, recordSendRemarkName, recordSendNickName,
				recordSendMemberName, recordPeerName, recordElements;
		final Field elementElementId, elementElementType, elementPicElement, elementTextElement;
		final Field textElementContent;
		final Field picThumbPath, picMd5HexStr, picFileName, picFileUuid, picSubType,
				picImportRichMediaContext, picIsInApplicationDataPath, picFileSize, picWidth, picHeight;
		Field elementPttElement, pttText, pttTranslateStatus, pttAutoConvertText, pttCanConvertText;
		final Field reqMsgId, reqPeerUid, reqChatType, reqElementId, reqDownloadType, reqThumbSize,
				reqDownSourceType, reqTriggerType;
		final Field pathInfoElementType, pathInfoElementSubType, pathInfoMd5HexStr, pathInfoFileName,
				pathInfoDownloadType, pathInfoThumbSize, pathInfoImportRichMediaContext,
				pathInfoFileUuid, pathInfoNeedCreate, pathInfoIsInApplicationDataPath;

		Resolved(ClassLoader loader, QQMediaProfile profile) throws Exception {
			this.loader = loader;
			this.profile = profile;
			Class<?> qroute = load(profile.qrouteClass);
			qrouteApi = qroute.getMethod(profile.qrouteApi, Class.class);
			msgServiceInterface = load(profile.msgServiceInterface);
			kernelMsgInterface = load(profile.kernelMsgInterface);
			kernelServiceInterface = load(profile.kernelServiceInterface);
			contactClass = load(profile.contactClass);
			msgRecordClass = load(profile.msgRecordClass);
			msgElementClass = load(profile.msgElementClass);
			msgOperateCallbackClass = load(profile.msgOperateCallbackClass);
			operateCallbackClass = load(profile.operateCallbackClass);
			picElementClass = load(profile.picElementClass);
			textElementClass = load(profile.textElementClass);
			richReqClass = load(profile.richMediaElementGetReqClass);
			pathInfoClass = load(profile.richMediaFilePathInfoClass);
			mobileQQClass = load(profile.mobileQQClass);
			appRuntimeClass = load(profile.appRuntimeClass);
			sMobileQQ = mobileQQClass.getField("sMobileQQ");
			peekAppRuntime = mobileQQClass.getMethod("peekAppRuntime");
			getCurrentUid = appRuntimeClass.getMethod(profile.appRuntimeCurrentUid);
			if (getCurrentUid.getReturnType() != String.class
					|| getCurrentUid.getParameterCount() != 0) {
				throw new NoSuchMethodException("AppRuntime.getCurrentUid");
			}

			contactCtor = contactClass.getDeclaredConstructor();
			contactCtor.setAccessible(true);
			richReqCtor = richReqClass.getDeclaredConstructor();
			richReqCtor.setAccessible(true);
			pathInfoCtor = pathInfoClass.getDeclaredConstructor();
			pathInfoCtor.setAccessible(true);

			requireMethod(kernelMsgInterface, profile.getMsgsByMsgId, contactClass, ArrayList.class,
					msgOperateCallbackClass);
			requireMethod(kernelMsgInterface, profile.getLatestDbMsgs, contactClass, int.class,
					msgOperateCallbackClass);
			requireMethod(kernelMsgInterface, profile.getRichMediaElement, richReqClass);
			requireMethod(kernelMsgInterface, profile.cancelGetRichMediaElement, richReqClass);
			requireMethod(kernelMsgInterface, profile.assembleRichMediaFilePath, pathInfoClass);
			requireMethod(kernelMsgInterface, profile.recallMsg, contactClass, long.class,
					operateCallbackClass);
			requireMethod(kernelServiceInterface, profile.kernelGetMsgService);

			getMsgsByMsgId = kernelMsgInterface.getMethod(profile.getMsgsByMsgId, contactClass,
					ArrayList.class, msgOperateCallbackClass);
			getLatestDbMsgs = kernelMsgInterface.getMethod(profile.getLatestDbMsgs, contactClass,
					int.class, msgOperateCallbackClass);
			getRichMediaElement = kernelMsgInterface.getMethod(profile.getRichMediaElement, richReqClass);
			cancelGetRichMediaElement = kernelMsgInterface.getMethod(profile.cancelGetRichMediaElement, richReqClass);
			assembleRichMediaFilePath = kernelMsgInterface.getMethod(profile.assembleRichMediaFilePath, pathInfoClass);
			recallMsg = kernelMsgInterface.getMethod(profile.recallMsg, contactClass, long.class,
					operateCallbackClass);

			contactChatType = field(contactClass, profile.contactChatType);
			contactPeerUid = field(contactClass, profile.contactPeerUid);
			contactGuildId = field(contactClass, profile.contactGuildId);

			recordMsgId = field(msgRecordClass, profile.recordMsgId);
			recordMsgSeq = field(msgRecordClass, profile.recordMsgSeq);
			recordMsgTime = field(msgRecordClass, profile.recordMsgTime);
			recordChatType = field(msgRecordClass, profile.recordChatType);
			recordPeerUid = field(msgRecordClass, profile.recordPeerUid);
			recordGuildId = field(msgRecordClass, profile.recordGuildId);
			recordSenderUid = field(msgRecordClass, profile.recordSenderUid);
			recordSendRemarkName = field(msgRecordClass, profile.recordSendRemarkName);
			recordSendNickName = field(msgRecordClass, profile.recordSendNickName);
			recordSendMemberName = field(msgRecordClass, profile.recordSendMemberName);
			recordPeerName = field(msgRecordClass, profile.recordPeerName);
			recordElements = field(msgRecordClass, profile.recordElements);

			elementElementId = field(msgElementClass, profile.elementElementId);
			elementElementType = field(msgElementClass, profile.elementElementType);
			elementPicElement = field(msgElementClass, profile.elementPicElement);
			elementTextElement = field(msgElementClass, profile.elementTextElement);
			textElementContent = field(textElementClass, profile.textElementContent);

			picThumbPath = field(picElementClass, profile.picThumbPath);
			picMd5HexStr = field(picElementClass, profile.picMd5HexStr);
			picFileName = field(picElementClass, profile.picFileName);
			picFileUuid = field(picElementClass, profile.picFileUuid);
			picSubType = field(picElementClass, profile.picSubType);
			picImportRichMediaContext = field(picElementClass, profile.picImportRichMediaContext);
			picIsInApplicationDataPath = field(picElementClass, profile.picIsInApplicationDataPath);
			picFileSize = field(picElementClass, profile.picFileSize);
			picWidth = field(picElementClass, profile.picWidth);
			picHeight = field(picElementClass, profile.picHeight);

			try {
				pttElementClass = load(profile.pttElementClass);
				elementPttElement = field(msgElementClass, profile.elementPttElement);
				pttText = field(pttElementClass, profile.pttElementText);
				pttTranslateStatus = field(pttElementClass, profile.pttElementTranslateStatus);
				pttAutoConvertText = field(pttElementClass, profile.pttElementAutoConvertText);
				pttCanConvertText = field(pttElementClass, profile.pttElementCanConvertText);
				translatePtt2Text = kernelMsgInterface.getMethod(profile.translatePtt2Text, long.class,
						contactClass, msgElementClass, operateCallbackClass);
			} catch (Throwable ignored) {
				elementPttElement = null;
				pttText = null;
				pttTranslateStatus = null;
				pttAutoConvertText = null;
				pttCanConvertText = null;
				translatePtt2Text = null;
			}

			reqMsgId = field(richReqClass, profile.reqMsgId);
			reqPeerUid = field(richReqClass, profile.reqPeerUid);
			reqChatType = field(richReqClass, profile.reqChatType);
			reqElementId = field(richReqClass, profile.reqElementId);
			reqDownloadType = field(richReqClass, profile.reqDownloadType);
			reqThumbSize = field(richReqClass, profile.reqThumbSize);
			reqDownSourceType = field(richReqClass, profile.reqDownSourceType);
			reqTriggerType = field(richReqClass, profile.reqTriggerType);

			pathInfoElementType = field(pathInfoClass, profile.pathInfoElementType);
			pathInfoElementSubType = field(pathInfoClass, profile.pathInfoElementSubType);
			pathInfoMd5HexStr = field(pathInfoClass, profile.pathInfoMd5HexStr);
			pathInfoFileName = field(pathInfoClass, profile.pathInfoFileName);
			pathInfoDownloadType = field(pathInfoClass, profile.pathInfoDownloadType);
			pathInfoThumbSize = field(pathInfoClass, profile.pathInfoThumbSize);
			pathInfoImportRichMediaContext = field(pathInfoClass, profile.pathInfoImportRichMediaContext);
			pathInfoFileUuid = field(pathInfoClass, profile.pathInfoFileUuid);
			pathInfoNeedCreate = field(pathInfoClass, profile.pathInfoNeedCreate);
			pathInfoIsInApplicationDataPath = field(pathInfoClass, profile.pathInfoIsInApplicationDataPath);
		}

		private Class<?> load(String name) throws ClassNotFoundException {
			return Class.forName(name, false, loader);
		}
	}
}
