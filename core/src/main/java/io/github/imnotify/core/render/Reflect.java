package io.github.imnotify.core.render;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/** Signature-checked reflection helpers shared by framework rendering/vendor hook profiles. */
public final class Reflect {
	private Reflect() {}

	public static Method declaredMethod(Class<?> owner, String name, Class<?> returns, boolean isStatic,
			Class<?>... parameters) throws NoSuchMethodException {
		Method method = owner.getDeclaredMethod(name, parameters);
		int modifiers = method.getModifiers();
		if (method.getReturnType() != returns || Modifier.isStatic(modifiers) != isStatic
				|| Modifier.isAbstract(modifiers)) throw new NoSuchMethodException(method.toString());
		method.setAccessible(true);
		return method;
	}

	public static Field declaredField(Class<?> owner, String name, Class<?> type) throws NoSuchFieldException {
		Field field = owner.getDeclaredField(name);
		if (field.getType() != type || Modifier.isStatic(field.getModifiers()))
			throw new NoSuchFieldException(field.toString());
		field.setAccessible(true);
		return field;
	}
}
