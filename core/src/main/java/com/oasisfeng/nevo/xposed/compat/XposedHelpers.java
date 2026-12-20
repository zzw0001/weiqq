package com.oasisfeng.nevo.xposed.compat;

import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class XposedHelpers {
	private static final ReferenceQueue<Object> FIELD_QUEUE = new ReferenceQueue<>();
	private static final Map<WeakIdentityKey, Map<String, Object>> ADDITIONAL_FIELDS = new HashMap<>();
	private static final ConcurrentHashMap<Class<?>, ConcurrentHashMap<String, Field>> FIELD_CACHE = new ConcurrentHashMap<>();

	private static final class WeakIdentityKey extends WeakReference<Object> {
		private final int hash;

		WeakIdentityKey(Object referent, ReferenceQueue<Object> queue) {
			super(referent, queue);
			this.hash = System.identityHashCode(referent);
		}

		@Override public int hashCode() { return hash; }

		@Override public boolean equals(Object other) {
			if (this == other) return true;
			if (!(other instanceof WeakIdentityKey)) return false;
			Object target = get();
			return target != null && target == ((WeakIdentityKey) other).get();
		}
	}

	private XposedHelpers() {}

	private static void expungeStaleFields() {
		for (Object stale; (stale = FIELD_QUEUE.poll()) != null; ) ADDITIONAL_FIELDS.remove(stale);
	}

	public static Class<?> findClass(String className, ClassLoader classLoader) {
		try {
			return Class.forName(className, false, classLoader);
		} catch (ClassNotFoundException e) {
			throw new ClassNotFoundError(e);
		}
	}

	public static Method findMethodExact(Class<?> clazz, String methodName, Class<?>... parameterTypes) {
		for (Class<?> current = clazz; current != null; current = current.getSuperclass()) {
			try {
				Method method = current.getDeclaredMethod(methodName, parameterTypes);
				method.setAccessible(true);
				return method;
			} catch (NoSuchMethodException ignored) {}
		}
		throw new NoSuchMethodError(clazz.getName() + "." + methodName);
	}

	public static Object findAndHookMethod(Class<?> clazz, String methodName, Object... parameterTypesAndCallback) {
		ParsedHook parsed = parseHook(parameterTypesAndCallback);
		return XposedBridge.hookMethod(findMethodExact(clazz, methodName, parsed.parameterTypes), parsed.callback);
	}

	public static void setObjectField(Object receiver, String fieldName, Object value) {
		try {
			findField(receiver.getClass(), fieldName).set(receiver, value);
		} catch (IllegalAccessException e) {
			throw new IllegalStateException(e);
		}
	}

	public static Object getAdditionalInstanceField(Object receiver, String key) {
		if (receiver == null) return null;
		synchronized (ADDITIONAL_FIELDS) {
			expungeStaleFields();
			Map<String, Object> fields = ADDITIONAL_FIELDS.get(new WeakIdentityKey(receiver, null));
			return fields == null ? null : fields.get(key);
		}
	}

	public static Object setAdditionalInstanceField(Object receiver, String key, Object value) {
		if (receiver == null) return null;
		synchronized (ADDITIONAL_FIELDS) {
			expungeStaleFields();
			WeakIdentityKey lookup = new WeakIdentityKey(receiver, null);
			Map<String, Object> fields = ADDITIONAL_FIELDS.get(lookup);
			Object previous = fields == null ? null : fields.get(key);
			if (value == null) {
				if (fields != null) {
					fields.remove(key);
					if (fields.isEmpty()) ADDITIONAL_FIELDS.remove(lookup);
				}
				return previous;
			}
			if (fields == null) {
				fields = new HashMap<>();
				ADDITIONAL_FIELDS.put(new WeakIdentityKey(receiver, FIELD_QUEUE), fields);
			}
			fields.put(key, value);
			return previous;
		}
	}

	private static Field findField(Class<?> clazz, String fieldName) {
		return FIELD_CACHE.computeIfAbsent(clazz, ignored -> new ConcurrentHashMap<>())
				.computeIfAbsent(fieldName, name -> resolveField(clazz, name));
	}

	private static Field resolveField(Class<?> clazz, String fieldName) {
		for (Class<?> current = clazz; current != null; current = current.getSuperclass()) {
			try {
				Field field = current.getDeclaredField(fieldName);
				field.setAccessible(true);
				return field;
			} catch (NoSuchFieldException ignored) {}
		}
		throw new NoSuchFieldError(clazz.getName() + "." + fieldName);
	}

	private static ParsedHook parseHook(Object[] values) {
		if (values.length == 0 || !(values[values.length - 1] instanceof XC_MethodHook)) {
			throw new IllegalArgumentException("Last argument must be XC_MethodHook");
		}
		XC_MethodHook callback = (XC_MethodHook) values[values.length - 1];
		Class<?>[] parameterTypes;
		if (values.length == 2 && values[0] instanceof Class<?>[]) {
			parameterTypes = (Class<?>[]) values[0];
		} else {
			parameterTypes = new Class<?>[values.length - 1];
			for (int i = 0; i < parameterTypes.length; i++) {
				if (!(values[i] instanceof Class<?>)) throw new IllegalArgumentException("Not a parameter type: " + values[i]);
				parameterTypes[i] = (Class<?>) values[i];
			}
		}
		return new ParsedHook(parameterTypes, callback);
	}

	private static final class ParsedHook {
		final Class<?>[] parameterTypes;
		final XC_MethodHook callback;

		ParsedHook(Class<?>[] parameterTypes, XC_MethodHook callback) {
			this.parameterTypes = parameterTypes;
			this.callback = callback;
		}
	}

	public static final class ClassNotFoundError extends Error {
		ClassNotFoundError(Throwable cause) { super(cause); }
	}
}
