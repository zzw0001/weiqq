package io.github.imnotify.core.enhance;

/** Host processes in which an enhancement plugin is allowed to install hooks. */
public enum ProcessScope {
	/** Primary UI process only (e.g. com.tencent.mm). */
	MAIN,
	/** Secondary processes only (e.g. com.tencent.mm:push, com.tencent.mm:tools). */
	SECONDARY,
	/** Any process of the host package. */
	ALL;

	public boolean matches(boolean primaryProcess) {
		if (this == ALL) return true;
		return (this == MAIN) == primaryProcess;
	}
}
