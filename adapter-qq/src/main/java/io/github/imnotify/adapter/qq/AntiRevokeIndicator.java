package io.github.imnotify.adapter.qq;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import io.github.imnotify.core.config.ModuleSettings;
import io.github.imnotify.core.enhance.HookGuard;
import io.github.imnotify.core.enhance.PluginContext;

/**
 * Shows a centered gray local notice below a message whose incoming recall was blocked by
 * AntiRevokeHook, e.g.  "ZwZ" 尝试撤回上一条信息[已阻止].
 * Verified on QQ 9.2.70/13350:
 * - AIOBubbleMsgItemVB.handleUIState(MviUIState) binds each message row; G1() returns the current
 *   AIOMsgItem (P(AIOMsgItem) is also observed for animation passes);
 * - AIOBubbleMsgItemVB.H1() is the row root ViewGroup (a ConstraintLayout-based template) and
 *   F1().A1() is the bubble content view;
 * - MsgRecord carries chatType/peerUid/guildId/senderUid/msgId/msgSeq/msgRandom/msgTime and
 *   sendRemarkName/sendNickName/sendMemberName/peerName for the sender label.
 * The notice is drawn in the row's ViewGroupOverlay and the row's bottom padding is expanded
 * while marked, so QQ's native message objects, database and bubble layout are not rewritten.
 */
final class AntiRevokeIndicator {
	private static final String TAG = "ImNotify.QQ.Enhance";
	private static final String NOTICE_TAG = "imnotify_anti_revoke_notice";
	private static final String NOTICE_SUFFIX = " 尝试撤回上一条信息[已阻止]";

	private static final WeakHashMap<View, NoticeState> BINDINGS = new WeakHashMap<>();
	private static Handler sMainHandler;

	private AntiRevokeIndicator() {}

