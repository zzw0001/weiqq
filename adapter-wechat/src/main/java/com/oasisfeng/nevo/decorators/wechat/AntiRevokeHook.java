package com.oasisfeng.nevo.decorators.wechat;

import android.content.ContentValues;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.util.Log;

import com.oasisfeng.nevo.xposed.compat.XC_MethodHook;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.github.imnotify.core.adapter.AdapterContext;
import io.github.imnotify.core.config.ModuleSettings;

/**
 * Incoming message anti-revoke for WeChat 8.0.80.
 *
 * The original message row is kept untouched and a centered local system notice is inserted right
 * after it, e.g.  "ZwZ" 尝试撤回上一条信息[已阻止]  (same style as the reference anti-recall UI).
 *
 * Path 1 (primary): BigBallSysCmdMsgConsumer.doRevokeMsg (w41.u.c) rewrites the original message
 * row into a recall notice, inserts a system message and fires RevokeMsgEvent. Returning early
 * leaves the original message completely untouched; we insert our own notice row instead.
 *
 * Path 2 (DB fallback): com.tencent.mm.storage.g9.Sd(long, f9, boolean) and
 * ai5.b0.p(table, ContentValues, where, whereArgs) skip recall-type updates for incoming
 * (isSend == 0) rows. Own recalls (isSend == 1) are left alone.
 */
final class AntiRevokeHook {
	private static final String TAG = "WeChat.Enhance";
	private static final String REVOKE_CONSUMER_CLASS = "w41.u";
	private static final String REVOKE_MODEL_CLASS = "com.tencent.mm.modelbase.p0";
	private static final String MSG_STORAGE_PROVIDER_CLASS = "w41.i9";
	private static final String MSG_STORAGE_CLASS = "com.tencent.mm.storage.g9";
	private static final String MSG_CLASS = "com.tencent.mm.storage.f9";
	private static final String SQLITE_WRAPPER_CLASS = "ai5.b0";
	private static final int SYSTEM_MESSAGE_TYPE = 10000;
	private static final int RECALL_TYPE_A = 10000;
	private static final int RECALL_TYPE_B = 10002;
	private static final int TYPE_LOW_MASK = 0xFFFF;
	private static final Pattern QUOTED_NAME = Pattern.compile("[\"“”]([^\"“”]+)[\"“”]");

