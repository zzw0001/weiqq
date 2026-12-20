package io.github.imnotify.core.render;

import java.lang.annotation.Annotation;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/** Resolve complete framework rendering contracts before installing either optional hook. */
public final class AppearanceHookProfile {
	public static final class Header {
		public final Method render;
		public final Field context, notification;

		Header(Method render, Field context, Field notification) {
			this.render = render;
			this.context = context;
			this.notification = notification;
		}
	}

	public static final class Avatar {
		public final Method render;
		public final Field builder, context, notification, conversationType, shortcutIcon;

		Avatar(Method render, Field builder, Field context, Field notification,
				Field conversationType, Field shortcutIcon) {
			this.render = render;
			this.builder = builder;
			this.context = context;
			this.notification = notification;
			this.conversationType = conversationType;
			this.shortcutIcon = shortcutIcon;
		}
	}

	/** Stable image-rendering interfaces; a missing sub-capability does not disable the others. */
	public static final class Image {
		public final Method removeFromParent, conversationData, messagingData;
		public final Reapply reapply;

		Image(Method removeFromParent, Reapply reapply, Method conversationData, Method messagingData) {
			this.removeFromParent = removeFromParent;
			this.reapply = reapply;
			this.conversationData = conversationData;
			this.messagingData = messagingData;
		}
	}

	public static final class Reapply {
		public final Method addFlags, hasFlags;
		public final int disallowedFlag;

		Reapply(Method addFlags, Method hasFlags, int disallowedFlag) {
			this.addFlags = addFlags;
			this.hasFlags = hasFlags;
			this.disallowedFlag = disallowedFlag;
		}
	}

	public static Image image(Class<?> views, Class<?> bundle, Class<?> conversation, Class<?> messaging) {
		Method remove = null;
		Reapply reapply = null;
		try { remove = Reflect.declaredMethod(views, "removeFromParent", void.class, false, int.class); }
		catch (ReflectiveOperationException | RuntimeException unavailable) { /* Keep the system view. */ }
		try {
			Field flag = views.getDeclaredField("FLAG_REAPPLY_DISALLOWED");
			int modifiers = flag.getModifiers();
			if (flag.getType() != int.class || !Modifier.isStatic(modifiers) || !Modifier.isFinal(modifiers))
				throw new NoSuchFieldException("Unsupported RemoteViews reapply flag");
			flag.setAccessible(true);
			reapply = new Reapply(
					Reflect.declaredMethod(views, "addFlags", void.class, false, int.class),
					Reflect.declaredMethod(views, "hasFlags", boolean.class, false, int.class),
					flag.getInt(null));
		} catch (ReflectiveOperationException | RuntimeException unavailable) { /* Keep the placeholder. */ }
		return new Image(remove, reapply, messageData(conversation, bundle), messageData(messaging, bundle));
	}

	private static Method messageData(Class<?> layout, Class<?> bundle) {
		if (layout == null) return null;
		try {
			Method setter = layout.getMethod("setData", bundle);
			if (setter.getReturnType() != void.class || Modifier.isStatic(setter.getModifiers())) return null;
			for (Annotation annotation : setter.getDeclaredAnnotations())
				if ("android.view.RemotableViewMethod".equals(annotation.annotationType().getName())) return setter;
		} catch (ReflectiveOperationException | RuntimeException unavailable) { /* This root cannot render message data. */ }
		return null;
	}

	public static Header header(Class<?> builder, Class<?> context, Class<?> notification, Class<?> views)
			throws ReflectiveOperationException {
		String name;
		try {
			builder.getDeclaredMethod("createExpandedContentView");
			name = "createExpandedContentView";
		} catch (NoSuchMethodException legacy) {
			name = "createBigContentView";
		}
		return builderHeader(builder, name, context, notification, views);
	}

	public static Header collapsed(Class<?> builder, Class<?> context, Class<?> notification, Class<?> views)
			throws ReflectiveOperationException {
		return builderHeader(builder, "createContentView", context, notification, views);
	}

	public static Header compactHeadsUp(Class<?> builder, Class<?> context, Class<?> notification, Class<?> views)
			throws ReflectiveOperationException {
		return builderHeader(builder, "createCompactHeadsUpContentView", context, notification, views);
	}

	private static Header builderHeader(Class<?> builder, String methodName, Class<?> context,
			Class<?> notification, Class<?> views) throws ReflectiveOperationException {
		return new Header(Reflect.declaredMethod(builder, methodName, views, false),
				Reflect.declaredField(builder, "mContext", context),
				Reflect.declaredField(builder, "mN", notification));
	}

	public static Avatar avatar(Class<?> style, Class<?> baseStyle, Class<?> builder, Class<?> context,
			Class<?> notification, Class<?> icon, Class<?> views) throws ReflectiveOperationException {
		if (!baseStyle.isAssignableFrom(style)) throw new NoSuchFieldException("Unsupported style hierarchy");
		if (constant(style, "CONVERSATION_TYPE_LEGACY") != 0
				|| constant(style, "CONVERSATION_TYPE_NORMAL") != 1)
			throw new NoSuchFieldException("Unsupported conversation type constants");
		return new Avatar(Reflect.declaredMethod(style, "makeMessagingView", views, false, int.class),
				Reflect.declaredField(baseStyle, "mBuilder", builder),
				Reflect.declaredField(builder, "mContext", context),
				Reflect.declaredField(builder, "mN", notification),
				writableField(style, "mConversationType", int.class),
				writableField(style, "mShortcutIcon", icon));
	}

	private static Field writableField(Class<?> type, String name, Class<?> expected) throws NoSuchFieldException {
		Field field = Reflect.declaredField(type, name, expected);
		if (Modifier.isFinal(field.getModifiers()))
			throw new NoSuchFieldException("Unsupported notification rendering field: " + name);
		return field;
	}

	private static int constant(Class<?> type, String name) throws ReflectiveOperationException {
		Field field = type.getDeclaredField(name);
		if (field.getType() != int.class || !Modifier.isStatic(field.getModifiers()))
			throw new NoSuchFieldException("Unsupported conversation constant: " + name);
		field.setAccessible(true);
		return field.getInt(null);
	}

	private AppearanceHookProfile() {}
}
