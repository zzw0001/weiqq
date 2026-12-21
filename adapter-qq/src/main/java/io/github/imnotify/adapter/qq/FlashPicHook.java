package io.github.imnotify.adapter.qq;

import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.NonNull;

import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import io.github.imnotify.core.config.ModuleSettings;
import io.github.imnotify.core.enhance.HookGuard;
import io.github.imnotify.core.enhance.PluginContext;

/**
 * Displays received flash pictures as normal pictures. Verified on 9.2.70/13350:
 * AIOMsgItem.getMsgRecord() returns a MsgRecord whose subMsgType bit 8192 marks a flash picture.
 * Clearing that bit before callers read the record lets the normal picture message pipeline handle
 * it. This is a high-risk module switch (default off) and only affects UI interpretation of the
 * received record; no message content or database rows are written by the module.
 */
final class FlashPicHook {
	private static final String TAG = "ImNotify.QQ.Enhance";

	private FlashPicHook() {}

	static void install(@NonNull PluginContext context, @NonNull String key) throws Throwable {
		QQEnhanceSupport.requireSupported(context, QQEnhanceProfile.ID_FLASH_PIC);
		final ClassLoader loader = context.classLoader();
		final Class<?> msgRecordClass = Class.forName(
				QQEnhanceProfile.TARGET_MSG_RECORD, false, loader);
		final Class<?> msgItemClass = Class.forName(
				QQEnhanceProfile.TARGET_AIO_MSG_ITEM, false, loader);
		final Method getMsgRecord = msgItemClass.getDeclaredMethod("getMsgRecord");
		if (getMsgRecord.getParameterCount() != 0
				|| getMsgRecord.getReturnType() != msgRecordClass) {
			throw new NoSuchMethodException("AIOMsgItem.getMsgRecord()");
		}
		getMsgRecord.setAccessible(true);
		final Field subMsgTypeField = msgRecordClass.getDeclaredField("subMsgType");
		if (subMsgTypeField.getType() != int.class) {
			throw new NoSuchFieldException("MsgRecord.subMsgType");
		}
		subMsgTypeField.setAccessible(true);
		final SharedPreferences preferences = context.preferences();

		XposedBridge.hookMethod(getMsgRecord, HookGuard.after(
				QQEnhanceProfile.ID_FLASH_PIC, "msg_record_flash_pic",
				context.failures(), param -> {
					if (!ModuleSettings.readBoolean(preferences, key)) return;
					final Object result = param.getResult();
					if (result == null || !msgRecordClass.isInstance(result)) return;
					final int subMsgType = subMsgTypeField.getInt(result);
					final int cleared = clearFlashBit(subMsgType);
					if (cleared != subMsgType) subMsgTypeField.setInt(result, cleared);
				}));
		Log.i(TAG, "installed id=" + QQEnhanceProfile.ID_FLASH_PIC
				+ " target=" + msgItemClass.getName() + ".getMsgRecord");
	}

	static int clearFlashBit(int subMsgType) {
		return (subMsgType & QQEnhanceProfile.MSG_RECORD_FLASH_PIC_BIT) != 0
				? subMsgType & ~QQEnhanceProfile.MSG_RECORD_FLASH_PIC_BIT : subMsgType;
	}
}
