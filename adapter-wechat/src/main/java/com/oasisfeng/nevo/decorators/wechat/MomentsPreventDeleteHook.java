package com.oasisfeng.nevo.decorators.wechat;

import android.content.ContentValues;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.util.Log;

import com.oasisfeng.nevo.xposed.compat.XC_MethodHook;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import io.github.imnotify.core.adapter.AdapterContext;
import io.github.imnotify.core.config.ModuleSettings;

/**
 * Prevents other users' Moments from being removed locally (wcx/OKK AntiMomentsDelete).
 *
 * WeChat 8.0.80 stores Moments through SnsSqliteDB (com.tencent.mm.plugin.sns.storage.r2),
 * which wraps the WCDB2 core Database/Handle (ai5.b0) instead of the legacy
 * com.tencent.wcdb.database.SQLiteDatabase, so hooking WCDB's SQLiteDatabase never sees SnsInfo
 * writes. We hook the SnsSqliteDB wrapper directly:
 * - p(table, ContentValues, where, whereArgs): when WeChat clears sourceType (hides the post from
 *   the timeline feed) on someone else's row, drop sourceType from the update and prepend
 *   "[拦截删除] " to the SnsInfo content text so the post stays visible with a marker;
 * - delete(table, where, whereArgs): query the row author; allow self deletes, block others.
 * The legacy SQLiteDatabase hooks are kept as a harmless fallback for other versions.
 */
final class MomentsPreventDeleteHook {
	private static final String TAG = "WeChat.Enhance";
	private static final String[] WCDB_DATABASES = {
			"com.tencent.wcdb.database.SQLiteDatabase",
			"com.tencent.wcdb.compat.SQLiteDatabase",
	};
	/** com.tencent.mm.plugin.sns.storage.r2 = SnsSqliteDB */
	private static final String SNS_DB_CLASS = "com.tencent.mm.plugin.sns.storage.r2";
	/** com.tencent.mm.plugin.sns.model.p4 = SnsCore, Zj() returns the logged-in wxid. */
	private static final String SNS_CORE_CLASS = "com.tencent.mm.plugin.sns.model.p4";
	private static final String TABLE = "SnsInfo";
	private static final String INTERCEPT_MARKER = "[拦截删除]";
	private static final byte[] MARKER_PREFIX = (INTERCEPT_MARKER + " ").getBytes(java.nio.charset.StandardCharsets.UTF_8);
	private static final Set<Integer> VALID_TYPES = new HashSet<>(Arrays.asList(
			1, 2, 3, 4, 5, 9, 10, 12, 13, 14, 15, 18, 19, 26, 28, 30, 34, 36, 41, 42, 47, 54
	));
	private static volatile Method sGetSelfName;
	private static volatile ClassLoader sHostLoader;

	private MomentsPreventDeleteHook() {}

	static void install(AdapterContext context, SharedPreferences preferences, String key) {
		sHostLoader = context.classLoader;
		// 1) 8.0.80 real path: SnsSqliteDB wrapper around WCDB2 core.
		try {
			final Class<?> snsDb = Class.forName(SNS_DB_CLASS, false, context.classLoader);
			XposedBridge.hookAllMethods(snsDb, "p", new XC_MethodHook() {
				@Override protected void beforeHookedMethod(MethodHookParam param) {
					if (!ModuleSettings.readBoolean(preferences, key)) return;
					handleUpdate(param, true);
				}
			});
			XposedBridge.hookAllMethods(snsDb, "delete", new XC_MethodHook() {
				@Override protected void beforeHookedMethod(MethodHookParam param) {
					if (!ModuleSettings.readBoolean(preferences, key)) return;
					handleDelete(param);
				}
			});
			Log.i(TAG, "moments_prevent_delete hooked=SnsSqliteDB(" + SNS_DB_CLASS + ") p/delete");
		} catch (Throwable failure) {
			Log.w(TAG, "moments_prevent_delete unavailable class=" + SNS_DB_CLASS + " type=" + failure.getClass().getSimpleName());
		}
		// 2) Legacy path fallback (other WeChat versions / DB helpers).
		for (String className : WCDB_DATABASES) {
			try {
				final Class<?> dbClass = Class.forName(className, false, context.classLoader);
				XposedBridge.hookAllMethods(dbClass, "update", new XC_MethodHook() {
					@Override protected void beforeHookedMethod(MethodHookParam param) {
						if (!ModuleSettings.readBoolean(preferences, key)) return;
						handleUpdate(param, true);
					}
				});
				XposedBridge.hookAllMethods(dbClass, "updateWithOnConflict", new XC_MethodHook() {
					@Override protected void beforeHookedMethod(MethodHookParam param) {
						if (!ModuleSettings.readBoolean(preferences, key)) return;
						handleUpdate(param, true);
					}
				});
				XposedBridge.hookAllMethods(dbClass, "delete", new XC_MethodHook() {
					@Override protected void beforeHookedMethod(MethodHookParam param) {
						if (!ModuleSettings.readBoolean(preferences, key)) return;
						handleDelete(param);
					}
				});
				Log.i(TAG, "moments_prevent_delete hooked=" + className + " update/delete");
			} catch (Throwable failure) {
				Log.w(TAG, "moments_prevent_delete unavailable class=" + className + " type=" + failure.getClass().getSimpleName());
			}
		}
	}

