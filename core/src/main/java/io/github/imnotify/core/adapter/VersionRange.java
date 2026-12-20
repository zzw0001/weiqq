package io.github.imnotify.core.adapter;

import androidx.annotation.NonNull;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

/**
 * One declared, APK-verified version range of a target application. An adapter may declare
 * several ranges; anything outside them is at best GENERIC_ONLY and never installs host hooks.
 */
public final class VersionRange {
	public final String label;
	public final String versionName;
	public final long minVersionCode;
	public final long maxVersionCode;
	public final Set<Feature> features;

	public VersionRange(@NonNull String label, @NonNull String versionName, long minVersionCode,
			long maxVersionCode, @NonNull Set<Feature> features) {
		if (versionName.isEmpty()) throw new IllegalArgumentException("versionName is required");
		if (minVersionCode > maxVersionCode) throw new IllegalArgumentException("Invalid version code range");
		this.label = Objects.requireNonNull(label);
		this.versionName = versionName;
		this.minVersionCode = minVersionCode;
		this.maxVersionCode = maxVersionCode;
		this.features = Collections.unmodifiableSet(EnumSet.copyOf(features));
	}

	public boolean matches(BuildId build) {
		return build != null && versionName.equals(build.versionName)
				&& build.versionCode >= minVersionCode && build.versionCode <= maxVersionCode;
	}

	public boolean covers(Feature feature) {
		return features.contains(feature);
	}

	@Override public String toString() {
		return label + " [" + versionName + "/" + minVersionCode + ".." + maxVersionCode + "] " + features;
	}
}
