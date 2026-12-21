package io.github.imnotify.adapter.qq;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.oasisfeng.nevo.xposed.compat.XC_MethodHook;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import io.github.imnotify.core.config.ModuleSettings;
import io.github.imnotify.core.enhance.HookFailureStore;
import io.github.imnotify.core.enhance.PluginContext;

/**
 * Adds a "撤回" action to QQ's multi-select toolbar and recalls every selected message through the
 * profiled kernel IMsgService.recallMsg(Contact, long, IOperatorCallback) call. Verified on
 * 9.2.70/13350:
 * - MultiSelectBarVB handles the toolbar; R1() returns its operation LinearLayout, rebuilt by
 *   handleUIState when the selection mode changes;
 * - FrameworkVB.getMUIModel() -> FrameworkVM.getMContext() yields the AIO context expected by
 *   multiForward.b.a.g(aioContext), which returns the currently selected AIOMsgItem list;
 * - each AIOMsgItem.getMsgRecord() carries msgId/chatType/peerUid/guildId.
 * High-risk feature (default off); every failure falls back to the unchanged QQ toolbar.
 */
final class MultiSelectRecallHook {
	private static final String TAG = "ImNotify.QQ.Enhance";
	private static final String BUTTON_TAG = "imnotify_recall_button";
	private static final long RECALL_INTERVAL_MS = 250L;

	private MultiSelectRecallHook() {}

	static void install(@NonNull PluginContext context, @NonNull String key) throws Throwable {
		QQEnhanceSupport.requireSupported(context, QQEnhanceProfile.ID_MULTI_SELECT_RECALL);
		final ClassLoader loader = context.classLoader();
		final Class<?> barClass = Class.forName(
				QQEnhanceProfile.TARGET_MULTI_SELECT_BAR_VB, false, loader);
		final Method onCreateView = requireMethod(barClass, "onCreateView", 1);
		final Method handleUiState = requireMethod(barClass, "handleUIState", 1);
		final Method getOperationLayout = requireMethod(barClass, "R1", 0);
		if (getOperationLayout.getReturnType() != LinearLayout.class) {
			throw new NoSuchMethodException("MultiSelectBarVB.R1()");
		}
		onCreateView.setAccessible(true);
		handleUiState.setAccessible(true);
		getOperationLayout.setAccessible(true);

		final Class<?> frameworkVb = Class.forName(
				"com.tencent.mvi.mvvm.framework.FrameworkVB", false, loader);
		final Method getMuiModel = frameworkVb.getMethod("getMUIModel");
		if (getMuiModel.getParameterCount() != 0) {
			throw new NoSuchMethodException("FrameworkVB.getMUIModel()");
		}
		final Class<?> frameworkVm = Class.forName(
				"com.tencent.mvi.mvvm.framework.FrameworkVM", false, loader);
		final Method getAioContext = frameworkVm.getMethod("getMContext");
		if (getAioContext.getParameterCount() != 0) {
			throw new NoSuchMethodException("FrameworkVM.getMContext()");
		}

		final Class<?> aioContextClass = Class.forName(
				QQEnhanceProfile.TARGET_AIO_CONTEXT, false, loader);
		final Class<?> helperClass = Class.forName(
				QQEnhanceProfile.TARGET_MULTI_SELECT_HELPER, false, loader);
		final Field helperInstance = helperClass.getField("a");
		Method getSelected = null;
		for (Method method : helperClass.getDeclaredMethods()) {
			if (!"g".equals(method.getName())) continue;
			final Class<?>[] params = method.getParameterTypes();
			if (params.length == 1 && params[0] == aioContextClass
					&& List.class.isAssignableFrom(method.getReturnType())) {
				getSelected = method;
				break;
			}
		}
		if (getSelected == null) {
			throw new NoSuchMethodException("multiForward.b.g(AIOContext)");
		}
		getSelected.setAccessible(true);

		final Class<?> recordClass = Class.forName(
				QQEnhanceProfile.TARGET_MSG_RECORD, false, loader);
		final Class<?> msgItemClass = Class.forName(
				QQEnhanceProfile.TARGET_AIO_MSG_ITEM, false, loader);
		final Method getMsgRecord = msgItemClass.getDeclaredMethod("getMsgRecord");
		if (getMsgRecord.getParameterCount() != 0 || getMsgRecord.getReturnType() != recordClass) {
			throw new NoSuchMethodException("AIOMsgItem.getMsgRecord()");
		}
		getMsgRecord.setAccessible(true);
		final Field msgId = requireTypedField(recordClass, "msgId", long.class);
		final Field chatType = requireTypedField(recordClass, "chatType", int.class);
		final Field peerUid = requireTypedField(recordClass, "peerUid", String.class);
		final Field guildId = requireTypedField(recordClass, "guildId", String.class);

		final QQMediaProfile mediaProfile = QQMediaProfile.forVersion(
				QQEnhanceProfile.VERSION_NAME, QQEnhanceProfile.VERSION_CODE);
		if (mediaProfile == null) throw new IllegalStateException("profile_missing");
		final QQKernelBridge bridge = new QQKernelBridge(loader, mediaProfile);
		if (!bridge.isAvailable()) throw new IllegalStateException("kernel_bridge_unavailable");

		final RecallController controller = new RecallController(context.preferences(), key,
				context.failures(), getOperationLayout, getMuiModel, getAioContext, getSelected,
				helperInstance, getMsgRecord, msgId, chatType, peerUid, guildId,
				aioContextClass, recordClass, bridge);

		XposedBridge.hookMethod(onCreateView, new XC_MethodHook() {
			@Override protected void afterHookedMethod(MethodHookParam param) {
				try {
					if (!ModuleSettings.readBoolean(context.preferences(), key)) return;
					controller.inject(param.thisObject);
				} catch (Throwable failure) {
					XposedBridge.rethrowFrameworkError(failure);
					context.failures().record(QQEnhanceProfile.ID_MULTI_SELECT_RECALL,
							"bar_on_create", failure);
				}
			}
		});
		XposedBridge.hookMethod(handleUiState, new XC_MethodHook() {
			@Override protected void afterHookedMethod(MethodHookParam param) {
				try {
					if (!ModuleSettings.readBoolean(context.preferences(), key)) return;
					controller.inject(param.thisObject);
				} catch (Throwable failure) {
					XposedBridge.rethrowFrameworkError(failure);
					context.failures().record(QQEnhanceProfile.ID_MULTI_SELECT_RECALL,
							"bar_ui_state", failure);
				}
			}
		});
		Log.i(TAG, "installed id=" + QQEnhanceProfile.ID_MULTI_SELECT_RECALL
				+ " target=" + barClass.getName() + ".onCreateView/handleUIState");
	}