	private static void handleUpdate(XC_MethodHook.MethodHookParam param, boolean snsDbWrapper) {
		try {
			if (param.args.length < 2 || !TABLE.equals(param.args[0]) || !(param.args[1] instanceof ContentValues)) return;
			final ContentValues values = (ContentValues) param.args[1];
			final Integer type = values.getAsInteger("type");
			if (type == null || !VALID_TYPES.contains(type)) return;
			final Integer source = values.getAsInteger("sourceType");
			if (source == null || source != 0) return; // only the hide-from-timeline write
			final String where = param.args.length > 2 && param.args[2] instanceof String ? (String) param.args[2] : null;
			final String[] whereArgs = param.args.length > 3 && param.args[3] instanceof String[] ? (String[]) param.args[3] : null;
			final Set<String> authors = (where == null || where.trim().isEmpty())
					? java.util.Collections.<String>emptySet() : queryAuthors(param.thisObject, where, whereArgs);
			final String self = getSelfName();
			if (self != null && !self.isEmpty() && !authors.isEmpty() && authors.size() == 1 && authors.contains(self)) {
				Log.i(TAG, "moments_prevent_delete allow self update where=" + where + " self=" + self);
				return; // allow deleting own moments
			}
			Log.i(TAG, "moments_prevent_delete intercept update type=" + type + " sourceType=0 where=" + where
					+ " args=" + Arrays.toString(whereArgs) + " authors=" + authors + " self=" + self);
			values.remove("sourceType");
			final byte[] content = values.getAsByteArray("content");
			boolean marked = false;
			if (content != null) {
				final byte[] newContent = injectMarker(content);
				if (newContent != null) {
					values.put("content", newContent);
					marked = true;
				}
			}
			Log.i(TAG, "moments_prevent_delete stripped sourceType type=" + type + " marked=" + marked
					+ " where=" + where + " snsDb=" + snsDbWrapper);
		} catch (Throwable failure) {
			Log.w(TAG, "moments_prevent_delete update failed type=" + failure.getClass().getSimpleName());
		}
	}

	/** Prepends "[拦截删除] " to the first top-level field 5 string of a protobuf message. */
	private static byte[] injectMarker(byte[] data) {
		try {
			final java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(data.length + MARKER_PREFIX.length + 4);
			int pos = 0;
			boolean found = false;
			while (pos < data.length) {
				final long[] tag = readVarint(data, pos);
				if (tag == null) return null;
				pos = (int) tag[1];
				final int fieldNumber = (int) (tag[0] >>> 3);
				final int wireType = (int) (tag[0] & 7);
				writeVarint(out, tag[0]);
				if (wireType == 0) {
					final long[] v = readVarint(data, pos);
					if (v == null) return null;
					out.write(data, pos, (int) (v[1] - pos));
					pos = (int) v[1];
				} else if (wireType == 1) {
					if (pos + 8 > data.length) return null;
					out.write(data, pos, 8);
					pos += 8;
				} else if (wireType == 5) {
					if (pos + 4 > data.length) return null;
					out.write(data, pos, 4);
					pos += 4;
				} else if (wireType == 2) {
					final long[] len = readVarint(data, pos);
					if (len == null) return null;
					pos = (int) len[1];
					final int size = (int) len[0];
					if (size < 0 || pos + size > data.length) return null;
					byte[] payload = new byte[size];
					System.arraycopy(data, pos, payload, 0, size);
					pos += size;
					if (!found && fieldNumber == 5) {
						final String text = new String(payload, java.nio.charset.StandardCharsets.UTF_8);
						if (!text.contains(INTERCEPT_MARKER)) {
							final byte[] prefixed = new byte[MARKER_PREFIX.length + payload.length];
							System.arraycopy(MARKER_PREFIX, 0, prefixed, 0, MARKER_PREFIX.length);
							System.arraycopy(payload, 0, prefixed, MARKER_PREFIX.length, payload.length);
							payload = prefixed;
						}
						found = true;
					}
					writeVarint(out, payload.length);
					out.write(payload);
				} else {
					return null;
				}
			}
			return found ? out.toByteArray() : null;
		} catch (Throwable failure) {
			return null;
		}
	}

