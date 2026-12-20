package io.github.imnotify.core.render;

import android.app.Notification;
import android.util.Log;
import android.widget.RemoteViews;

import com.oasisfeng.nevo.xposed.compat.XC_MethodHook;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.lang.reflect.Executable;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

import io.github.imnotify.core.BuildConfig;
import io.github.imnotify.core.text.NotificationMarkdown;

/**
 * Shared framework hook that restores module-owned Markdown spans after the system strips
 * non-style spans. Callers decide which processes install it (WeChat / SystemUI); no adapter
 * class names are referenced here.
 */
public final class MarkdownHooks {
	private static final String TAG = "ImNotify.Markdown";
	private static boolean installed;

	private MarkdownHooks() {}

	public static synchronized void install(ClassLoader loader, BooleanSupplier enabled, String process,
			Predicate<Executable> deoptimize, String ownerTag) {
		if (installed || enabled == null || !enabled.getAsBoolean()) return;
		try {
			// Non-SDK access is intentional inside LSPosed-injected processes, with signature checks
			// and an unavailable fallback below. This lookup never runs in the companion app.
			MarkdownHookProfile profile = MarkdownHookProfile.resolve(
					Notification.MessagingStyle.Message.class, Notification.MessagingStyle.class,
					android.os.Bundle.class, RemoteViews.class);
			// Boot-image callers can contain inlined cleanup code and bypass the private hook.
			for (Method caller : profile.callers) {
				if (!deoptimize.test(caller)) throw new IllegalStateException("Cleanup caller deoptimization failed");
			}
			AtomicBoolean reportedRestoration = new AtomicBoolean();
			XposedBridge.hookMethod(profile.cleanup, new XC_MethodHook() {
				@Override protected void afterHookedMethod(MethodHookParam param) {
					if (param.hasThrowable()) return;
					try {
						if (!enabled.getAsBoolean()) return;
						Notification.MessagingStyle.Message message = (Notification.MessagingStyle.Message) param.thisObject;
						CharSequence cleaned = profile.textField == null
								? (CharSequence) param.getResult() : message.getText();
						CharSequence restored = NotificationMarkdown.restoreStylesAfterCleanup(cleaned, message.getExtras(), ownerTag);
						if (restored == cleaned) return;
						if (profile.textField == null) param.setResult(restored);
						else profile.textField.set(message, restored);
						if (reportedRestoration.compareAndSet(false, true))
							Log.i(TAG, "source=code_styles_restored process=" + process);
						else if (BuildConfig.DEBUG) Log.d(TAG, "source=code_styles_restored process=" + process);
					} catch (Throwable failure) {
						XposedBridge.rethrowFrameworkError(failure);
						Log.w(TAG, "source=code_styles_fallback type=" + failure.getClass().getSimpleName());
					}
				}
			});
			installed = true;
			Log.i(TAG, "source=code_styles_hook_ready process=" + process
					+ " layout=" + (profile.textField == null ? "return_value" : "message_field"));
		} catch (Throwable failure) {
			XposedBridge.rethrowFrameworkError(failure);
			Log.w(TAG, "source=code_styles_hook_unavailable process=" + process
					+ " type=" + failure.getClass().getSimpleName());
		}
	}
}
