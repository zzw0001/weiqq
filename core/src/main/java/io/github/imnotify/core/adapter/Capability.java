package io.github.imnotify.core.adapter;

/** How a feature behaves for the installed build of a target app. */
public enum Capability {
	/** Exact version + runtime signature validation succeeded. */
	EXACT,
	/** Same version name, unique runtime-validated candidate (experimental fallback). */
	EXPERIMENTAL,
	/** Only standard Notification API behavior is available; no host-internal hooks. */
	GENERIC_ONLY,
	/** The feature is not offered for this build. */
	UNSUPPORTED;

	public boolean isAvailable() {
		return this != UNSUPPORTED;
	}
}
