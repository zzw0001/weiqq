package com.oasisfeng.nevo.decorators.wechat;

import android.content.SharedPreferences;
import android.util.Log;

import com.oasisfeng.nevo.xposed.compat.XC_MethodHook;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.LinkedHashSet;

import io.github.imnotify.core.adapter.AdapterContext;
import io.github.imnotify.core.config.ModuleSettings;

/**
 * Auto-translates received voice messages inside the WeChat chat UI (wcx AutoSpeechToText).
 * 8.0.80 anchors: nm5.g.h onBindView -> wk5.d chatting context -> manager.c.a(qk5.n2) transform API
 * -> w0(f9, boolean, int, int, int) / compatible void method (MsgInfo, boolean, int...).
 */
final class ChatVoiceToTextHook {
	private static final String TAG = "WeChat.Enhance";
	private static final String ADAPTER_CLASS = "nm5.g";
	private static final String MSG_CLASS = "com.tencent.mm.storage.f9";
	private static final String CONTEXT_CLASS = "wk5.d";
	private static final String API_MANAGER_CLASS = "com.tencent.mm.ui.chatting.manager.c";
	private static final String TRANSFORM_API_CLASS = "qk5.n2";
	private static final int VOICE_TYPE = 34;
	private static final int MAX_MEMORY = 128;
	private static final LinkedHashSet<Long> PROCESSED = new LinkedHashSet<>();

	private ChatVoiceToTextHook() {}

	static void install(AdapterContext context, SharedPreferences preferences, String key) throws Throwable {
		final ClassLoader loader = context.classLoader;
		final Class<?> adapterClass = Class.forName(ADAPTER_CLASS, false, loader);
		final Class<?> holderClass = Class.forName("qw5.s0", false, loader);
		final Class<?> itemClass = Class.forName("qw5.c", false, loader);
		final Method onBind = adapterClass.getDeclaredMethod("h", holderClass, itemClass, int.class, int.class, boolean.class, java.util.List.class);
		onBind.setAccessible(true);
		final Class<?> msgClass = Class.forName(MSG_CLASS, false, loader);
		final Field contextField = findField(adapterClass, CONTEXT_CLASS);
		final Field adapterField = findField(adapterClass, "com.tencent.mm.ui.chatting.adapter.k");
		final Method getType = msgClass.getMethod("getType");
		final Method getMsgId = msgClass.getMethod("getMsgId");
		final Class<?> contextClass = Class.forName(CONTEXT_CLASS, false, loader);
		final Class<?> managerClass = Class.forName(API_MANAGER_CLASS, false, loader);
		final Field apiManagerField = findField(contextClass, API_MANAGER_CLASS);
		if (apiManagerField == null) throw new NoSuchFieldException("apiManager field in " + CONTEXT_CLASS);
		final Method getApi = managerClass.getDeclaredMethod("a", Class.class);
		getApi.setAccessible(true);
		final Class<?> apiInterface = Class.forName(TRANSFORM_API_CLASS, false, loader);

		XposedBridge.hookMethod(onBind, new XC_MethodHook() {
			@Override protected void afterHookedMethod(MethodHookParam param) {
				if (!ModuleSettings.readBoolean(preferences, key)) return;
				try {
					final Object msg = findMsg(param, msgClass, adapterField, param.thisObject);
					if (msg == null) return;
					final int type = ((Number) getType.invoke(msg)).intValue() & 0xFFFF;
					if (type != VOICE_TYPE) return;
					final long msgId = ((Number) getMsgId.invoke(msg)).longValue();
					if (!remember(msgId)) return;
					if (contextField == null) return;
					final Object chattingContext = contextField.get(param.thisObject);
					if (chattingContext == null) return;
					final Object manager = apiManagerField.get(chattingContext);
					if (manager == null) return;
					final Object api = getApi.invoke(manager, apiInterface);
					if (api == null) return;
					final Method transform = findTransformMethod(api.getClass(), msgClass);
					if (transform == null) {
						Log.w(TAG, "voice_to_text transform method missing in " + api.getClass().getName());
						return;
					}
					final Object[] callArgs = new Object[transform.getParameterCount()];
					callArgs[0] = msg;
					callArgs[1] = Boolean.TRUE;
					callArgs[2] = -1;
					for (int i = 3; i < callArgs.length; i++) callArgs[i] = 0;
					transform.setAccessible(true);
					transform.invoke(api, callArgs);
					Log.i(TAG, "voice_to_text requested msgId=" + msgId);
				} catch (Throwable failure) {
					Log.w(TAG, "voice_to_text failed type=" + failure.getClass().getSimpleName()
							+ (failure.getCause() != null ? " cause=" + failure.getCause().getClass().getSimpleName() : ""));
				}
			}
		});
		Log.i(TAG, "voice_to_text hooked=" + ADAPTER_CLASS + ".h");
	}