	private static Method requireMethod(Class<?> clazz, String name, int paramCount)
			throws NoSuchMethodException {
		Method result = null;
		for (Method method : clazz.getDeclaredMethods()) {
			if (!name.equals(method.getName()) || method.getParameterCount() != paramCount) continue;
			if (result != null) throw new IllegalStateException("ambiguous_" + name);
			result = method;
		}
		if (result == null) throw new NoSuchMethodException(clazz.getName() + "." + name);
		return result;
	}

	private static Field requireTypedField(Class<?> clazz, String name, Class<?> type)
			throws NoSuchFieldException {
		final Field field = clazz.getField(name);
		if (field.getType() != type) throw new NoSuchFieldException(clazz.getName() + "." + name);
		field.setAccessible(true);
		return field;
	}

	private static final class RecallController {
		private final SharedPreferences preferences;
		private final String key;
		private final HookFailureStore failures;
		private final Method getOperationLayout, getMuiModel, getAioContext, getSelected;
		private final Field helperInstance, msgId, chatType, peerUid, guildId;
		private final Method getMsgRecord;
		private final Class<?> aioContextClass, recordClass;
		private final QQKernelBridge bridge;
		private final Handler mainHandler = new Handler(Looper.getMainLooper());

		RecallController(SharedPreferences preferences, String key, HookFailureStore failures,
				Method getOperationLayout, Method getMuiModel, Method getAioContext,
				Method getSelected, Field helperInstance, Method getMsgRecord, Field msgId,
				Field chatType, Field peerUid, Field guildId, Class<?> aioContextClass,
				Class<?> recordClass, QQKernelBridge bridge) {
			this.preferences = preferences;
			this.key = key;
			this.failures = failures;
			this.getOperationLayout = getOperationLayout;
			this.getMuiModel = getMuiModel;
			this.getAioContext = getAioContext;
			this.getSelected = getSelected;
			this.helperInstance = helperInstance;
			this.getMsgRecord = getMsgRecord;
			this.msgId = msgId;
			this.chatType = chatType;
			this.peerUid = peerUid;
			this.guildId = guildId;
			this.aioContextClass = aioContextClass;
			this.recordClass = recordClass;
			this.bridge = bridge;
		}