	private static final Set<String> NOTICE_INSERTED = Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<String, Boolean>());

	private static volatile ClassLoader sLoader;
	private static volatile Class<?> sMsgClass;
	private static volatile Object sStorage;
	private static volatile Method sMsgType;
	private static volatile Method sMsgTalker;
	private static volatile Method sGetBySvrId;
	private static volatile Method sInsertMessage;
	private static volatile Method sConvertFrom;
	private static volatile Method sRawQueryB;
	private static volatile Field sCreateTimeField;
	private static volatile Field sG9DbField;
	private static volatile Method sTableNameMethod;

	private AntiRevokeHook() {}

	static void install(AdapterContext context, SharedPreferences preferences, String key) throws Throwable {
		final ClassLoader loader = context.classLoader;
		sLoader = loader;
		sMsgClass = Class.forName(MSG_CLASS, false, loader);

		// 1) Primary: suppress the incoming revoke handler and insert our own notice row.
		try {
			final Class<?> consumer = Class.forName(REVOKE_CONSUMER_CLASS, false, loader);
			final Class<?> model = Class.forName(REVOKE_MODEL_CLASS, false, loader);
			final Method method = consumer.getDeclaredMethod("c", String.class, long.class, model,
					String.class, String.class, String.class);
			method.setAccessible(true);
			XposedBridge.hookMethod(method, new XC_MethodHook() {
				@Override protected void beforeHookedMethod(MethodHookParam param) {
					if (!ModuleSettings.readBoolean(preferences, key)) return;
					if (param.args.length < 4) return;
					final String talker = param.args[0] instanceof String ? (String) param.args[0] : null;
					final long srvId = param.args[1] instanceof Long ? (Long) param.args[1] : 0L;
					final String replaceMsg = param.args[3] instanceof String ? (String) param.args[3] : "";
					if (talker == null || talker.isEmpty()) return;
					// Let own recalls (e.g. recalled from another logged-in device) go through normally.
					if (looksLikeSelfRecall(replaceMsg)) {
						Log.i(TAG, "anti_revoke allow self recall srvId=" + srvId);
						return;
					}
					param.setResult(null);
					Log.i(TAG, "anti_revoke suppressed srvId=" + srvId + " talker=" + talker);
					insertBlockedNotice(talker, srvId, replaceMsg);
				}
			});
			Log.i(TAG, "anti_revoke hooked=" + consumer.getName() + "." + method.getName());
		} catch (Throwable failure) {
			Log.w(TAG, "anti_revoke primary unavailable type=" + failure.getClass().getSimpleName());
		}



		// 2) Fallback at message storage update entry.
		try {
			final Class<?> storage = Class.forName(MSG_STORAGE_CLASS, false, loader);
			final Class<?> msgClass = sMsgClass;
			final Method sd = storage.getDeclaredMethod("Sd", long.class, msgClass, boolean.class);
			sd.setAccessible(true);
			XposedBridge.hookMethod(sd, new XC_MethodHook() {
				@Override protected void beforeHookedMethod(MethodHookParam param) {
					if (!ModuleSettings.readBoolean(preferences, key)) return;
					try {
						if (param.args.length < 2 || param.args[1] == null) return;
						if (!looksLikeRecallType(getMsgType(param.args[1]))) return;
						final long msgId = param.args[0] instanceof Long ? (Long) param.args[0] : 0L;
						if (msgId == 0L) return;
						final String table = resolveTableName(param.thisObject, msgId, param.args[1]);
						if (isIncomingMessage(param.thisObject, table, "msgId=?", new String[] { Long.toString(msgId) })) {
							param.setResult(0);
							Log.i(TAG, "anti_revoke blocked storage update msgId=" + msgId + " table=" + table);
						}
					} catch (Throwable failure) {
						Log.w(TAG, "anti_revoke storage guard failed type=" + failure.getClass().getSimpleName());
					}
				}
			});
			Log.i(TAG, "anti_revoke hooked=" + storage.getName() + ".Sd");
		} catch (Throwable failure) {
			Log.w(TAG, "anti_revoke storage guard unavailable type=" + failure.getClass().getSimpleName());
		}

		// 3) Fallback at the shared SQLite wrapper update used by message storage.
		try {
			final Class<?> wrapper = Class.forName(SQLITE_WRAPPER_CLASS, false, loader);
			final Method update = wrapper.getDeclaredMethod("p", String.class, ContentValues.class, String.class, String[].class);
			update.setAccessible(true);
			XposedBridge.hookMethod(update, new XC_MethodHook() {
				@Override protected void beforeHookedMethod(MethodHookParam param) {
					if (!ModuleSettings.readBoolean(preferences, key)) return;
					try {
						if (param.args.length < 4 || !(param.args[0] instanceof String) || !(param.args[1] instanceof ContentValues)) return;
						final String table = (String) param.args[0];
						if (table == null || !table.startsWith("message")) return;
						final ContentValues values = (ContentValues) param.args[1];
						final Integer type = values.getAsInteger("type");
						final String content = values.getAsString("content");
						if (!looksLikeRecallType(type == null ? 0 : type) && !looksLikeRecallContent(content)) return;
						final String where = param.args[2] instanceof String ? (String) param.args[2] : null;
						final String[] whereArgs = param.args[3] instanceof String[] ? (String[]) param.args[3] : null;
						if (where == null || where.trim().isEmpty()) return;
						if (isIncomingMessage(param.thisObject, table, where, whereArgs)) {
							param.setResult(0);
							Log.i(TAG, "anti_revoke blocked sqlite update table=" + table + " where=" + where);
						}
					} catch (Throwable failure) {
						Log.w(TAG, "anti_revoke sqlite guard failed type=" + failure.getClass().getSimpleName());
					}
				}
			});
			Log.i(TAG, "anti_revoke hooked=" + wrapper.getName() + ".p");
		} catch (Throwable failure) {
			Log.w(TAG, "anti_revoke sqlite guard unavailable type=" + failure.getClass().getSimpleName());
		}
	}

	// ----- local notice insertion:  "昵称" 尝试撤回上一条信息[已阻止] -----

	private static boolean looksLikeSelfRecall(String replaceMsg) {
		if (replaceMsg == null) return false;
		final String text = replaceMsg.trim();
		if (text.isEmpty()) return false;
		final String lower = text.toLowerCase(java.util.Locale.ROOT);
		return text.startsWith("你撤回") || text.contains("你撤回了一条消息")
				|| lower.startsWith("you recalled") || lower.contains("you recalled a message");
	}

	private static String parseQuotedName(String replaceMsg) {
		if (replaceMsg == null) return null;
		final Matcher matcher = QUOTED_NAME.matcher(replaceMsg);
		if (matcher.find()) {
			final String name = matcher.group(1);
			if (name != null && !name.trim().isEmpty()) return name.trim();
		}
		return null;
	}

	private static void insertBlockedNotice(String talker, long srvId, String replaceMsg) {
		try {
			final String key = talker + ":" + srvId;
			synchronized (NOTICE_INSERTED) {
				if (!NOTICE_INSERTED.add(key)) return;
				if (NOTICE_INSERTED.size() > 256) NOTICE_INSERTED.clear();
			}
			final Object storage = getStorage();
			if (storage == null) {
				Log.w(TAG, "anti_revoke notice skipped: storage unavailable");
				return;
			}
			long createTime = 0L;
			try {
				final Method getBySvrId = sGetBySvrId;
				if (getBySvrId != null && srvId != 0L) {
					final Object original = getBySvrId.invoke(storage, talker, srvId);
					if (original != null) createTime = readCreateTime(original);
				}
			} catch (Throwable failure) {
				Log.w(TAG, "anti_revoke original lookup failed type=" + failure.getClass().getSimpleName());
			}
			final String name = parseQuotedName(replaceMsg) != null ? parseQuotedName(replaceMsg) : talker;
			final String notice = "\"" + name + "\" 尝试撤回上一条信息[已阻止]";
			long insertTime = createTime > 0 ? createTime + 1L : System.currentTimeMillis() / 1000L;
			final long insertedId = insertSystemMessage(storage, talker, notice, insertTime);
			if (insertedId > 0) {
				Log.i(TAG, "anti_revoke notice inserted talker=" + talker + " time=" + insertTime + " msgId=" + insertedId);
			} else {
				Log.w(TAG, "anti_revoke notice insert failed talker=" + talker + " ret=" + insertedId);
			}
		} catch (Throwable failure) {
			Log.w(TAG, "anti_revoke notice failed type=" + failure.getClass().getSimpleName()
					+ (failure.getMessage() != null ? " msg=" + failure.getMessage() : ""));
		}
	}

	private static long insertSystemMessage(Object storage, String talker, String content, long createTime) throws Throwable {
		final ContentValues values = new ContentValues();
		values.put("msgId", 0);
		values.put("msgSvrId", createTime + 100000L + (System.nanoTime() & 0xFFFF));
		values.put("type", SYSTEM_MESSAGE_TYPE);
		values.put("status", 3);
		values.put("createTime", createTime);
		values.put("talker", talker);
		values.put("content", content);
		values.put("isSend", 0);
		final Object msg = sMsgClass.getDeclaredConstructor().newInstance();
		convertFrom(msg, values);
		final Method insert = sInsertMessage;
		if (insert == null) throw new NoSuchMethodException("g9.Zb");
		final Object ret = insert.invoke(storage, msg);
		return ret instanceof Number ? ((Number) ret).longValue() : 0L;
	}

	private static void convertFrom(Object msg, ContentValues values) throws Throwable {
		Method method = sConvertFrom;
		if (method == null) {
			for (Class<?> current = msg.getClass(); current != null && current != Object.class; current = current.getSuperclass()) {
				for (Method candidate : current.getDeclaredMethods()) {
					if (!"convertFrom".equals(candidate.getName())) continue;
					final Class<?>[] params = candidate.getParameterTypes();
					if (params.length == 2 && params[0] == ContentValues.class && params[1] == boolean.class) {
						method = candidate;
						break;
					}
				}
				if (method != null) break;
			}
			if (method == null) throw new NoSuchMethodException("f9.convertFrom");
			method.setAccessible(true);
			sConvertFrom = method;
		}
		method.invoke(msg, values, true);
	}

	private static long readCreateTime(Object msg) {
		try {
			Field field = sCreateTimeField;
			if (field == null) {
				for (Class<?> current = msg.getClass(); current != null && current != Object.class; current = current.getSuperclass()) {
					try {
						field = current.getDeclaredField("field_createTime");
						break;
					} catch (NoSuchFieldException ignored) {}
				}
				if (field == null) return 0L;
				field.setAccessible(true);
				sCreateTimeField = field;
			}
			final Object value = field.get(msg);
			return value instanceof Number ? ((Number) value).longValue() : 0L;
		} catch (Throwable ignored) {
			return 0L;
		}
	}

	private static Object getStorage() {
		Object storage = sStorage;
		if (storage != null) return storage;
		try {
			final Class<?> provider = Class.forName(MSG_STORAGE_PROVIDER_CLASS, false, sLoader);
			final Method b = provider.getMethod("b");
			b.setAccessible(true);
			final Object f = b.invoke(null);
			if (f == null) return null;
			final Method v = f.getClass().getMethod("v");
			v.setAccessible(true);
			storage = v.invoke(f);
			if (storage == null) return null;
			sStorage = storage;
			prepareStorageMethods(storage);
			return storage;
		} catch (Throwable failure) {
			Log.w(TAG, "anti_revoke storage lookup failed type=" + failure.getClass().getSimpleName());
			return null;
		}
	}

	private static void prepareStorageMethods(Object storage) {
		try {
			final Method getBySvrId = storage.getClass().getMethod("U3", String.class, long.class);
			getBySvrId.setAccessible(true);
			sGetBySvrId = getBySvrId;
		} catch (Throwable ignored) {}
		try {
			final Method insert = storage.getClass().getMethod("Zb", sMsgClass);
			insert.setAccessible(true);
			sInsertMessage = insert;
		} catch (Throwable ignored) {
			try {
				for (Method candidate : storage.getClass().getDeclaredMethods()) {
					if (!"Zb".equals(candidate.getName())) continue;
					if (candidate.getParameterCount() != 1) continue;
					candidate.setAccessible(true);
					sInsertMessage = candidate;
					break;
				}
			} catch (Throwable ignored2) {}
		}
	}

	// ----- shared helpers -----

	private static boolean looksLikeRecallType(int type) {
		final int low = type & TYPE_LOW_MASK;
		return low == RECALL_TYPE_A || low == RECALL_TYPE_B;
	}

	private static boolean looksLikeRecallContent(String content) {
		if (content == null) return false;
		if (content.contains("撤回")) return true;
		final String lower = content.toLowerCase(java.util.Locale.ROOT);
		return lower.contains("recalled") || lower.contains("revokemsg");
	}

	private static int getMsgType(Object msg) {
		try {
			Method m = sMsgType;
			if (m == null) {
				m = msg.getClass().getMethod("getType");
				m.setAccessible(true);
				sMsgType = m;
			}
			final Object value = m.invoke(msg);
			return value instanceof Number ? ((Number) value).intValue() : 0;
		} catch (Throwable ignored) {
			return 0;
		}
	}

	private static String resolveTableName(Object storage, long msgId, Object msg) {
		try {
			if (sTableNameMethod == null) {
				final Method m = storage.getClass().getMethod("jb", long.class, String.class);
				m.setAccessible(true);
				sTableNameMethod = m;
			}
			String talker = "";
			try {
				if (sMsgTalker == null) {
					final Method t = msg.getClass().getMethod("O0");
					t.setAccessible(true);
					sMsgTalker = t;
				}
				final Object value = sMsgTalker.invoke(msg);
				if (value instanceof String) talker = (String) value;
			} catch (Throwable ignored) {}
			final Object table = sTableNameMethod.invoke(storage, msgId, talker);
			return table instanceof String ? (String) table : "message";
		} catch (Throwable ignored) {
			return "message";
		}
	}

	private static boolean isIncomingMessage(Object dbOwner, String table, String where, String[] whereArgs) {
		if (table == null || table.isEmpty() || where == null || whereArgs == null) return false;
		try {
			final Object db = rawDb(dbOwner);
			if (db == null) return false;
			Method rawQuery = sRawQueryB;
			if (rawQuery == null) {
				rawQuery = db.getClass().getMethod("B", String.class, String[].class);
				rawQuery.setAccessible(true);
				sRawQueryB = rawQuery;
			}
			final String sql = "SELECT isSend FROM " + table + " WHERE " + where;
			try (Cursor c = (Cursor) rawQuery.invoke(db, sql, whereArgs)) {
				if (c == null || !c.moveToFirst()) return false;
				final int idx = c.getColumnIndex("isSend");
				if (idx < 0) return false;
				return c.getInt(idx) == 0;
			}
		} catch (Throwable failure) {
			Log.w(TAG, "anti_revoke query failed type=" + failure.getClass().getSimpleName());
			return false;
		}
	}

	private static Object rawDb(Object owner) {
		try {
			if (owner == null) return null;
			// ai5.b0 itself exposes B(String, String[]); g9 stores it in field r.
			if (owner.getClass().getName().equals(SQLITE_WRAPPER_CLASS)) return owner;
			if (sG9DbField == null) {
				final Field f = owner.getClass().getDeclaredField("r");
				f.setAccessible(true);
				sG9DbField = f;
			}
			return sG9DbField.get(owner);
		} catch (Throwable failure) {
			return null;
		}
	}
}
