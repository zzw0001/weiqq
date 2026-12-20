package com.oasisfeng.nevo.decorators.wechat;

import android.content.SharedPreferences;
import android.util.Log;

import com.oasisfeng.nevo.xposed.compat.XC_MethodHook;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import org.json.JSONObject;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import io.github.imnotify.core.adapter.AdapterContext;
import io.github.imnotify.core.config.ModuleSettings;

/**
 * Removes mini-program embedded ads (wcx RemoveEmbeddedAds) for WeChat 8.0.80:
 * - hooks NetSceneJSOperateWxData (nn1.g) constructor JSON requests carrying ad api_name;
 * - clears ad_slot_data fields from BaseTransferRequest responses (oy1.d.b(TransferResultInfo)).
 * Rewarded-video ad slots are left untouched so users can still claim rewards.
 */
final class MiniProgramEmbeddedAdsHook {
	private static final String TAG = "WeChat.Enhance";
	private static final String[] AD_KEYS = { "ad_unit_id", "adunitid", "adUnitId", "pos_id", "ad_slot", "ad_slot_data" };
	private static final Set<String> REWARDED_AD_POS_IDS = new HashSet<>(Arrays.asList(
			"1030436212907001", "5010365819466098", "7090665964306299"
	));

	private MiniProgramEmbeddedAdsHook() {}

	static void install(AdapterContext context, SharedPreferences preferences, String key) {
		final ClassLoader loader = context.classLoader;
		try {
			final Class<?> scene = Class.forName("nn1.g", false, loader);
			int hookedCtors = 0;
			for (Constructor<?> ctor : scene.getDeclaredConstructors()) {
				// The request constructor has many String params (JSON api payload among them).
				int strings = 0;
				for (Class<?> p : ctor.getParameterTypes()) if (p == String.class) strings++;
				if (strings < 2) continue;
				ctor.setAccessible(true);
				XposedBridge.hookMethod(ctor, new XC_MethodHook() {
					@Override protected void beforeHookedMethod(MethodHookParam param) {
						if (!ModuleSettings.readBoolean(preferences, key)) return;
						try {
							for (int i = 0; i < param.args.length; i++) {
								if (!(param.args[i] instanceof String)) continue;
								final String raw = (String) param.args[i];
								final int brace = raw.indexOf('{');
								if (brace < 0) continue;
								final JSONObject json;
								try {
									json = new JSONObject(raw.substring(brace));
								} catch (Throwable notJson) {
									continue;
								}
								if (!isAdApiName(json.optString("api_name"))) continue;
								final JSONObject data = json.optJSONObject("data");
								if (data == null) continue;
								final String posId = data.optString("pos_id");
								if (posId.isEmpty() || REWARDED_AD_POS_IDS.contains(posId)) continue;
								for (String adKey : AD_KEYS) data.remove(adKey);
								param.args[i] = raw.substring(0, brace) + json;
								Log.i(TAG, "embedded_ads stripped api=" + json.optString("api_name"));
							}
						} catch (Throwable failure) {
							Log.w(TAG, "embedded_ads request failed type=" + failure.getClass().getSimpleName());
						}
					}
				});
				hookedCtors++;
			}
			Log.i(TAG, "embedded_ads hooked=nn1.g ctors=" + hookedCtors);
		} catch (Throwable failure) {
			Log.w(TAG, "embedded_ads scene hook unavailable type=" + failure.getClass().getSimpleName());
		}

		try {
			final Class<?> resultInfo = Class.forName("com.tencent.mm.plugin.brandservice.api.TransferResultInfo", false, loader);
			final Class<?> handler = Class.forName("oy1.d", false, loader);
			final Method onLoad = handler.getDeclaredMethod("b", resultInfo);
			onLoad.setAccessible(true);
			XposedBridge.hookMethod(onLoad, new XC_MethodHook() {
				@Override protected void beforeHookedMethod(MethodHookParam param) {
					if (!ModuleSettings.readBoolean(preferences, key)) return;
					try {
						if (param.args.length == 0 || param.args[0] == null) return;
						final Object info = param.args[0];
						for (Field containerField : info.getClass().getDeclaredFields()) {
							final Class<?> type = containerField.getType();
							if (type.isPrimitive() || type == String.class || type.isArray()) continue;
							containerField.setAccessible(true);
							final Object proto = containerField.get(info);
							if (proto == null) continue;
							for (Field field : proto.getClass().getDeclaredFields()) {
								if (field.getType() != String.class) continue;
								field.setAccessible(true);
								final Object value = field.get(proto);
								if (!(value instanceof String) || ((String) value).isEmpty()) continue;
								final JSONObject json;
								try {
									json = new JSONObject((String) value);
								} catch (Throwable notJson) {
									continue;
								}
								if (json.has("ad_slot_data")) {
									field.set(proto, "{}");
									Log.i(TAG, "embedded_ads cleared response ad_slot_data");
								}
							}
						}
					} catch (Throwable failure) {
						Log.w(TAG, "embedded_ads response failed type=" + failure.getClass().getSimpleName());
					}
				}
			});
			Log.i(TAG, "embedded_ads hooked=oy1.d.b(TransferResultInfo)");
		} catch (Throwable failure) {
			Log.w(TAG, "embedded_ads transfer hook unavailable type=" + failure.getClass().getSimpleName());
		}
	}

	private static boolean isAdApiName(String name) {
		if (name == null || name.isEmpty()) return false;
		final String lower = name.toLowerCase(java.util.Locale.ROOT);
		return lower.contains("advert") || lower.contains("adunit") || lower.contains("ad_unit");
	}
}
