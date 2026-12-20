package io.github.imnotify.core.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Objects;

/** Standardized message sender. Adapter-private account ids stay inside {@code id}. */
public final class Sender {
	public final String id;
	public final String displayName;
	public final boolean self;

	public Sender(@NonNull String id, @NonNull String displayName, boolean self) {
		this.id = Objects.requireNonNull(id);
		this.displayName = displayName == null ? "" : displayName;
		this.self = self;
	}

	public static Sender self(@NonNull String displayName) {
		return new Sender("self", displayName, true);
	}

	@Override public boolean equals(Object other) {
		if (this == other) return true;
		if (!(other instanceof Sender)) return false;
		Sender that = (Sender) other;
		return self == that.self && id.equals(that.id) && displayName.equals(that.displayName);
	}

	@Override public int hashCode() {
		return Objects.hash(id, displayName, self);
	}

	@Override public String toString() {
		return "Sender{" + displayName + (self ? " (self)" : "") + "}";
	}
}
