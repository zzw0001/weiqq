package com.oasisfeng.nevo.decorators.wechat;

import android.content.SharedPreferences;
import android.util.Log;

import com.oasisfeng.nevo.xposed.compat.XC_MethodHook;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import io.github.imnotify.core.adapter.AdapterContext;
import io.github.imnotify.core.config.ModuleSettings;

/**
 * Removes ads from Official Account article/feed responses (wcx RemoveArticleAds +
 * RemoveOfficialAccountAds). Hooks NetSceneBase.dispatch (com.tencent.mm.modelbase.n1) and wraps
 * the network callback; responses for cgi 21909 / known biz feed URIs are rewritten by a small
 * wire-format walker that clears embedded ad-control JSON keys.
 */
final class OfficialAccountAdBlockHook {
	private static final String TAG = "WeChat.Enhance";
	private static final String NET_SCENE_BASE = "com.tencent.mm.modelbase.n1";
	private static final String CALLBACK_INTERFACE = "com.tencent.mm.network.l0";
	private static final int CGI_ARTICLE_AD = 21909;
	private static final String[] TARGET_URI_PARTS = {
			"/cgi-bin/mmbiz-bin/timeline/bizmsgresortv2",
			"/cgi-bin/mmbiz-bin/timeline/getrecommendfeedsv2",
			"/cgi-bin/mmbiz-bin/batchgetmsglist",
			"/cgi-bin/micromsg-bin/finderbatchgetobjectasyncloadinfo",
	};

	private OfficialAccountAdBlockHook() {}

	static void install(AdapterContext context, SharedPreferences preferences, String key) throws Throwable {
		final ClassLoader loader = context.classLoader;
		final Class<?> base = Class.forName(NET_SCENE_BASE, false, loader);
		final Class<?> networkScene = Class.forName("com.tencent.mm.network.s", false, loader);
		final Class<?> reqResp = Class.forName("com.tencent.mm.network.y0", false, loader);
		final Class<?> callback = Class.forName(CALLBACK_INTERFACE, false, loader);
		final Method dispatch = base.getDeclaredMethod("dispatch", networkScene, reqResp, callback);
		dispatch.setAccessible(true);
		XposedBridge.hookMethod(dispatch, new XC_MethodHook() {
			@Override protected void beforeHookedMethod(MethodHookParam param) {
				if (!ModuleSettings.readBoolean(preferences, key)) return;
				if (param.args.length < 3 || param.args[2] == null) return;
				final Object scene = param.args[0];
				final Object original = param.args[2];
				if (Proxy.isProxyClass(original.getClass())) return;
				try {
					param.args[2] = Proxy.newProxyInstance(loader, new Class<?>[] { callback }, new CallbackProxy(scene, original, callback, preferences, key));
				} catch (Throwable failure) {
					Log.w(TAG, "article_ads proxy failed type=" + failure.getClass().getSimpleName());
				}
			}
		});
		Log.i(TAG, "article_ads hooked=com.tencent.mm.modelbase.n1.dispatch");
	}

	private static final class CallbackProxy implements InvocationHandler {
		private final Object scene, original;
		private final SharedPreferences preferences;
		private final String key;

		CallbackProxy(Object scene, Object original, Class<?> callbackInterface, SharedPreferences preferences, String key) {
			this.scene = scene;
			this.original = original;
			this.preferences = preferences;
			this.key = key;
		}

