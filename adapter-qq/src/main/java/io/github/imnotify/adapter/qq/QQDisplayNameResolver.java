package io.github.imnotify.adapter.qq;

import androidx.annotation.Nullable;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Resolves a contact/group member display name (remark preferred, then nickname) from QQ's
 * synchronous kernel profile cache. Verified on QQ 9.2.70/13350:
 * MobileQQ.peekAppRuntime().getRuntimeService(IKernelService) -> getWrapperSession() ->
 * getProfileService().getCoreInfo(module, uidList) -> CoreInfo.getRemark()/getNick().
 * Every reflection anchor is validated before use; failures return empty and callers keep their
 * existing fallback. Names are cached only in memory (bounded) and never logged.
 */
final class QQDisplayNameResolver {
	private static final int MAX_CACHE = 128;

	private final Field sMobileQQ;
	private final Method peekAppRuntime, getRuntimeService, getWrapperSession, getProfileService,
			getCoreInfo, getRemark, getNick;
	private final Class<?> kernelServiceClass;
	private final LinkedHashMap<String, String> cache = new LinkedHashMap<String, String>(16, 0.75f,
			true) {
		@Override protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
			return size() > MAX_CACHE;
		}
	};

	private QQDisplayNameResolver(Field sMobileQQ, Method peekAppRuntime,
			Method getRuntimeService, Method getWrapperSession, Method getProfileService,
			Method getCoreInfo, Method getRemark, Method getNick, Class<?> kernelServiceClass) {
		this.sMobileQQ = sMobileQQ;
		this.peekAppRuntime = peekAppRuntime;
		this.getRuntimeService = getRuntimeService;
		this.getWrapperSession = getWrapperSession;
		this.getProfileService = getProfileService;
		this.getCoreInfo = getCoreInfo;
		this.getRemark = getRemark;
		this.getNick = getNick;
		this.kernelServiceClass = kernelServiceClass;
	}

	@Nullable static QQDisplayNameResolver create(ClassLoader loader) {
		try {
			final Class<?> mobileQQ = Class.forName(
					QQEnhanceProfile.TARGET_MOBILE_QQ, false, loader);
			final Class<?> appRuntime = Class.forName("mqq.app.AppRuntime", false, loader);
			final Class<?> kernelServiceClass = Class.forName(
					QQEnhanceProfile.TARGET_KERNEL_SERVICE, false, loader);
			final Class<?> wrapperSessionClass = Class.forName(
					QQEnhanceProfile.TARGET_WRAPPER_SESSION, false, loader);
			final Class<?> profileServiceClass = Class.forName(
					QQEnhanceProfile.TARGET_KERNEL_PROFILE_SERVICE, false, loader);
			final Class<?> coreInfoClass = Class.forName(
					QQEnhanceProfile.TARGET_CORE_INFO, false, loader);

			final Field sMobileQQ = mobileQQ.getField("sMobileQQ");
			final Method peekAppRuntime = mobileQQ.getMethod("peekAppRuntime");
			final Method getRuntimeService = appRuntime.getMethod("getRuntimeService",
					Class.class, String.class);
			final Method getWrapperSession = kernelServiceClass.getMethod("getWrapperSession");
			if (!wrapperSessionClass.isAssignableFrom(getWrapperSession.getReturnType())) {
				throw new NoSuchMethodException("IKernelService.getWrapperSession");
			}
			final Method getProfileService = wrapperSessionClass.getMethod("getProfileService");
			if (!profileServiceClass.isAssignableFrom(getProfileService.getReturnType())) {
				throw new NoSuchMethodException("IQQNTWrapperSession.getProfileService");
			}
			final Method getCoreInfo = profileServiceClass.getMethod("getCoreInfo",
					String.class, ArrayList.class);
			if (!Map.class.isAssignableFrom(getCoreInfo.getReturnType())) {
				throw new NoSuchMethodException("IKernelProfileService.getCoreInfo");
			}
			final Method getRemark = coreInfoClass.getMethod("getRemark");
			if (getRemark.getReturnType() != String.class) {
				throw new NoSuchMethodException("CoreInfo.getRemark");
			}
			final Method getNick = coreInfoClass.getMethod("getNick");
			if (getNick.getReturnType() != String.class) {
				throw new NoSuchMethodException("CoreInfo.getNick");
			}
			return new QQDisplayNameResolver(sMobileQQ, peekAppRuntime, getRuntimeService,
					getWrapperSession, getProfileService, getCoreInfo, getRemark, getNick,
					kernelServiceClass);
		} catch (Throwable failure) {
			return null;
		}
	}

	@Nullable String lookup(@Nullable String uid) {
		if (uid == null || uid.isEmpty()) return "";
		synchronized (cache) {
			final String cached = cache.get(uid);
			if (cached != null) return cached;
		}
		try {
			final Object mobile = sMobileQQ.get(null);
			if (mobile == null) return "";
			final Object runtime = peekAppRuntime.invoke(mobile);
			if (runtime == null) return "";
			final Object kernelService = getRuntimeService.invoke(runtime, kernelServiceClass, "");
			if (kernelService == null) return "";
			final Object session = getWrapperSession.invoke(kernelService);
			if (session == null) return "";
			final Object profileService = getProfileService.invoke(session);
			if (profileService == null) return "";
			final ArrayList<String> uids = new ArrayList<>(1);
			uids.add(uid);
			final Object result = getCoreInfo.invoke(profileService, "ImNotify", uids);
			if (!(result instanceof Map)) return "";
			final Map<?, ?> map = (Map<?, ?>) result;
			Object core = map.get(uid);
			if (core == null && !map.isEmpty()) core = map.values().iterator().next();
			if (core == null) return "";
			final Object remark = getRemark.invoke(core);
			String name = remark instanceof String ? ((String) remark).trim() : "";
			if (name.isEmpty()) {
				final Object nick = getNick.invoke(core);
				name = nick instanceof String ? ((String) nick).trim() : "";
			}
			if (!name.isEmpty()) {
				synchronized (cache) {
					cache.put(uid, name);
				}
			}
			return name;
		} catch (Throwable failure) {
			return "";
		}
	}
}
