package io.github.imnotify.app.entry;

import com.oasisfeng.nevo.xposed.compat.XposedHelpers;

import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;

/** Resolves platform removal callbacks and owns successful installations for one process. */
final class NotificationRemovalHooks {
	private final Set<Method> installed = new HashSet<>();

	static Method findMethod(Class<?> listener, Class<?> notification, Class<?> ranking, Class<?> stats) {
		if (stats != null) {
			try {
				return XposedHelpers.findMethodExact(listener, "onNotificationRemoved", notification, ranking, stats, int.class);
			} catch (NoSuchMethodError unavailable) { /* Try the older signature independently of type availability. */ }
		}
		return XposedHelpers.findMethodExact(listener, "onNotificationRemoved", notification, ranking, int.class);
	}

	synchronized boolean installOnce(Method method, Consumer<Method> installer) {
		if (installed.contains(method)) return false;
		installer.accept(method);
		installed.add(method);
		return true;
	}
}
