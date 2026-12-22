package com.oasisfeng.nevo.decorators.wechat;

import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.core.graphics.drawable.IconCompat;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Resolves real member avatars for WeChat group notifications, so the MessagingStyle rows show
 * the member's photo instead of a letter placeholder derived from the display name.
 *
 * Pipeline (all read-only, version-profiled, signature-validated):
 * 1. chatroom.memberlist via the same profiled core storage query used by the image downloader;
 * 2. rcontact nickname / conRemark to map the notification's display name onto a member wxid;
 * 3. WeChat's own avatar cache (modelavatar.g.a(String), same anchor as WeChatAvatar);
 * 4. local avatar file fallback (MicroMsg/&lt;hash&gt;/avatar/&lt;md5[0:2]&gt;/&lt;md5[2:4]&gt;/user_&lt;md5&gt;.png).
 * Any failure leaves the row without an icon; the notification is never broken by this lookup.
 */
final class WeChatGroupAvatars {
	private static final String TAG = "WeChat.Avatar";
	private static final long ROOM_TTL_MS = 10L * 60L * 1000L;
	private static final long NEGATIVE_TTL_MS = 60L * 1000L;
	private static final int MAX_ROOMS = 8;
	private static final int MAX_ICONS = 256;

	private static final class Room {
		final long loadedAt;
		/** display name (nickname and remark) -> wxid */
		final Map<String, String> byName = new LinkedHashMap<>();

		Room(long loadedAt) { this.loadedAt = loadedAt; }
	}

	private final Handler main = new Handler(Looper.getMainLooper());
	private final AtomicBoolean loading = new AtomicBoolean();
	private final Object lock = new Object();
	private final Map<String, Room> rooms = new LinkedHashMap<>(16, 0.75f, true) {
		@Override protected boolean removeEldestEntry(Map.Entry<String, Room> eldest) {
			return size() > MAX_ROOMS;
		}
	};
	private final Map<String, IconCompat> icons = new LinkedHashMap<>(64, 0.75f, true) {
		@Override protected boolean removeEldestEntry(Map.Entry<String, IconCompat> eldest) {
			return size() > MAX_ICONS;
		}
	};
	private final Map<String, Long> misses = new LinkedHashMap<>(64, 0.75f, true) {
		@Override protected boolean removeEldestEntry(Map.Entry<String, Long> eldest) {
			return size() > MAX_ICONS;
		}
	};

	private volatile boolean available;
	private Method coreStorageGet;
	private Field databaseField;
	private Method databaseQuery;
	private Method avatarLookup;
	private Context appContext;
	private ClassLoader loader;

	void install(Context context, ClassLoader classLoader) {
		if (available || context == null) return;
		try {
			final WeChatProfileSelector.BuildId build = WeChatProfileSelector.BuildId.ofWeChat(context);
			final WeChatImageProfile profile = WeChatImageProfile.forVersion(build.versionName, build.versionCode);
			if (profile == null) return;
			final Class<?> kernel = Class.forName(profile.kernel, false, classLoader);
			final Class<?> coreStorage = Class.forName(profile.core, false, classLoader);
			final Class<?> databaseWrapper = Class.forName(profile.database, false, classLoader);
			final Method storageGet = WeChatReflect.staticMethod(kernel, profile.coreGet, coreStorage);
			Field dbField = null;
			for (Field field : coreStorage.getDeclaredFields()) {
				if (field.getType() != databaseWrapper || Modifier.isStatic(field.getModifiers())) continue;
				if (dbField != null) throw new IllegalStateException("Ambiguous database wrapper");
				dbField = field;
			}
			if (dbField == null) throw new IllegalStateException("Missing database wrapper");
			dbField.setAccessible(true);
			final Method query = WeChatReflect.instanceMethod(databaseWrapper, profile.query,
					Cursor.class, String.class, String[].class, int.class);
			final Method avatar = WeChatAvatar.resolve(
					Class.forName("com.tencent.mm.modelavatar.g", false, classLoader), Bitmap.class);
			coreStorageGet = storageGet;
			databaseField = dbField;
			databaseQuery = query;
			avatarLookup = avatar;
			appContext = context.getApplicationContext() != null ? context.getApplicationContext() : context;
			loader = classLoader;
			available = true;
			Log.i(TAG, "source=group_lookup_ready profile=" + profile.label);
		} catch (Throwable failure) {
			Log.w(TAG, "source=group_lookup_unavailable type=" + failure.getClass().getSimpleName());
		}
	}

	boolean available() { return available; }

	/** Cached icon for a group member display name; null until the background lookup completes. */
	IconCompat iconFor(String roomId, String displayName) {
		if (!available || roomId == null || displayName == null || displayName.isEmpty()) return null;
		synchronized (lock) {
			final String wxid = wxidLocked(roomId, displayName);
			if (wxid == null) return null;
			return icons.get(wxid);
		}
	}

	/** Starts a bounded background lookup; onReady runs on the main thread when new icons landed. */
	void requestAsync(String roomId, Runnable onReady) {
		if (!available || roomId == null || roomId.isEmpty()) return;
		synchronized (lock) {
			final Room room = rooms.get(roomId);
			if (room != null && System.currentTimeMillis() - room.loadedAt < ROOM_TTL_MS) {
				// Room known: only fetch icons for names not yet resolved/missed recently.
				if (!hasPendingIconsLocked(room)) return;
			}
		}
		if (!loading.compareAndSet(false, true)) return;
		final Context context = appContext;
		final Thread worker = new Thread(() -> {
			boolean changed = false;
			try {
				changed = loadRoom(context, roomId);
			} catch (Throwable failure) {
				Log.w(TAG, "source=group_lookup_failed type=" + failure.getClass().getSimpleName());
			} finally {
				loading.set(false);
			}
			if (changed && onReady != null) main.post(onReady);
		}, "nevo-group-avatars");
		worker.setDaemon(true);
		worker.start();
	}

