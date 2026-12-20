package com.oasisfeng.nevo.decorators.wechat;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;
import com.oasisfeng.nevo.decorators.wechat.BuildConfig;
import com.oasisfeng.nevo.xposed.compat.XC_MethodHook;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;
import com.oasisfeng.nevo.xposed.compat.XposedHelpers;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.libxposed.api.XposedInterface;

/** Version-checked adapters for WeChat's thumbnail pipeline; never invokes a download. */
final class WeChatImageEvents {
	private static final String[] THUMB_PATH_KEYS = {
			"key_write_hd_thumb_path", "key_hd_thumb_path", "key_write_thumb_path", "key_thumb_path"
	};
	final ImageEventIndex index = new ImageEventIndex();
	private volatile boolean available;
	private Method realPath;
	private interface MidImagePath { String resolve(ImageEventIndex.Entry event) throws ReflectiveOperationException; }
	private MidImagePath midImagePath;

	String midImagePath(ImageEventIndex.Entry event) {
		if (midImagePath == null || event.message == null) return null;
		try { return midImagePath.resolve(event); }
		catch (ReflectiveOperationException | RuntimeException failure) {
			if (BuildConfig.DEBUG) log("mid_path_failed", "type=" + failure.getClass().getSimpleName());
			return null;
		}
	}

	private static MidImagePath resolveMidImage(ClassLoader loader, Resolved resolved, String resourcePackage) throws ReflectiveOperationException {
		Class<?> descriptor = Class.forName(resourcePackage + ".x", false, loader);
		Class<?> kind = Class.forName(resourcePackage + ".e0", false, loader);
		if (!kind.isEnum()) throw new IllegalStateException("Invalid image kind");
		Object mid = WeChatReflect.staticMethod(kind, "valueOf", kind, String.class).invoke(null, "MID_IMAGE");
		Method create = WeChatReflect.staticMethod(descriptor, "a", descriptor, resolved.pathMethod.getParameterTypes()[0], kind);
		Method path = WeChatReflect.staticMethod(Class.forName(resourcePackage + ".y", false, loader), "g", String.class,
				descriptor, Boolean.class, boolean.class, int.class, Object.class);
		return event -> {
			Object message = event.message.get();
			if (message == null || !create.getParameterTypes()[0].isInstance(message)
					|| resolved.msgSvrId.getLong(message) != event.msgSvrId
					|| !event.talker.equals(resolved.talker.invoke(message))
					|| !event.key.equals(event.talker + ':' + resolved.id.invoke(message))) return null;
			Object media = create.invoke(null, message, mid);
			return media == null ? null : (String) path.invoke(null, media, null, false, 3, null);
		};
	}

	static void log(String stage, String details) {
		if (BuildConfig.DEBUG) Log.i("WeChatDecorator", "NX_IMAGE stage=" + stage + " " + details);
	}

