package com.oasisfeng.nevo.sdk;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.Notification.Action;
import android.app.NotificationManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.Keep;

import java.util.List;
import java.util.function.Predicate;

import com.oasisfeng.nevo.xposed.compat.XposedHelpers;

import io.github.imnotify.core.BuildConfig;

public abstract class NevoDecoratorService {
	private static final int MAX_NUM_ARCHIVED = 20;

	/** Valid constant values for {@link android.app.Notification#EXTRA_TEMPLATE} */
	public static final String TEMPLATE_MESSAGING	= "android.app.Notification$MessagingStyle";

	private static final String TAG = "NevoDecoratorService";

	// The application context is process-scoped.
	@SuppressLint("StaticFieldLeak")
	private static volatile Context appContext;

	public static Context getAppContext() {
		return appContext;
	}

	public static void setAppContext(Context context) {
		Context application = context == null ? null : context.getApplicationContext();
		appContext = application != null ? application : context;
	}


	/**
	 * 在应用进程中执行的通知预处理，某些功能（NotificationChannel等）在此实现。
	 */
	public static class LocalDecorator {
		// M2: 按通知条数计费，避免每个会话都保留 MAX_NUM_ARCHIVED 条而总量失控
		private static final int MAX_CACHED_NOTIFICATIONS = 120;
		private static final NotificationArchive<Integer, Notification> cache =
				new NotificationArchive<>(MAX_CACHED_NOTIFICATIONS, MAX_NUM_ARCHIVED);
	
		protected static void cache(final int id, final Notification n) {
			if (BuildConfig.DEBUG) Log.d(TAG, "cache id " + id);
			cache.add(id, n);
		}
	
		protected static List<Notification> getArchivedNotifications(int key) {
			return cache.snapshot(key);
		}
	
		protected static Notification getArchivedNotification(int key) {
			return cache.latest(key);
		}
	
		protected static boolean hasArchivedNotifications(int key) {
			return cache.containsKey(key);
		}

		protected static void clearArchivedNotifications(int key) { cache.remove(key); }

		protected static boolean clearArchivedNotificationsIf(int key, Predicate<Notification> matches) {
			return cache.removeIfLatest(key, matches);
		}

		protected static boolean clearArchivedNotificationsThrough(int key, Predicate<Notification> matches) {
			return cache.removeThrough(key, matches);
		}

		private static final String KEY_ACTIONS_SERIALIZED = "nevo.actionsSerialized";

		/** Marks a notification whose RemoteInput actions are already parceled by a full rebuild. */
		public static void markActionsSerialized(final Notification n) {
			XposedHelpers.setAdditionalInstanceField(n, KEY_ACTIONS_SERIALIZED, Boolean.TRUE);
		}

		/** True when the notification came out of {@code Notification.Builder.recoverBuilder()} already. */
		public static boolean hasSerializedActions(final Notification n) {
			return XposedHelpers.getAdditionalInstanceField(n, KEY_ACTIONS_SERIALIZED) != null;
		}

		/**
		 * Swaps the most recently cached notification of a conversation for its rebuilt copy, so later
		 * recasts reuse the notification whose actions are already properly serialized.
		 */
		public static void replaceCachedNotification(final int id, final Notification original, final Notification replacement) {
			cache.replace(id, original, replacement);
		}
	
		public static void setChannelId(Notification n, String channelId) {
			XposedHelpers.setObjectField(n, "mChannelId", channelId);
		}
	
		public static void setSortKey(Notification n, String sortKey) {
			XposedHelpers.setObjectField(n, "mSortKey", sortKey);
		}
	
		public static void setActions(Notification n, Action... actions) {
			XposedHelpers.setAdditionalInstanceField(n, KEY_ACTIONS_SERIALIZED, null);
			n.actions = actions;
		}
	
		protected final String prefKey;
		private boolean disabled;

		protected LocalDecorator(String prefKey) { this.prefKey = prefKey; }

		public boolean isDisabled() { return disabled; }
	
		@Keep public void onCreate(SharedPreferences pref) {
			this.disabled = !pref.getBoolean(prefKey  + ".enabled", true);
			if (BuildConfig.DEBUG) Log.d(TAG, prefKey + ".disabled " + this.disabled);
		}
	
		@Keep public void onDestroy() {}

		/** Called after decoration and action serialization; true suppresses this original notify call. */
		public boolean beforePost(NotificationManager manager, String tag, int id, Notification notification,
				boolean cancellationObserved) { return false; }
		public void onCancel(String tag, int id) {}
		public void onCancelAll() {}
	
		@Keep public Decorating apply(NotificationManager nm, String tag, int id, Notification n) {
			return Decorating.Unprocessed;
		}
	}

	protected final String prefKey;

	public NevoDecoratorService() {
		this.prefKey = getClass().getSimpleName();
	}

	private LocalDecorator localDecorator;
	@Keep public LocalDecorator createLocalDecorator(String packageName) { return null; }
	@Keep public final LocalDecorator getLocalDecorator(String packageName) {
		if (localDecorator == null) localDecorator = createLocalDecorator(packageName); // 不同package在不同进程，无需映射packageName
		return localDecorator;
	}
}
