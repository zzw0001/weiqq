package io.github.imnotify.core.adapter;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;

import androidx.annotation.NonNull;

import java.util.Objects;

/** Version identity of an installed target application. */
public final class BuildId {
	public final String versionName;
	public final long versionCode;
	public final long lastUpdateTime;

	public BuildId(String versionName, long versionCode, long lastUpdateTime) {
		this.versionName = versionName;
		this.versionCode = versionCode;
		this.lastUpdateTime = lastUpdateTime;
	}

	public static BuildId fromPackageInfo(@NonNull PackageInfo info) {
		long code = Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
		return new BuildId(info.versionName, code, info.lastUpdateTime);
	}

	public static BuildId of(@NonNull Context context, @NonNull String packageName) throws PackageManager.NameNotFoundException {
		return fromPackageInfo(context.getPackageManager().getPackageInfo(packageName, 0));
	}

	public String label() {
		return versionName + "/" + versionCode;
	}

	@Override public boolean equals(Object other) {
		if (this == other) return true;
		if (!(other instanceof BuildId)) return false;
		BuildId that = (BuildId) other;
		return versionCode == that.versionCode && lastUpdateTime == that.lastUpdateTime
				&& Objects.equals(versionName, that.versionName);
	}

	@Override public int hashCode() {
		return Objects.hash(versionName, versionCode, lastUpdateTime);
	}

	@Override public String toString() {
		return "BuildId{" + label() + "}";
	}
}
