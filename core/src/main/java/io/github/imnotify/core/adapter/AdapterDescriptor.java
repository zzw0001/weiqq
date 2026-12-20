package io.github.imnotify.core.adapter;

import androidx.annotation.NonNull;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/** Static identity of one IM adapter. */
public final class AdapterDescriptor {
	public final String id;
	public final String displayName;
	public final Set<String> packageNames;
	public final String primaryProcessName;

	public AdapterDescriptor(@NonNull String id, @NonNull String displayName,
			@NonNull Set<String> packageNames, @NonNull String primaryProcessName) {
		this.id = Objects.requireNonNull(id);
		this.displayName = Objects.requireNonNull(displayName);
		this.packageNames = Collections.unmodifiableSet(new LinkedHashSet<>(packageNames));
		this.primaryProcessName = Objects.requireNonNull(primaryProcessName);
	}

	/** Only the primary (UI) process posts conversation notifications in supported hosts. */
	public boolean ownsProcess(@NonNull String processName, @NonNull String packageName) {
		return primaryProcessName.equals(processName) && packageNames.contains(packageName);
	}

	public boolean ownsPackage(@NonNull String packageName) {
		return packageNames.contains(packageName);
	}
}