	private static Field findField(Class<?> clazz, String typeName) {
		try {
			final ClassLoader loader = clazz.getClassLoader();
			final Class<?> target = Class.forName(typeName, false, loader);
			for (Class<?> current = clazz; current != null && current != Object.class; current = current.getSuperclass()) {
				for (Field field : current.getDeclaredFields()) {
					if (target.isAssignableFrom(field.getType())) {
						field.setAccessible(true);
						return field;
					}
				}
			}
		} catch (Throwable ignored) {}
		return null;
	}

	private static Object findMsg(XC_MethodHook.MethodHookParam param, Class<?> msgClass, Field adapterField, Object adapter) {
		try {
			if (param.args.length > 1 && param.args[1] != null) {
				final Object found = findMsgRecursive(param.args[1], msgClass, 2);
				if (found != null) return found;
			}
			if (adapterField != null && param.args.length > 2 && param.args[2] instanceof Integer) {
				final Object dataAdapter = adapterField.get(adapter);
				if (dataAdapter != null) {
					for (Method m : dataAdapter.getClass().getMethods()) {
						if (!"getItem".equals(m.getName()) || m.getParameterCount() != 1 || m.getParameterTypes()[0] != int.class) continue;
						return m.invoke(dataAdapter, param.args[2]);
					}
				}
			}
		} catch (Throwable ignored) {}
		return null;
	}

	private static Object findMsgRecursive(Object value, Class<?> msgClass, int depth) {
		if (value == null) return null;
		if (msgClass.isInstance(value)) return value;
		if (depth <= 0) return null;
		for (Class<?> current = value.getClass(); current != null && current != Object.class; current = current.getSuperclass()) {
			for (Field field : current.getDeclaredFields()) {
				if (field.getType().isPrimitive()) continue;
				try {
					field.setAccessible(true);
					final Object nested = field.get(value);
					final Object found = findMsgRecursive(nested, msgClass, depth - 1);
					if (found != null) return found;
				} catch (Throwable ignored) {}
			}
		}
		return null;
	}

	private static Method findTransformMethod(Class<?> apiClass, Class<?> msgClass) {
		for (Method method : apiClass.getMethods()) {
			if (method.getReturnType() != void.class) continue;
			final Class<?>[] params = method.getParameterTypes();
			if (params.length < 4 || params.length > 6) continue;
			if (params[0] != msgClass || params[1] != boolean.class) continue;
			boolean restInts = true;
			for (int i = 2; i < params.length; i++) if (params[i] != int.class) { restInts = false; break; }
			if (restInts) return method;
		}
		return null;
	}

	private static synchronized boolean remember(long msgId) {
		if (!PROCESSED.add(msgId)) return false;
		while (PROCESSED.size() > MAX_MEMORY) {
			final java.util.Iterator<Long> it = PROCESSED.iterator();
			if (it.hasNext()) { it.next(); it.remove(); }
		}
		return true;
	}
}