	static void install(@NonNull PluginContext context, @NonNull String key) throws Throwable {
		final ClassLoader loader = context.classLoader();
		final Class<?> bubbleVb = Class.forName(
				QQEnhanceProfile.TARGET_AIO_BUBBLE_MSG_ITEM_VB, false, loader);
		final Class<?> msgItemClass = Class.forName(
				QQEnhanceProfile.TARGET_AIO_MSG_ITEM, false, loader);
		final Class<?> msgRecordClass = Class.forName(
				QQEnhanceProfile.TARGET_MSG_RECORD, false, loader);
		final Class<?> contentBase = Class.forName(
				QQEnhanceProfile.TARGET_BASE_CONTENT_COMPONENT, false, loader);
		final Class<?> uiStateClass = Class.forName(
				QQEnhanceProfile.TARGET_MVI_UI_STATE, false, loader);

		final Method bindMethod = bubbleVb.getMethod("P", msgItemClass);
		if (bindMethod.getReturnType() != void.class) {
			throw new NoSuchMethodException("AIOBubbleMsgItemVB.P(AIOMsgItem)");
		}
		final Method stateMethod = bubbleVb.getMethod("handleUIState", uiStateClass);
		if (stateMethod.getReturnType() != void.class) {
			throw new NoSuchMethodException("AIOBubbleMsgItemVB.handleUIState(MviUIState)");
		}
		final Method getCurrentMessage = bubbleVb.getMethod("G1");
		if (getCurrentMessage.getReturnType() != msgItemClass) {
			throw new NoSuchMethodException("AIOBubbleMsgItemVB.G1()");
		}
		final Method getRoot = bubbleVb.getMethod("H1");
		if (getRoot.getReturnType() != View.class) {
			throw new NoSuchMethodException("AIOBubbleMsgItemVB.H1()");
		}
		final Method getContentComponent = bubbleVb.getMethod("F1");
		if (!contentBase.isAssignableFrom(getContentComponent.getReturnType())) {
			throw new NoSuchMethodException("AIOBubbleMsgItemVB.F1()");
		}
		final Method getContentView = contentBase.getMethod("A1");
		if (getContentView.getReturnType() != View.class) {
			throw new NoSuchMethodException("BaseContentComponent.A1()");
		}
		final Method getMsgRecord = msgItemClass.getMethod("getMsgRecord");
		if (getMsgRecord.getParameterCount() != 0
				|| getMsgRecord.getReturnType() != msgRecordClass) {
			throw new NoSuchMethodException("AIOMsgItem.getMsgRecord()");
		}
		final Method getRemarkName = msgItemClass.getMethod("B0");
		if (getRemarkName.getParameterCount() != 0
				|| getRemarkName.getReturnType() != CharSequence.class) {
			throw new NoSuchMethodException("AIOMsgItem.B0()");
		}
		final Method getNickName = msgItemClass.getMethod("B");
		if (getNickName.getParameterCount() != 0
				|| getNickName.getReturnType() != CharSequence.class) {
			throw new NoSuchMethodException("AIOMsgItem.B()");
		}
		bindMethod.setAccessible(true);
		stateMethod.setAccessible(true);
		getCurrentMessage.setAccessible(true);
		getRoot.setAccessible(true);
		getContentComponent.setAccessible(true);

		final SharedPreferences preferences = context.preferences();
		final QQDisplayNameResolver nameResolver = QQDisplayNameResolver.create(loader);
		final Binder binder = new Binder(msgItemClass, msgRecordClass, getMsgRecord, getRemarkName,
				getNickName, getCurrentMessage, getRoot, getContentComponent, getContentView,
				preferences, key, nameResolver);
		sMainHandler = new Handler(Looper.getMainLooper());
		QQMessageMarks.setRecallListener(AntiRevokeIndicator::scheduleRefresh);

		XposedBridge.hookMethod(bindMethod, HookGuard.after(
				QQEnhanceProfile.ID_ANTI_REVOKE, "anti_revoke_notice_p", context.failures(),
				param -> {
					if (param.args == null || param.args.length < 1) return;
					binder.onMessageBound(param.thisObject, param.args[0]);
				}));
		XposedBridge.hookMethod(stateMethod, HookGuard.after(
				QQEnhanceProfile.ID_ANTI_REVOKE, "anti_revoke_notice_state", context.failures(),
				param -> {
					final Object message = getCurrentMessage.invoke(param.thisObject);
					binder.onMessageBound(param.thisObject, message);
				}));
		Log.i(TAG, "installed id=" + QQEnhanceProfile.ID_ANTI_REVOKE
				+ " target=" + bubbleVb.getName() + ".handleUIState/P");
	}

	private static void runOnMain(@NonNull Runnable action) {
		final Looper main = Looper.getMainLooper();
		if (Looper.myLooper() == main) {
			action.run();
			return;
		}
		Handler handler = sMainHandler;
		if (handler == null) {
			handler = new Handler(main);
			sMainHandler = handler;
		}
		handler.post(action);
	}

	private static void scheduleRefresh() {
		runOnMain(() -> {
			final List<Map.Entry<View, NoticeState>> entries;
			synchronized (BINDINGS) {
				entries = new ArrayList<>(BINDINGS.entrySet());
			}
			for (Map.Entry<View, NoticeState> entry : entries) {
				final View root = entry.getKey();
				final NoticeState state = entry.getValue();
				if (root == null || state == null || state.snapshot == null) continue;
				applyInternal(root, state.bubbleRef == null ? null : state.bubbleRef.get(),
						state.snapshot, state.noticeText, QQMessageMarks.matchesRecall(state.snapshot));
			}
		});
	}

