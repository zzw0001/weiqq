package io.github.imnotify.core.render;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;

/** Exact framework cleanup signatures, kept together so callers from different layouts cannot mix. */
public final class MarkdownHookProfile {
	public final Method cleanup;
	public final Method[] callers;
	public final Field textField;

	private MarkdownHookProfile(Method cleanup, Method[] callers, Field textField) {
		this.cleanup = cleanup;
		this.callers = callers;
		this.textField = textField;
	}

	public static MarkdownHookProfile resolve(Class<?> message, Class<?> style,
			Class<?> bundle, Class<?> remoteViews) throws ReflectiveOperationException {
		try { return legacy(message, style, bundle, remoteViews); }
		catch (NoSuchMethodException unavailable) { /* Resolve the newer layout as a complete chain. */ }

		Method cleanup = Reflect.declaredMethod(message, "stripNonStyleSpans", void.class, false);
		Field text = Reflect.declaredField(message, "mText", CharSequence.class);
		if (Modifier.isFinal(text.getModifiers()))
			throw new NoSuchFieldException("Unsupported message text field");
		Method[] callers = {
				Reflect.declaredMethod(style, "getBundleArrayForMessages", Array.newInstance(bundle, 0).getClass(),
						true, List.class, boolean.class),
				Reflect.declaredMethod(style, "addExtras", void.class, false, bundle, boolean.class),
				Reflect.declaredMethod(style, "makeMessagingView", remoteViews, false, int.class)
		};
		return new MarkdownHookProfile(cleanup, callers, text);
	}

	private static MarkdownHookProfile legacy(Class<?> message, Class<?> style,
			Class<?> bundle, Class<?> remoteViews) throws NoSuchMethodException {
		Method cleanup = Reflect.declaredMethod(message, "stripNonStyleSpans", CharSequence.class, false,
				CharSequence.class);
		Method[] callers = {
				Reflect.declaredMethod(message, "ensureColorContrastOrStripStyling", void.class, false, int.class),
				Reflect.declaredMethod(style, "getBundleArrayForMessages", Array.newInstance(bundle, 0).getClass(),
						true, List.class, boolean.class, int.class),
				Reflect.declaredMethod(style, "addExtras", void.class, false, bundle, boolean.class, int.class),
				Reflect.declaredMethod(style, "makeMessagingView", remoteViews, false, int.class)
		};
		return new MarkdownHookProfile(cleanup, callers, null);
	}
}
