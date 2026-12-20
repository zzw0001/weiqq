package com.oasisfeng.nevo.decorators.wechat;

import com.oasisfeng.nevo.xposed.compat.XposedHelpers;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/** Shared signature-checked reflection helpers for versioned WeChat adapters. */
final class WeChatReflect {
	private WeChatReflect() {}

	static Field findFieldInHierarchy(Class<?> owner, String name) throws NoSuchFieldException {
		for (Class<?> current = owner; current != null; current = current.getSuperclass()) {
			try {
				Field field = current.getDeclaredField(name);
				field.setAccessible(true);
				return field;
			} catch (NoSuchFieldException ignored) {}
		}
		throw new NoSuchFieldException(name);
	}

	static Field instanceField(Class<?> owner, String name, Class<?> expectedType) throws NoSuchFieldException {
		Field field = findFieldInHierarchy(owner, name);
		if (field.getType() != expectedType || Modifier.isStatic(field.getModifiers()))
			throw new IllegalStateException("Unexpected field signature: " + name);
		return field;
	}

	static Method staticMethod(Class<?> owner, String name, Class<?> returns, Class<?>... arguments) {
		Method method = XposedHelpers.findMethodExact(owner, name, arguments);
		if (!Modifier.isStatic(method.getModifiers()) || method.getReturnType() != returns)
			throw new IllegalStateException("Invalid static method: " + name);
		return method;
	}

	static Method instanceMethod(Class<?> owner, String name, Class<?> returns, Class<?>... arguments) {
		Method method = XposedHelpers.findMethodExact(owner, name, arguments);
		if (Modifier.isStatic(method.getModifiers()) || method.getReturnType() != returns)
			throw new IllegalStateException("Invalid instance method: " + name);
		return method;
	}

	static Method concreteMethod(Class<?> owner, String name, Class<?> returns, Class<?>... arguments) {
		Method method = instanceMethod(owner, name, returns, arguments);
		if (Modifier.isAbstract(method.getModifiers()))
			throw new IllegalStateException("Abstract method: " + name);
		return method;
	}

	static Method declaredMethod(Class<?> owner, String name, Class<?> returns, boolean isStatic,
								 Class<?>... parameters) throws NoSuchMethodException {
		Method method = owner.getDeclaredMethod(name, parameters);
		int modifiers = method.getModifiers();
		if (method.getReturnType() != returns || Modifier.isStatic(modifiers) != isStatic
				|| Modifier.isAbstract(modifiers)) throw new NoSuchMethodException(method.toString());
		method.setAccessible(true);
		return method;
	}

	static Field declaredField(Class<?> owner, String name, Class<?> type) throws NoSuchFieldException {
		Field field = owner.getDeclaredField(name);
		if (field.getType() != type || Modifier.isStatic(field.getModifiers()))
			throw new NoSuchFieldException(field.toString());
		field.setAccessible(true);
		return field;
	}
}
