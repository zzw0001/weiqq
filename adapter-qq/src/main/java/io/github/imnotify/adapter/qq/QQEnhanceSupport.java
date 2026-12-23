package io.github.imnotify.adapter.qq;

import android.content.Context;

import io.github.imnotify.core.adapter.BuildId;
import io.github.imnotify.core.enhance.PluginContext;

/** Exact-build gate for QQ enhancement plugins; mismatches abort installation and fall back. */
final class QQEnhanceSupport {
	private QQEnhanceSupport() {}

	static void requireSupported(PluginContext context, String enhanceId) throws Exception {
		final Context appContext = context.appContext();
		if (appContext == null) throw new IllegalStateException("app_context_missing");
		final BuildId build = BuildId.of(appContext, QQAdapter.QQ_PACKAGE);
		if (!QQVersionRegistry.supportsEnhance(build.versionName, build.versionCode, enhanceId)) {
			throw new IllegalStateException("unsupported_build " + build.label());
		}
	}
}
