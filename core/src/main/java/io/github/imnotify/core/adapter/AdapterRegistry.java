package io.github.imnotify.core.adapter;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Immutable list of adapters wired by the application layer. */
public final class AdapterRegistry {
	private final List<ImAdapter> adapters;

	public AdapterRegistry(@NonNull List<ImAdapter> adapters) {
		this.adapters = Collections.unmodifiableList(new ArrayList<>(adapters));
	}

	public List<ImAdapter> all() {
		return adapters;
	}

	@Nullable public ImAdapter forProcess(@NonNull String processName, @NonNull String packageName) {
		for (ImAdapter adapter : adapters) {
			if (adapter.descriptor().ownsProcess(processName, packageName)) return adapter;
		}
		return null;
	}

	@Nullable public ImAdapter forPackage(@NonNull String packageName) {
		for (ImAdapter adapter : adapters) {
			if (adapter.descriptor().ownsPackage(packageName)) return adapter;
		}
		return null;
	}

	public boolean isAdapterProcess(@NonNull String processName) {
		for (ImAdapter adapter : adapters) {
			AdapterDescriptor descriptor = adapter.descriptor();
			if (descriptor.primaryProcessName.equals(processName)
					&& descriptor.packageNames.contains(processName)) return true;
		}
		return false;
	}

	/** True for private secondary processes of an adapter package, e.g. com.tencent.mm:push. */
	public boolean isSecondaryAdapterProcess(@NonNull String processName) {
		for (ImAdapter adapter : adapters) {
			for (String packageName : adapter.descriptor().packageNames) {
				if (processName.startsWith(packageName + ":")) return true;
			}
		}
		return false;
	}
}