	private static void applyInternal(@NonNull View root, @Nullable View bubble,
			@NonNull QQMessageMarks.MessageSnapshot snapshot, @Nullable String noticeText,
			boolean marked) {
		NoticeState state;
		synchronized (BINDINGS) {
			state = BINDINGS.get(root);
			if (state == null) {
				state = new NoticeState(root);
				BINDINGS.put(root, state);
			}
		}
		state.snapshot = snapshot;
		if (bubble != null) state.bubbleRef = new WeakReference<>(bubble);
		state.noticeText = noticeText;
		state.marked = marked;
		if (!marked) {
			removeNotice(root, state);
			return;
		}
		ensureNotice(root, state);
		applyBottomPadding(root, state);
		positionNotice(root, state);
	}

	private static void ensureNotice(@NonNull View root, @NonNull NoticeState state) {
		if (!(root instanceof ViewGroup)) return;
		TextView notice = state.noticeRef == null ? null : state.noticeRef.get();
		if (notice == null) {
			final Context context = root.getContext();
			if (context == null) return;
			notice = new TextView(context);
			notice.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
			notice.setTextColor(0xFF999999);
			notice.setGravity(Gravity.CENTER);
			notice.setIncludeFontPadding(false);
			notice.setTag(NOTICE_TAG);
			notice.setClickable(false);
			notice.setFocusable(false);
			notice.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
			state.noticeRef = new WeakReference<>(notice);
			state.added = false;
		}
		final String text = state.noticeText;
		if (text != null && !text.equals(notice.getText().toString())) notice.setText(text);
		if (!state.added) {
			((ViewGroup) root).getOverlay().add(notice);
			state.added = true;
		}
	}

	private static void applyBottomPadding(@NonNull View root, @NonNull NoticeState state) {
		final TextView notice = state.noticeRef == null ? null : state.noticeRef.get();
		if (notice == null) return;
		if (!state.paddingApplied) {
			state.originalPaddingBottom = root.getPaddingBottom();
		}
		final Context context = root.getContext();
		final int gap = dp(context, 4);
		final int margin = dp(context, 6);
		final int[] size = measure(notice);
		final int extra = gap + size[1] + margin;
		final int desired = state.originalPaddingBottom + extra;
		if (root.getPaddingBottom() != desired) {
			root.setPadding(root.getPaddingLeft(), root.getPaddingTop(),
					root.getPaddingRight(), desired);
			state.paddingApplied = true;
		}
	}

	private static void removeNotice(@NonNull View root, @NonNull NoticeState state) {
		final TextView notice = state.noticeRef == null ? null : state.noticeRef.get();
		if (notice != null && state.added && root instanceof ViewGroup) {
			((ViewGroup) root).getOverlay().remove(notice);
		}
		state.added = false;
		state.noticeRef = null;
		if (state.paddingApplied) {
			root.setPadding(root.getPaddingLeft(), root.getPaddingTop(),
					root.getPaddingRight(), state.originalPaddingBottom);
			state.paddingApplied = false;
		}
	}

	private static void positionNotice(@NonNull View root, @NonNull NoticeState state) {
		if (!state.marked || !state.added || !(root instanceof ViewGroup)) return;
		final TextView notice = state.noticeRef == null ? null : state.noticeRef.get();
		final View bubble = state.bubbleRef == null ? null : state.bubbleRef.get();
		if (notice == null || bubble == null) return;
		if (root.getWidth() <= 0 || bubble.getWidth() <= 0 || bubble.getHeight() <= 0) return;
		final int[] size = measure(notice);
		final int width = size[0];
		final int height = size[1];
		final int[] offset = offsetInRoot(bubble, root);
		final Context context = root.getContext();
		final int gap = dp(context, 4);
		final int margin = dp(context, 4);
		int left = (root.getWidth() - width) / 2;
		if (left < margin) left = margin;
		int top = offset[1] + bubble.getHeight() + gap;
		if (top + height > root.getHeight() - margin) {
			top = Math.max(0, root.getHeight() - height - margin);
		}
		notice.layout(left, top, left + width, top + height);
		((ViewGroup) root).invalidate();
	}

	private static int[] measure(@NonNull TextView notice) {
		final int widthSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
		final int heightSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
		notice.measure(widthSpec, heightSpec);
		return new int[]{notice.getMeasuredWidth(), notice.getMeasuredHeight()};
	}

