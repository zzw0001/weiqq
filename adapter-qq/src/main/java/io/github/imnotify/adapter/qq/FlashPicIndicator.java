package io.github.imnotify.adapter.qq;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.RelativeLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.lang.reflect.Method;
import java.util.List;

import io.github.imnotify.core.config.ModuleSettings;
import io.github.imnotify.core.enhance.HookGuard;
import io.github.imnotify.core.enhance.PluginContext;

/**
 * Adds a small "闪照" caption underneath a flash picture that FlashPicHook converted to a normal
 * picture. Verified on QQ 9.2.70/13350: AIOPicContentComponent.z1(int, aio.data.msglist.a, List)
 * binds a picture message; A1() returns the RelativeLayout content bubble and C1() the image view.
 * The caption is a normal child of that RelativeLayout positioned below the image, so the bubble
 * simply grows to fit it. Only the local msgId in memory is matched; no message content is logged.
 */
final class FlashPicIndicator {
	private static final String LABEL_TAG = "imnotify_flash_label";

	private FlashPicIndicator() {}

	static void install(@NonNull PluginContext context, @NonNull String key) throws Throwable {
		final ClassLoader loader = context.classLoader();
		final Class<?> picComponent = Class.forName(
				QQEnhanceProfile.TARGET_AIO_PIC_CONTENT_COMPONENT, false, loader);
		final Class<?> msgItemBase = Class.forName(
				QQEnhanceProfile.TARGET_AIO_DATA_MSG_ITEM, false, loader);
		final Method bindMethod;
		try {
			bindMethod = picComponent.getMethod("z1", int.class, msgItemBase, List.class);
		} catch (NoSuchMethodException missing) {
			throw new NoSuchMethodException("AIOPicContentComponent.z1(...)");
		}
		if (bindMethod.getReturnType() != void.class) {
			throw new NoSuchMethodException("AIOPicContentComponent.z1(...)");
		}
		final Method getContent = picComponent.getMethod("A1");
		if (getContent.getReturnType() != View.class) {
			throw new NoSuchMethodException("AIOPicContentComponent.A1()");
		}
		final Method getImageView = picComponent.getMethod("C1");
		if (getImageView.getReturnType() != View.class) {
			throw new NoSuchMethodException("AIOPicContentComponent.C1()");
		}
		final Method getMsgId = msgItemBase.getMethod("getMsgId");
		if (getMsgId.getParameterCount() != 0 || getMsgId.getReturnType() != long.class) {
			throw new NoSuchMethodException("aio.data.msglist.a.getMsgId()");
		}
		final SharedPreferences preferences = context.preferences();

		XposedBridge.hookMethod(bindMethod, HookGuard.after(
				QQEnhanceProfile.ID_FLASH_PIC, "flash_pic_caption", context.failures(),
				param -> {
					if (param.args == null || param.args.length < 2
							|| !msgItemBase.isInstance(param.args[1])) return;
					final Object msgIdObj = getMsgId.invoke(param.args[1]);
					final long msgId = msgIdObj instanceof Long ? (Long) msgIdObj : 0L;
					final boolean marked = ModuleSettings.readBoolean(preferences, key)
							&& QQMessageMarks.isFlash(msgId);
					final Object contentObj = getContent.invoke(param.thisObject);
					if (!(contentObj instanceof RelativeLayout)) return;
					final RelativeLayout container = (RelativeLayout) contentObj;
					TextView label = container.findViewWithTag(LABEL_TAG);
					if (!marked) {
						if (label != null) container.removeView(label);
						return;
					}
					if (label != null) {
						label.setVisibility(View.VISIBLE);
						return;
					}
					final Object imageObj = getImageView.invoke(param.thisObject);
					if (!(imageObj instanceof View)) return;
					final View image = (View) imageObj;
					final int imageId = image.getId();
					if (imageId == View.NO_ID) return;
					final Context uiContext = container.getContext();
					if (uiContext == null) return;
					label = createLabel(uiContext);
					final RelativeLayout.LayoutParams params = new RelativeLayout.LayoutParams(
							ViewGroup.LayoutParams.WRAP_CONTENT,
							ViewGroup.LayoutParams.WRAP_CONTENT);
					params.addRule(RelativeLayout.BELOW, imageId);
					params.addRule(RelativeLayout.ALIGN_LEFT, imageId);
					params.topMargin = dp(uiContext, 1f);
					params.bottomMargin = dp(uiContext, 4f);
					container.addView(label, params);
				}));
	}

	@NonNull private static TextView createLabel(@NonNull Context context) {
		final TextView label = new TextView(context);
		label.setText("闪照");
		label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
		label.setTextColor(0xFF8A8A8A);
		label.setIncludeFontPadding(false);
		label.setTag(LABEL_TAG);
		label.setClickable(false);
		label.setFocusable(false);
		label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
		return label;
	}

	private static int dp(@Nullable Context context, float value) {
		if (context == null) return (int) value;
		return Math.round(value * context.getResources().getDisplayMetrics().density);
	}
}
