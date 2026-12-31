package io.github.imnotify.core.bridge;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Process;
import android.util.Log;

import androidx.annotation.NonNull;

/**
 * Lets the companion app ask an injected host process to exit so the restart button can relaunch
 * the app with a fresh module instance. The receiver is guarded by a signature permission owned by
 * the module app; no other app can trigger it. Every registration step is best-effort and guarded.
 */
public final class HostRestart {
	public static final String ACTION_RESTART_HOST = "io.github.imnotify.action.RESTART_HOST";
	public static final String PERMISSION_RESTART_HOST = "io.github.imnotify.permission.RESTART_HOST";
	private static final String TAG = "ImNotify.HostRestart";
	private static volatile boolean sRegistered;

	private HostRestart() {}

	public static void install(@NonNull Context context) {
		if (sRegistered) return;
		synchronized (HostRestart.class) {
			if (sRegistered) return;
			try {
				final Context app = context.getApplicationContext() != null
						? context.getApplicationContext() : context;
				final BroadcastReceiver receiver = new BroadcastReceiver() {
					@Override public void onReceive(Context receivedContext, Intent intent) {
						if (intent == null || !ACTION_RESTART_HOST.equals(intent.getAction())) return;
						try {
							Process.killProcess(Process.myPid());
						} catch (Throwable ignored) {}
					}
				};
				final IntentFilter filter = new IntentFilter(ACTION_RESTART_HOST);
				if (Build.VERSION.SDK_INT >= 33) {
					app.registerReceiver(receiver, filter, PERMISSION_RESTART_HOST, null,
							Context.RECEIVER_EXPORTED);
				} else {
					app.registerReceiver(receiver, filter, PERMISSION_RESTART_HOST, null);
				}
				sRegistered = true;
			} catch (Throwable failure) {
				Log.w(TAG, "restart_channel_unavailable type=" + failure.getClass().getSimpleName());
			}
		}
	}
}