	private static int[] offsetInRoot(@NonNull View child, @NonNull View root) {
		int x = 0;
		int y = 0;
		View current = child;
		while (current != null && current != root) {
			x += current.getLeft();
			y += current.getTop();
			final ViewParent parent = current.getParent();
			current = parent instanceof View ? (View) parent : null;
		}
		if (current != root) {
			final int[] childLoc = new int[2];
			final int[] rootLoc = new int[2];
			child.getLocationInWindow(childLoc);
			root.getLocationInWindow(rootLoc);
			return new int[]{childLoc[0] - rootLoc[0], childLoc[1] - rootLoc[1]};
		}
		return new int[]{x, y};
	}

	private static int dp(@Nullable Context context, float value) {
		if (context == null) return (int) value;
		return Math.round(value * context.getResources().getDisplayMetrics().density);
	}

	private static final class Binder {
		private final Class<?> msgItemClass, msgRecordClass;
		private final Method getMsgRecord, getRemarkName, getNickName, getCurrentMessage, getRoot,
				getContentComponent, getContentView;
		private final Field chatType, peerUid, guildId, senderUid, msgId, msgSeq, msgRandom, msgTime;
		private final Field sendRemarkName, sendNickName, sendMemberName, peerName;
		private final QQDisplayNameResolver nameResolver;
		private final SharedPreferences preferences;
		private final String key;

		Binder(Class<?> msgItemClass, Class<?> msgRecordClass, Method getMsgRecord,
				Method getRemarkName, Method getNickName, Method getCurrentMessage, Method getRoot,
				Method getContentComponent, Method getContentView, SharedPreferences preferences,
				String key, @Nullable QQDisplayNameResolver nameResolver) throws Throwable {
			this.msgItemClass = msgItemClass;
			this.msgRecordClass = msgRecordClass;
			this.getMsgRecord = getMsgRecord;
			this.getRemarkName = getRemarkName;
			this.getNickName = getNickName;
			this.getCurrentMessage = getCurrentMessage;
			this.getRoot = getRoot;
			this.getContentComponent = getContentComponent;
			this.getContentView = getContentView;
			this.chatType = requireField(msgRecordClass, "chatType", int.class);
			this.peerUid = requireField(msgRecordClass, "peerUid", String.class);
			this.guildId = requireField(msgRecordClass, "guildId", String.class);
			this.senderUid = requireField(msgRecordClass, "senderUid", String.class);
			this.msgId = requireField(msgRecordClass, "msgId", long.class);
			this.msgSeq = requireField(msgRecordClass, "msgSeq", long.class);
			this.msgRandom = requireField(msgRecordClass, "msgRandom", long.class);
			this.msgTime = requireField(msgRecordClass, "msgTime", long.class);
			this.sendRemarkName = requireField(msgRecordClass, "sendRemarkName", String.class);
			this.sendNickName = requireField(msgRecordClass, "sendNickName", String.class);
			this.sendMemberName = requireField(msgRecordClass, "sendMemberName", String.class);
			this.peerName = requireField(msgRecordClass, "peerName", String.class);
			this.nameResolver = nameResolver;
			this.preferences = preferences;
			this.key = key;
		}