	private boolean hasPendingIconsLocked(Room room) {
		final long now = System.currentTimeMillis();
		for (String wxid : room.byName.values()) {
			if (icons.containsKey(wxid)) continue;
			final Long missedAt = misses.get(wxid);
			if (missedAt == null || now - missedAt >= NEGATIVE_TTL_MS) return true;
		}
		return false;
	}

	private String wxidLocked(String roomId, String displayName) {
		final Room room = rooms.get(roomId);
		if (room == null) return null;
		return room.byName.get(displayName);
	}

	private boolean loadRoom(Context context, String roomId) {
		final Map<String, String> byName = new LinkedHashMap<>();
		Cursor cursor = null;
		try {
			final Object core = coreStorageGet.invoke(null);
			if (core == null) return false;
			final Object wrapper = databaseField.get(core);
			if (wrapper == null) return false;
			final Object result = databaseQuery.invoke(wrapper,
					"SELECT memberlist FROM chatroom WHERE chatroomname=?", new String[]{roomId}, 0);
			if (!(result instanceof Cursor)) return false;
			cursor = (Cursor) result;
			if (!cursor.moveToFirst() || cursor.isNull(0)) return false;
			final String memberList = cursor.getString(0);
			if (memberList == null || memberList.isEmpty()) return false;
			final String[] members = memberList.split(";");
			for (String wxid : members) {
				if (wxid == null || wxid.isEmpty()) continue;
				queryNames(wrapper, wxid, byName);
			}
		} catch (Throwable failure) {
			Log.w(TAG, "source=group_room_failed type=" + failure.getClass().getSimpleName());
			return false;
		} finally {
			if (cursor != null) try { cursor.close(); } catch (Throwable ignored) {}
		}
		if (byName.isEmpty()) return false;
		boolean changed = false;
		final long now = System.currentTimeMillis();
		synchronized (lock) {
			final Room room = new Room(now);
			room.byName.putAll(byName);
			rooms.put(roomId, room);
			for (String wxid : new java.util.LinkedHashSet<>(byName.values())) {
				if (icons.containsKey(wxid)) continue;
				final Long missedAt = misses.get(wxid);
				if (missedAt != null && now - missedAt < NEGATIVE_TTL_MS) continue;
				final IconCompat icon = loadIcon(context, wxid);
				if (icon != null) {
					icons.put(wxid, icon);
					changed = true;
				} else {
					misses.put(wxid, now);
				}
			}
		}
		if (BuildConfig.DEBUG) {
			Log.i(TAG, "source=group_room_loaded members=" + new java.util.HashSet<>(byName.values()).size()
					+ " iconsChanged=" + changed);
		}
		return changed;
	}

	private void queryNames(Object wrapper, String wxid, Map<String, String> byName) {
		Cursor cursor = null;
		try {
			final Object result = databaseQuery.invoke(wrapper,
					"SELECT nickname, conRemark FROM rcontact WHERE username=?", new String[]{wxid}, 0);
			if (!(result instanceof Cursor)) return;
			cursor = (Cursor) result;
			if (!cursor.moveToFirst()) return;
			final String nickname = cursor.isNull(0) ? null : cursor.getString(0);
			final String remark = cursor.isNull(1) ? null : cursor.getString(1);
			if (nickname != null && !nickname.isEmpty()) byName.put(nickname, wxid);
			if (remark != null && !remark.isEmpty()) byName.put(remark, wxid);
		} catch (Throwable ignored) {
		} finally {
			if (cursor != null) try { cursor.close(); } catch (Throwable ignored) {}
		}
	}

	private IconCompat loadIcon(Context context, String wxid) {
		try {
			final Method lookup = avatarLookup;
			if (lookup != null) {
				final Object value = lookup.invoke(null, wxid);
				if (value instanceof Bitmap && !((Bitmap) value).isRecycled()) {
					final Bitmap copy = ((Bitmap) value).copy(Bitmap.Config.ARGB_8888, false);
					if (copy != null) return IconCompat.createWithBitmap(copy);
				}
			}
		} catch (Throwable ignored) {}
		try {
			final byte[] digest = MessageDigest.getInstance("MD5").digest(wxid.getBytes(StandardCharsets.UTF_8));
			final char[] hex = new char[digest.length * 2];
			for (int i = 0; i < digest.length; i++) {
				hex[i * 2] = Character.forDigit((digest[i] >>> 4) & 0xf, 16);
				hex[i * 2 + 1] = Character.forDigit(digest[i] & 0xf, 16);
			}
			final String md5 = new String(hex);
			final File dataDir = context.getDataDir();
			if (dataDir == null) return null;
			final File[] dirs = new File(dataDir, "MicroMsg").listFiles();
			if (dirs == null) return null;
			for (File dir : dirs) {
				if (!dir.isDirectory() || dir.getName().length() <= 20) continue;
				final File avatarFile = new File(dir, "avatar/" + md5.substring(0, 2) + "/"
						+ md5.substring(2, 4) + "/user_" + md5 + ".png");
				if (!avatarFile.isFile()) continue;
				final Bitmap bitmap = BitmapFactory.decodeFile(avatarFile.getAbsolutePath());
				if (bitmap == null) continue;
				final int size = Math.max(1, (int) (48 * context.getResources().getDisplayMetrics().density));
				final Bitmap scaled = Bitmap.createScaledBitmap(bitmap, size, size, true);
				if (scaled != bitmap) bitmap.recycle();
				return IconCompat.createWithBitmap(scaled);
			}
		} catch (Throwable ignored) {}
		return null;
	}
}