		void inject(@Nullable Object vb) throws Throwable {
			if (vb == null) return;
			final Object layoutObj = getOperationLayout.invoke(vb);
			if (!(layoutObj instanceof LinearLayout)) return;
			final LinearLayout layout = (LinearLayout) layoutObj;
			for (int i = 0; i < layout.getChildCount(); i++) {
				if (BUTTON_TAG.equals(layout.getChildAt(i).getTag())) return;
			}
			final Context context = layout.getContext();
			if (context == null) return;
			final TextView button = new TextView(context);
			button.setText("撤回");
			button.setContentDescription("撤回所选消息");
			button.setTag(BUTTON_TAG);
			button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
			button.setTypeface(Typeface.DEFAULT_BOLD);
			button.setGravity(Gravity.CENTER);
			final int padding = Math.round(context.getResources().getDisplayMetrics().density * 10f);
			button.setPadding(padding, 0, padding, 0);
			button.setTextColor(resolveTextColor(context));
			button.setBackgroundColor(Color.TRANSPARENT);
			button.setOnClickListener(view -> onRecallClicked(vb, context));
			final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
					LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT);
			params.gravity = Gravity.CENTER_VERTICAL;
			int insertIndex = layout.getChildCount();
			if (insertIndex > 0) {
				final ViewGroup.LayoutParams lastParams = layout.getChildAt(insertIndex - 1).getLayoutParams();
				if (lastParams instanceof LinearLayout.LayoutParams) {
					final LinearLayout.LayoutParams last = (LinearLayout.LayoutParams) lastParams;
					if (last.width == 0 && last.weight > 0f) insertIndex--;
				}
			}
			layout.addView(button, insertIndex, params);
		}

		private void onRecallClicked(@Nullable Object vb, @NonNull Context context) {
			if (vb == null || !ModuleSettings.readBoolean(preferences, key)) return;
			final List<Long> ids = new ArrayList<>();
			final QQKernelBridge.ContactInfo contact;
			try {
				final Object vm = getMuiModel.invoke(vb);
				if (vm == null) return;
				final Object aioContext = getAioContext.invoke(vm);
				if (aioContext == null || !aioContextClass.isInstance(aioContext)) return;
				final Object helper = helperInstance.get(null);
				if (helper == null) return;
				final Object rawList = getSelected.invoke(helper, aioContext);
				if (!(rawList instanceof List)) return;
				int recordChatType = 0;
				String recordPeerUid = "";
				String recordGuildId = "";
				boolean hasContact = false;
				for (Object item : (List<?>) rawList) {
					if (item == null) continue;
					final Object record = getMsgRecord.invoke(item);
					if (record == null || !recordClass.isInstance(record)) continue;
					final long id = msgId.getLong(record);
					if (id <= 0) continue;
					ids.add(id);
					if (!hasContact) {
						recordChatType = chatType.getInt(record);
						final Object rawPeer = peerUid.get(record);
						recordPeerUid = rawPeer instanceof String ? (String) rawPeer : "";
						final Object rawGuild = guildId.get(record);
						recordGuildId = rawGuild instanceof String ? (String) rawGuild : "";
						hasContact = true;
					}
				}
				if (ids.isEmpty()) return;
				contact = bridge.createContact(recordChatType, recordPeerUid, recordGuildId);
				if (contact == null) return;
			} catch (Throwable failure) {
				XposedBridge.rethrowFrameworkError(failure);
				failures.record(QQEnhanceProfile.ID_MULTI_SELECT_RECALL, "collect_selected", failure);
				return;
			}
			final int total = ids.size();
			final Thread worker = new Thread(() -> {
				int requested = 0;
				for (int i = 0; i < total; i++) {
					if (!ModuleSettings.readBoolean(preferences, key)) break;
					if (bridge.recallMessage(contact, ids.get(i), null)) requested++;
					if (i + 1 < total) {
						try {
							Thread.sleep(RECALL_INTERVAL_MS);
						} catch (InterruptedException interrupted) {
							Thread.currentThread().interrupt();
							break;
						}
					}
				}
				final int done = requested;
				Log.i(TAG, "multi_select_recall requested=" + done + " total=" + total);
				mainHandler.post(() -> {
					try {
						Toast.makeText(context.getApplicationContext(),
								"已请求撤回 " + done + " 条消息", Toast.LENGTH_SHORT).show();
					} catch (Throwable ignored) {}
				});
			}, "imnotify-recall");
			worker.start();
		}

		private static int resolveTextColor(@NonNull Context context) {
			try {
				final int mode = context.getResources().getConfiguration().uiMode
						& Configuration.UI_MODE_NIGHT_MASK;
				return mode == Configuration.UI_MODE_NIGHT_YES ? 0xFFECECEC : 0xFF444444;
			} catch (Throwable ignored) {
				return 0xFF444444;
			}
		}
	}
}