		void onMessageBound(Object vb, Object maybeMessage) throws Throwable {
			if (vb == null || maybeMessage == null || !msgItemClass.isInstance(maybeMessage)) {
				return;
			}
			final Object record = getMsgRecord.invoke(maybeMessage);
			if (record == null || !msgRecordClass.isInstance(record)) return;
			final QQMessageMarks.MessageSnapshot snapshot = new QQMessageMarks.MessageSnapshot(
					chatType.getInt(record),
					(String) peerUid.get(record),
					(String) guildId.get(record),
					(String) senderUid.get(record),
					msgId.getLong(record),
					msgSeq.getLong(record),
					msgRandom.getLong(record),
					msgTime.getLong(record));
			final String displayName = resolveDisplayName(maybeMessage, record);
			final String noticeText = "\"" + (displayName.isEmpty() ? "对方" : displayName) + "\""
					+ NOTICE_SUFFIX;
			final Object rootObj = getRoot.invoke(vb);
			if (!(rootObj instanceof View)) return;
			final View root = (View) rootObj;
			View bubble = null;
			try {
				final Object component = getContentComponent.invoke(vb);
				if (component != null) {
					final Object view = getContentView.invoke(component);
					if (view instanceof View) bubble = (View) view;
				}
			} catch (Throwable ignored) {
				// Without the content bubble the notice is skipped; QQ stays untouched.
			}
			final boolean marked = ModuleSettings.readBoolean(preferences, key)
					&& QQMessageMarks.matchesRecall(snapshot);
			final View bubbleRef = bubble;
			runOnMain(() -> applyInternal(root, bubbleRef, snapshot, noticeText, marked));
		}

		private String resolveDisplayName(@NonNull Object message, @NonNull Object record)
				throws IllegalAccessException {
			final int chat = chatType.getInt(record);
			final String peer = stringField(peerUid, record);
			final String sender = stringField(senderUid, record);
			// Kernel profile cache: CoreInfo.remark first, then CoreInfo.nick. Query it before the
			// view-model name because AIOMsgItem.B0() falls back to the raw QQ number (senderUin)
			// when a just-received message has not resolved its remark/nickname yet.
			if (nameResolver != null) {
				String uid = chat == 1 ? peer : sender;
				if (uid.isEmpty()) uid = chat == 1 ? sender : peer;
				final String resolved = nameResolver.lookup(uid);
				if (resolved != null && isUsableName(resolved)) return resolved.trim();
			}
			// AIOMsgItem.B0()/B() prefer remark, then card/nick; reject pure QQ-number fallbacks.
			for (Method getter : new Method[]{getRemarkName, getNickName}) {
				try {
					final Object value = getter.invoke(message);
					if (value instanceof CharSequence && isUsableName(value.toString())) {
						return value.toString().trim();
					}
				} catch (Throwable ignored) {
					// Try the next name source.
				}
			}
			// Raw message record fields.
			final Field[] candidates = new Field[]{
					sendRemarkName, sendNickName, sendMemberName, peerName};
			for (Field field : candidates) {
				final Object value = field.get(record);
				if (value instanceof String && isUsableName((String) value)) {
					return ((String) value).trim();
				}
			}
			return "";
		}

		private static boolean isUsableName(@Nullable String value) {
			if (value == null) return false;
			final String text = value.trim();
			if (text.isEmpty()) return false;
			boolean digits = true;
			for (int i = 0; i < text.length(); i++) {
				final char c = text.charAt(i);
				if (c < '0' || c > '9') {
					digits = false;
					break;
				}
			}
			return !digits;
		}

		private static String stringField(@NonNull Field field, @NonNull Object target)
				throws IllegalAccessException {
			final Object value = field.get(target);
			return value instanceof String ? (String) value : "";
		}

		private static Field requireField(Class<?> clazz, String name, Class<?> type)
				throws NoSuchFieldException {
			final Field field = clazz.getField(name);
			if (field.getType() != type) throw new NoSuchFieldException(clazz.getName() + "." + name);
			return field;
		}
	}

	private static final class NoticeState {
		volatile QQMessageMarks.MessageSnapshot snapshot;
		volatile String noticeText;
		volatile boolean marked;
		volatile boolean added;
		volatile boolean paddingApplied;
		int originalPaddingBottom;
		WeakReference<View> bubbleRef;
		WeakReference<TextView> noticeRef;

		NoticeState(@NonNull View root) {
			root.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop,
					oldRight, oldBottom) -> {
				if (marked) positionNotice(v, this);
			});
		}
	}
}