	private static long[] readVarint(byte[] data, int pos) {
		long result = 0;
		int shift = 0;
		for (int i = 0; i < 10 && pos < data.length; i++) {
			final int b = data[pos++] & 0xFF;
			result |= (long) (b & 0x7F) << shift;
			if ((b & 0x80) == 0) return new long[] { result, pos };
			shift += 7;
		}
		return null;
	}

	private static void writeVarint(java.io.ByteArrayOutputStream out, long value) {
		while ((value & ~0x7FL) != 0) {
			out.write((int) ((value & 0x7F) | 0x80));
			value >>>= 7;
		}
		out.write((int) value);
	}

	private static void handleDelete(XC_MethodHook.MethodHookParam param) {
		try {
			if (param.args.length < 3 || !TABLE.equals(param.args[0])) return;
			final String where = param.args[1] instanceof String ? (String) param.args[1] : null;
			if (where == null || where.trim().isEmpty()) return;
			final Object db = param.thisObject;
			if (db == null) return;
			final String[] whereArgs = param.args[2] instanceof String[] ? (String[]) param.args[2] : null;
			final String self = getSelfName();
			if (self == null || self.isEmpty()) {
				Log.w(TAG, "moments_prevent_delete self wxid unknown, allow delete where=" + where);
				return;
			}
			final Set<String> authors = queryAuthors(db, where, whereArgs);
			if (authors.isEmpty()) return; // unknown author: allow to avoid blocking login/cache cleanup
			boolean allSelf = true;
			for (String author : authors) {
				if (!self.equals(author)) { allSelf = false; break; }
			}
			if (allSelf) return;
			param.setResult(0);
			Log.i(TAG, "moments_prevent_delete blocked where=" + where + " authors=" + authors);
		} catch (Throwable failure) {
			Log.w(TAG, "moments_prevent_delete delete failed type=" + failure.getClass().getSimpleName());
		}
	}

	private static String getSelfName() {
		try {
			Method method = sGetSelfName;
			if (method == null) {
				final ClassLoader loader = sHostLoader;
				if (loader == null) return null;
				final Class<?> core = Class.forName(SNS_CORE_CLASS, false, loader);
				method = core.getDeclaredMethod("Zj");
				method.setAccessible(true);
				sGetSelfName = method;
			}
			final Object value = method.invoke(null);
			return value instanceof String ? (String) value : null;
		} catch (Throwable failure) {
			Log.w(TAG, "moments_prevent_delete self wxid lookup failed type=" + failure.getClass().getSimpleName());
			return null;
		}
	}

	private static Set<String> queryAuthors(Object db, String where, String[] whereArgs) {
		final Set<String> authors = new HashSet<>();
		final String sql = "SELECT userName FROM " + TABLE + " WHERE " + where;
		try (Cursor c = rawQuery(db, sql, whereArgs)) {
			if (c == null) return authors;
			final int idx = c.getColumnIndex("userName");
			if (idx < 0) return authors;
			while (c.moveToNext()) {
				final String value = c.getString(idx);
				if (value != null && !value.isEmpty()) authors.add(value);
			}
		} catch (Throwable failure) {
			Log.w(TAG, "moments_prevent_delete query failed type=" + failure.getClass().getSimpleName());
		}
		return authors;
	}

	/** SnsSqliteDB exposes rawQuery as B(String, String[]); SQLiteDatabase uses rawQuery(String, String[]). */
	private static Cursor rawQuery(Object db, String sql, String[] args) throws Exception {
		final Class<?> clazz = db.getClass();
		Method method = findMethod(clazz, "B", String.class, String[].class);
		if (method == null) method = findMethod(clazz, "rawQuery", String.class, String[].class);
		if (method == null) {
			method = findMethod(clazz, "rawQuery", String.class, Object[].class);
			if (method != null) method.setAccessible(true);
			if (method != null) return (Cursor) method.invoke(db, sql, (Object) args);
			return null;
		}
		method.setAccessible(true);
		return (Cursor) method.invoke(db, sql, args);
	}

	private static Method findMethod(Class<?> clazz, String name, Class<?>... params) {
		for (Class<?> current = clazz; current != null && current != Object.class; current = current.getSuperclass()) {
			try {
				return current.getDeclaredMethod(name, params);
			} catch (NoSuchMethodException ignored) {}
		}
		return null;
	}
}
