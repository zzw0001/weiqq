package io.github.imnotify.core.enhance;

import java.util.ArrayList;
import java.util.List;

/**
 * Per-plugin collection of unhook actions. Framework hook handles are adapted with
 * {@link #track(AutoCloseable)}; plugins never call global unhook APIs directly.
 */
public final class HookRegistry {
	private final List<AutoCloseable> handles = new ArrayList<>();
	private boolean released;

	public synchronized <T extends AutoCloseable> T track(T handle) {
		if (released) {
			closeQuietly(handle);
			throw new IllegalStateException("Plugin context already released");
		}
		handles.add(handle);
		return handle;
	}

	public synchronized void onRelease(Runnable action) {
		handles.add(action::run);
	}

	public synchronized void releaseAll() {
		released = true;
		for (int i = handles.size() - 1; i >= 0; i--) closeQuietly(handles.get(i));
		handles.clear();
	}

	private static void closeQuietly(AutoCloseable handle) {
		try {
			handle.close();
		} catch (Exception ignored) {
			// Best-effort cleanup during process teardown / plugin uninstall.
		}
	}
}