		@Override public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
			final String name = method.getName();
			if ("hashCode".equals(name)) return original.hashCode();
			if ("toString".equals(name)) return original.toString();
			if ("equals".equals(name)) return proxy == (args == null ? null : args[0]);
			if ("onGYNetEnd".equals(name) && args != null && args.length >= 5 && args[4] != null) {
				try {
					if (ModuleSettings.readBoolean(preferences, key)) tamperResponse(scene, args[4]);
				} catch (Throwable failure) {
					Log.w(TAG, "article_ads tamper failed type=" + failure.getClass().getSimpleName());
				}
			}
			return method.invoke(original, args);
		}
	}

	private static void tamperResponse(Object scene, Object respV0) {
		final String uri = asString(invokeNoArg(scene, "getUri"));
		final int cgiId = asInt(invokeNoArg(scene, "getType"));
		if (!isTarget(uri, cgiId)) return;

		Object wrapper = null, pb = null;
		try {
			wrapper = getField(respV0, "b", 4);
			if (wrapper == null) wrapper = invokeNoArg(respV0, "getRespObj");
			if (wrapper == null) return;
			pb = getField(wrapper, "a", 4);
			if (pb == null) return;
		} catch (Throwable failure) {
			return;
		}
		try {
			final Method toBytes = findMethod(pb.getClass(), "toByteArray", 0);
			if (toBytes == null) return;
			toBytes.setAccessible(true);
			final byte[] originalBytes = (byte[]) toBytes.invoke(pb);
			if (originalBytes == null || originalBytes.length == 0) return;
			final byte[] tampered = cleanProtobuf(originalBytes, 0);
			if (tampered == null) return;
			final Method parseFrom = findStaticMethod(pb.getClass(), "parseFrom", 1);
			if (parseFrom == null) return;
			parseFrom.setAccessible(true);
			final Object parsed = parseFrom.invoke(null, (Object) tampered);
			if (parsed == null) return;
			final Field a = findFieldByName(wrapper.getClass(), "a");
			if (a == null) return;
			a.setAccessible(true);
			a.set(wrapper, parsed);
			Log.i(TAG, "article_ads cleaned uri=" + uri + " cgiId=" + cgiId + " bytes=" + originalBytes.length + "->" + tampered.length);
		} catch (Throwable failure) {
			Log.w(TAG, "article_ads write-back failed type=" + failure.getClass().getSimpleName());
		}
	}

	private static boolean isTarget(String uri, int cgiId) {
		if (cgiId == CGI_ARTICLE_AD) return true;
		if (uri == null) return false;
		for (String part : TARGET_URI_PARTS) if (uri.contains(part)) return true;
		return false;
	}

	// ----- minimal protobuf wire walker: recurse into length-delimited fields and clean embedded ad JSON -----

	private static byte[] cleanProtobuf(byte[] data, int depth) {
		if (depth > 6) return null;
		try {
			final ByteArrayOutputStream out = new ByteArrayOutputStream(data.length);
			int pos = 0, changed = 0;
			while (pos < data.length) {
				final Varint tag = readVarint(data, pos);
				if (tag == null) return null;
				pos = tag.next;
				final int fieldNumber = (int) (tag.value >>> 3);
				final int wireType = (int) (tag.value & 7);
				if (fieldNumber == 0) return null;
				writeVarint(out, tag.value);
				switch (wireType) {
					case 0: { // varint
						final Varint v = readVarint(data, pos);
						if (v == null) return null;
						out.write(data, pos, v.next - pos);
						pos = v.next;
						break;
					}
					case 1: { // fixed64
						if (pos + 8 > data.length) return null;
						out.write(data, pos, 8);
						pos += 8;
						break;
					}
					case 2: { // length-delimited
						final Varint len = readVarint(data, pos);
						if (len == null) return null;
						pos = len.next;
						final int size = (int) len.value;
						if (size < 0 || pos + size > data.length) return null;
						final byte[] payload = new byte[size];
						System.arraycopy(data, pos, payload, 0, size);
						pos += size;
						byte[] newPayload = cleanPayload(payload, depth);
						if (newPayload != null && !java.util.Arrays.equals(payload, newPayload)) {
							writeVarint(out, newPayload.length);
							out.write(newPayload);
							changed++;
						} else {
							writeVarint(out, size);
							out.write(payload);
						}
						break;
					}
					case 5: { // fixed32
						if (pos + 4 > data.length) return null;
						out.write(data, pos, 4);
						pos += 4;
						break;
					}
					default:
						return null; // unsupported group/unknown: keep original bytes untouched
				}
			}
			return changed > 0 ? out.toByteArray() : null;
		} catch (Throwable failure) {
			return null;
		}
	}

	private static byte[] cleanPayload(byte[] payload, int depth) {
		if (payload.length >= 2 && payload[0] == '{' && payload[payload.length - 1] == '}') {
			try {
				final String text = new String(payload, StandardCharsets.UTF_8);
				final JSONObject json = new JSONObject(text);
				if (cleanJsonNode(json)) return json.toString().getBytes(StandardCharsets.UTF_8);
			} catch (Throwable ignored) {}
			return null;
		}
		return cleanProtobuf(payload, depth + 1);
	}

	private static boolean cleanJsonNode(Object node) {
		boolean changed = false;
		if (node instanceof JSONObject) {
			final JSONObject obj = (JSONObject) node;
			// 1) clear this object's own ad-control keys
			for (String k : new String[] { "ad_slot_data", "advertisement_info", "no_ad_indicator_info" }) {
				if (obj.has(k)) {
					try { obj.put(k, new JSONArray()); changed = true; } catch (Throwable ignored) {}
				}
			}
			if (obj.has("advertisement_num")) {
				try { obj.put("advertisement_num", 0); changed = true; } catch (Throwable ignored) {}
			}
			if (obj.has("check_ad_resp")) {
				try {
					final JSONObject shell = new JSONObject();
					shell.put("aid", "0");
					shell.put("del_aid", new JSONArray());
					shell.put("offline_aid", new JSONArray());
					shell.put("online_aid", new JSONArray());
					obj.put("check_ad_resp", shell);
					changed = true;
				} catch (Throwable ignored) {}
			}
			// 2) recurse into children; embedded stringified JSON gets parsed/cleaned too
			final List<String> keys = new ArrayList<>();
			final Iterator<String> it = obj.keys();
			while (it.hasNext()) keys.add(it.next());
			for (String k : keys) {
				final Object value = obj.opt(k);
				if (value instanceof String) {
					final String s = ((String) value).trim();
					if (s.length() > 2 && s.charAt(0) == '{' && s.charAt(s.length() - 1) == '}'
							&& (s.contains("ad_slot_data") || s.contains("advertisement_info") || s.contains("advertisement_num") || s.contains("check_ad_resp"))) {
						try {
							final JSONObject inner = new JSONObject(s);
							if (cleanJsonNode(inner)) {
								obj.put(k, inner.toString());
								changed = true;
							}
						} catch (Throwable ignored) {}
					}
				} else if (cleanJsonNode(value)) {
					changed = true;
				}
			}
		} else if (node instanceof JSONArray) {
			final JSONArray arr = (JSONArray) node;
			for (int i = 0; i < arr.length(); i++) {
				final Object value = arr.opt(i);
				if (value instanceof String) {
					final String s = ((String) value).trim();
					if (s.length() > 2 && s.charAt(0) == '{' && s.charAt(s.length() - 1) == '}'
							&& (s.contains("ad_slot_data") || s.contains("advertisement_info") || s.contains("advertisement_num") || s.contains("check_ad_resp"))) {
						try {
							final JSONObject inner = new JSONObject(s);
							if (cleanJsonNode(inner)) { arr.put(i, inner.toString()); changed = true; }
						} catch (Throwable ignored) {}
					}
				} else if (cleanJsonNode(value)) changed = true;
			}
		}
		return changed;
	}

	private static final class Varint {
		final long value; final int next;
		Varint(long value, int next) { this.value = value; this.next = next; }
	}

	private static Varint readVarint(byte[] data, int pos) {
		long result = 0; int shift = 0;
		for (int i = 0; i < 10 && pos < data.length; i++) {
			final int b = data[pos++] & 0xFF;
			result |= (long) (b & 0x7F) << shift;
			if ((b & 0x80) == 0) return new Varint(result, pos);
			shift += 7;
		}
		return null;
	}

	private static void writeVarint(ByteArrayOutputStream out, long value) {
		while ((value & ~0x7FL) != 0) {
			out.write((int) ((value & 0x7F) | 0x80));
			value >>>= 7;
		}
		out.write((int) value);
	}

	private static Object invokeNoArg(Object target, String name) {
		try {
			for (Class<?> current = target.getClass(); current != null && current != Object.class; current = current.getSuperclass()) {
				try {
					final Method m = current.getDeclaredMethod(name);
					m.setAccessible(true);
					return m.invoke(target);
				} catch (NoSuchMethodException ignored) {}
			}
		} catch (Throwable ignored) {}
		return null;
	}

	private static Object getField(Object target, String name, int depth) {
		if (target == null || depth <= 0) return null;
		Class<?> current = target.getClass();
		for (int i = 0; current != null && current != Object.class && i < 6; i++, current = current.getSuperclass()) {
			try {
				final Field f = current.getDeclaredField(name);
				f.setAccessible(true);
				return f.get(target);
			} catch (NoSuchFieldException ignored) {}
			catch (Throwable ignored) { return null; }
		}
		return null;
	}

	private static Method findMethod(Class<?> clazz, String name, int params) {
		for (Class<?> current = clazz; current != null && current != Object.class; current = current.getSuperclass()) {
			for (Method m : current.getDeclaredMethods()) {
				if (m.getName().equals(name) && m.getParameterCount() == params) return m;
			}
		}
		return null;
	}

	private static Method findStaticMethod(Class<?> clazz, String name, int params) {
		for (Method m : clazz.getDeclaredMethods()) {
			if (m.getName().equals(name) && m.getParameterCount() == params && java.lang.reflect.Modifier.isStatic(m.getModifiers())) return m;
		}
		return null;
	}

	private static Field findFieldByName(Class<?> clazz, String name) {
		for (Class<?> current = clazz; current != null && current != Object.class; current = current.getSuperclass()) {
			try { return current.getDeclaredField(name); } catch (NoSuchFieldException ignored) {}
		}
		return null;
	}

	private static String asString(Object value) { return value instanceof String ? (String) value : null; }
	private static int asInt(Object value) { return value instanceof Number ? ((Number) value).intValue() : -1; }
}