	void install(Context context, ClassLoader loader, WeChatProfileSelector selector, WeChatProfileSelector.Cache cache) {
		if (available) return;
		String stage = "version";
		try {
			WeChatProfileSelector.BuildId build = WeChatProfileSelector.BuildId.ofWeChat(context);
			NameResolver resolver = name -> Class.forName(name, false, loader);
			Map<String, Resolved> resolvedByLabel = new HashMap<>();
			WeChatProfileSelector.Selection<WeChatImageProfile> choice = selector.select("image_events",
					build, WeChatImageProfile.CANDIDATES, p -> {
						Resolved resolved = resolve(p, resolver);
						resolvedByLabel.put(p.label, resolved);
						return resolved != null;
					}, cache);
			WeChatImageProfile profile = choice.profile;
			if (profile == null) {
				log("events_unavailable", "reason=" + choice.kind.name().toLowerCase()); return;
			}
			stage = "signature";
			Resolved resolved = resolvedByLabel.get(profile.label);
			if (resolved == null) resolved = resolve(profile, resolver);
			if (choice.kind == WeChatProfileSelector.MatchKind.EXACT && profile.resourcePackage != null) {
				try { midImagePath = resolveMidImage(loader, resolved, profile.resourcePackage); }
				catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
					log("mid_path_unavailable", "type=" + failure.getClass().getSimpleName());
				}
			}
            stage = "hooks";
            if (!installResolved(resolved, (method, callback) -> {
                XposedInterface.HookHandle handle = XposedBridge.hookMethod(method, callback);
                return handle == null ? null : handle::unhook;
            })) {
                log("events_unavailable", "stage=hooks type=" + lastHookFailureType);
                return;
            }
			log("events_ready", "profile=" + profile.label + " match=" + choice.kind.name().toLowerCase() + " midPath=" + (midImagePath != null) + " base="
					+ resolved.base.getDeclaringClass().getSimpleName() + "." + resolved.base.getName());
		} catch (Throwable failure) {
			XposedBridge.rethrowFrameworkError(failure);
			available = false;
			log("events_unavailable", "stage=" + stage + " type=" + failure.getClass().getSimpleName());
		}
	}

    private String lastHookFailureType;
    boolean installResolved(Resolved resolved, Hooker hooker) {
        if (available) return true;
        AtomicBoolean active = new AtomicBoolean();
        List<Runnable> unhooks = new ArrayList<>(5);
        try {
			Class<?> simple = resolved.simple;
			Field base = resolved.base;
			Field msgSvrId = resolved.msgSvrId;
			Method stateGet = resolved.stateGet;
			Method stringAt = resolved.stringAt;
			Method longAt = resolved.longAt;
			Method intAt = resolved.intAt;
			Method talker = resolved.talker;
			Method id = resolved.id;
			Method created = resolved.created;
			Method type = resolved.type;
			Method sender = resolved.sender;
			Method serverId = resolved.serverId;
			Method pathMethod = resolved.pathMethod;
			Method realPath = resolved.realPath;
			Method initial = resolved.initial;
			Method remote = resolved.remote;
			Method local = resolved.local;
			this.realPath = realPath;

			XC_MethodHook pipeline = new XC_MethodHook() {
				@Override protected void afterHookedMethod(MethodHookParam param) {
					if (!active.get() || param.hasThrowable()) return;
					try {
						Object data = stateGet.invoke(param.args[0], "key_msg_info");
						if (!simple.isInstance(data)) return;
						int offset = base.getInt(data);
						if (offset < 0 || offset > 256 || ((Number) intAt.invoke(data, offset + 9)).intValue() != 0
								|| ((Number) intAt.invoke(data, offset + 4)).intValue() != 3) return;
						List<ImageEventIndex.Path> paths = new ArrayList<>();
						for (String key : THUMB_PATH_KEYS) {
							Object value = stateGet.invoke(param.args[0], key);
							if (BuildConfig.DEBUG) log("path_field", "field=" + key + " present=" + (value instanceof String)
									+ " empty=" + (value instanceof String && ((String) value).isEmpty()));
							if (value instanceof String) paths.add(new ImageEventIndex.Path((String) value,
									key.indexOf("hd_thumb") >= 0 ? ImagePreviewPolicy.QUALITY_HD_THUMBNAIL : ImagePreviewPolicy.QUALITY_THUMBNAIL));
						}
						// simplemsginfo createTime is copied from message.getCreateTime(), in milliseconds.
						long createdMillis = ((Number) longAt.invoke(data, offset + 2)).longValue();
						index.putRanked((String) stringAt.invoke(data, offset + 3), ((Number) longAt.invoke(data, offset)).longValue(),
								0, createdMillis, paths, SystemClock.elapsedRealtime());
						if (BuildConfig.DEBUG) log("event", "source=pipeline paths=" + paths.size() + " createdMs=" + createdMillis);
					} catch (Exception failure) {
						if (BuildConfig.DEBUG) log("event_error", "type=" + failure.getClass().getSimpleName());
					}
				}
			};
			addHook(unhooks, hooker.hook(initial, pipeline));
			addHook(unhooks, hooker.hook(remote, pipeline));
			addHook(unhooks, hooker.hook(local, pipeline));
			addHook(unhooks, hooker.hook(serverId, new XC_MethodHook() {
				@Override protected void afterHookedMethod(MethodHookParam param) {
					if (!active.get() || param.hasThrowable() || !(param.getResult() instanceof Number)) return;
					try {
						Object data = param.thisObject;
						long value = ((Number) param.getResult()).longValue();
						if (value <= 0 || ((Number) type.invoke(data)).intValue() != 3
								|| ((Number) sender.invoke(data)).intValue() != 0) return;
						index.putIdentity((String) talker.invoke(data), ((Number) id.invoke(data)).longValue(),
								value, ((Number) created.invoke(data)).longValue(), SystemClock.elapsedRealtime(), midImagePath != null ? data : null);
						if (BuildConfig.DEBUG) log("identity", "serverId=true");
					} catch (Exception failure) {
						if (BuildConfig.DEBUG) log("identity_error", "type=" + failure.getClass().getSimpleName());
					}
				}
			}));
			addHook(unhooks, hooker.hook(pathMethod, new XC_MethodHook() {
				@Override protected void afterHookedMethod(MethodHookParam param) {
					if (!active.get() || param.hasThrowable() || param.args[0] == null || !(param.getResult() instanceof String)) return;
					try {
						Object data = param.args[0];
						if (((Number) type.invoke(data)).intValue() != 3 || ((Number) sender.invoke(data)).intValue() != 0) return;
						long localId = ((Number) id.invoke(data)).longValue();
						long svrId = msgSvrId.getLong(data);
						index.put((String) talker.invoke(data), localId, localId > 0 ? svrId : 0,
								((Number) created.invoke(data)).longValue(), Arrays.asList((String) param.getResult()), SystemClock.elapsedRealtime());
						if (BuildConfig.DEBUG) log("event", "source=message_path serverId=" + (svrId > 0));
					} catch (Exception failure) {
						if (BuildConfig.DEBUG) log("event_error", "type=" + failure.getClass().getSimpleName());
					}
				}
			}));
			active.set(true);
			available = true;
			return true;

        } catch (Throwable failure) {
            active.set(false);
            available = false;
            for (int i = unhooks.size() - 1; i >= 0; i--) {
                try { unhooks.get(i).run(); }
                catch (Throwable cleanup) {
                    XposedBridge.rethrowFrameworkError(cleanup);
                    log("events_unhook_failed", "type=" + cleanup.getClass().getSimpleName());
                }
            }
            XposedBridge.rethrowFrameworkError(failure);
            lastHookFailureType = failure.getClass().getSimpleName();
            return false;
        }
    }

	private static void addHook(List<Runnable> unhooks, Runnable unhook) {
		if (unhook != null) unhooks.add(unhook);
	}

	boolean isAvailable() { return available; }
	String resolvePath(String path) throws Exception { return (String) realPath.invoke(null, path, false); }

	interface NameResolver { Class<?> find(String name) throws ClassNotFoundException; }
	interface Hooker { Runnable hook(Method method, XC_MethodHook callback) throws Throwable; }
	static final class Resolved {
		final Class<?> simple;
		final Field base,msgSvrId;
		final Method stateGet,stringAt,longAt,intAt,talker,id,created,type,sender,serverId,pathMethod,realPath,initial,remote,local;
		Resolved(Class<?> simple, Field base, Field msgSvrId, Method stateGet, Method stringAt, Method longAt, Method intAt, Method talker, Method id, Method created, Method type, Method sender, Method serverId, Method pathMethod, Method realPath, Method initial, Method remote, Method local) {
			this.simple = simple;
			this.base = base;
			this.msgSvrId = msgSvrId;
			this.stateGet = stateGet;
			this.stringAt = stringAt;
			this.longAt = longAt;
			this.intAt = intAt;
			this.talker = talker;
			this.id = id;
			this.created = created;
			this.type = type;
			this.sender = sender;
			this.serverId = serverId;
			this.pathMethod = pathMethod;
			this.realPath = realPath;
			this.initial = initial;
			this.remote = remote;
			this.local = local;
		}
	}
	static Resolved resolve(WeChatImageProfile profile, NameResolver resolver) throws ReflectiveOperationException {
		Class<?> state = resolver.find(profile.state);
		Class<?> simple = resolver.find(profile.simple);
		Class<?> msg = resolver.find(profile.message);
		Class<?> flow = resolver.find(profile.flow);
		Method stateGet = WeChatReflect.concreteMethod(state, profile.stateGet, Object.class, String.class);
		// Decompiled aliases such as f473340d exist only in JADX output; resolve the real obfuscated field.
		Field base = WeChatReflect.instanceField(simple, "d", int.class);
		Field msgSvrId = WeChatReflect.instanceField(msg, "field_msgSvrId", long.class);
		Method stringAt = WeChatReflect.concreteMethod(simple, "getString", String.class, int.class);
		Method longAt = WeChatReflect.concreteMethod(simple, "getLong", long.class, int.class);
		Method intAt = WeChatReflect.concreteMethod(simple, "getInteger", int.class, int.class);
		Method talker = WeChatReflect.concreteMethod(msg, profile.talker, String.class);
		Method id = WeChatReflect.concreteMethod(msg, "getMsgId", long.class);
		Method created = WeChatReflect.concreteMethod(msg, "getCreateTime", long.class);
		Method type = WeChatReflect.concreteMethod(msg, "getType", int.class);
		Method sender = WeChatReflect.concreteMethod(msg, profile.sender, int.class);
		Method serverId = WeChatReflect.concreteMethod(msg, profile.serverId, long.class);
		Method pathMethod = XposedHelpers.findMethodExact(resolver.find(profile.pathOwner), profile.pathMethod, msg, String.class, boolean.class);
		if (pathMethod.getReturnType() != String.class || Modifier.isAbstract(pathMethod.getModifiers())
				|| (!profile.staticPathMethod && Modifier.isStatic(pathMethod.getModifiers())))
			throw new IllegalStateException("Invalid message path signature");
		Method realPath = WeChatReflect.staticMethod(resolver.find(profile.vfs), "i", String.class, String.class, boolean.class);
		Class<?> action = resolver.find(profile.result);
		Method initial = WeChatReflect.concreteMethod(flow, "l", action, state);
		Method remote = WeChatReflect.concreteMethod(flow, "handleDataFromRemote", action, state, resolver.find(profile.remote));
		Method local = WeChatReflect.concreteMethod(flow, "handleDataFromFile", action, state, resolver.find(profile.local));
		return new Resolved(simple, base, msgSvrId, stateGet, stringAt, longAt, intAt, talker, id, created, type, sender, serverId, pathMethod, realPath, initial, remote, local);
	}
}
