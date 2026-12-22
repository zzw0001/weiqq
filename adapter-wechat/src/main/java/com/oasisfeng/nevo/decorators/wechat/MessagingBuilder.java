package com.oasisfeng.nevo.decorators.wechat;

import android.app.Notification;
import android.app.Notification.Action;
import android.app.Notification.CarExtender;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;

import com.oasisfeng.nevo.decorators.wechat.ConversationManager.Conversation;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat.MessagingStyle;
import androidx.core.app.NotificationCompat.MessagingStyle.Message;
import androidx.core.app.Person;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.drawable.IconCompat;

import static android.app.Notification.EXTRA_TEXT;
import static android.app.PendingIntent.FLAG_MUTABLE;
import static android.app.PendingIntent.FLAG_UPDATE_CURRENT;
import static android.os.Build.VERSION.SDK_INT;
import static android.os.Build.VERSION_CODES.P;
import static android.os.Build.VERSION_CODES.Q;
import static android.os.Build.VERSION_CODES.S;

import com.oasisfeng.nevo.decorators.wechat.BuildConfig;

import static com.oasisfeng.nevo.sdk.NevoDecoratorService.LocalDecorator.setActions;


/**
 * Build the modernized {@link MessagingStyle} for WeChat conversation.
 *
 * Refactored by Oasis on 2018-8-9.
 */
class MessagingBuilder {

	private static final String ACTION_REPLY = "REPLY";
	private static final String ACTION_SYNTHETIC_REPLY = "SYNTHETIC_REPLY";
	private static final String SCHEME_ID = "id";
	// Dedicated reply-request-code band, far from any notification id and never reused by
	// contentIntent/deleteIntent, so RemoteInput PendingIntents stay separate on all ROMs
	// (including OriginOS mini-window gesture handling).
	private static final int REPLY_REQUEST_CODE_BASE = 0x69570000;
	private static final String EXTRA_REPLY_ACTION = "pending_intent";
	private static final String EXTRA_RESULT_KEY = "result_key";
	private static final String DEFAULT_AUTO_REPLY_RESULT_KEY = WeChatReplyProfile.RESULT_KEY;

	private static void logReply(final String stage, final String detail) {
		if (BuildConfig.DEBUG)
			Log.d(TAG, "NX_REPLY stage=" + stage + (detail == null || detail.isEmpty() ? "" : " " + detail));
	}

	private static final String KEY_USERNAME = WeChatReplyProfile.USERNAME_EXTRA;

	/** Reply availability never decides whether the conversation transcript can be rebuilt. */
	@Nullable MessagingStyle buildConversation(final Conversation conversation, final int id,
			final Notification n, final List<Notification> archive) {
		return buildConversation(conversation, id, n, archive, new CarExtender(n).getUnreadConversation());
	}

	/** Reply availability never decides whether the conversation transcript can be rebuilt. */
	@Nullable MessagingStyle buildConversation(final Conversation conversation, final int id,
			final Notification n, final List<Notification> archive, @Nullable final CarExtender.UnreadConversation car) {
		final boolean chat = NotificationMessages.isChat(n.tickerText);
		if (chat && car != null) {
			if (n.when <= 0 && car.getLatestTimestamp() > 0) n.when = car.getLatestTimestamp();
			final PendingIntent nativeReply = car.getReplyPendingIntent();
			if (nativeReply != null && conversation.key == null) resolveNativeReplyTalker(conversation, nativeReply);
		}
		final List<Message> messages = NotificationMessages.rebuild(conversation, n, archive);
		if (chat) configureReplyAction(conversation, id, n, car,
				messages.isEmpty() ? null : messages.get(messages.size() - 1));
		final MessagingStyle messaging = new MessagingStyle(selfUser());
		for (Message message : messages) messaging.addMessage(message);
		return messaging;
	}

	private void resolveNativeReplyTalker(final Conversation conversation, final PendingIntent nativeReply) {
		try {
			nativeReply.send(mContext, 0, null, (p, intent, r, d, b) -> {
				final String key = intent.getStringExtra(KEY_USERNAME);
				if (key != null) conversation.onTalkerResolved.accept(key);
			}, null);
		} catch (final PendingIntent.CanceledException e) {
			Log.e(TAG, "Error parsing reply intent.", e);
		}
	}

	private void configureReplyAction(final Conversation conversation, final int id, final Notification n,
			@Nullable final CarExtender.UnreadConversation car, @Nullable final Message latest) {
		final PendingIntent nativeReply = car == null ? null : car.getReplyPendingIntent();
		final Action reply;
		if (nativeReply != null) {
			final RemoteInput source = car.getRemoteInput();
			reply = buildNativeReplyAction(id, nativeReply, source, quickReplyChoices(latest));
			if (source == null)
				logReply("action_native_fallback", "notificationId=" + id + " resultKey=" + DEFAULT_AUTO_REPLY_RESULT_KEY);
		} else if (n.extras.getBoolean(NotificationMessages.STORED)) {
			// Recompute suggestions when a normalized snapshot is rebuilt, e.g. after a recall.
			final Action stored = findReplyAction(n.actions);
			final RemoteInput input = findFreeFormRemoteInput(stored);
			if (input == null) return;
			final CharSequence[] choices = quickReplyChoices(latest);
			if (Arrays.equals(input.getChoices(), choices)) return;
			reply = buildReplyAction(stored.actionIntent, input.getResultKey(), input.getExtras(), choices);
		} else {
			final Action fromActions = replyFromActions(id, n.actions, latest);
			reply = fromActions != null ? fromActions
					: buildSyntheticReplyAction(conversation, id, n, isSyntheticReplyAvailable(), latest);
		}
		if (reply != null) replaceReplyAction(n, reply);
		logReply("reply_action", "notificationId=" + id + " ready=" + (reply != null)
				+ " nativeReply=" + (nativeReply != null));
	}

	@Nullable private CharSequence[] quickReplyChoices(@Nullable final Message latest) {
		return mQuickReplyEnabled && SDK_INT >= P && latest != null ? QuickReply.choices(latest) : null;
	}

	/** @return appropriate PendingIntent flags, including FLAG_MUTABLE on Android 12+ for RemoteInput. */
	private static int pendingIntentFlags() {
		return SDK_INT >= S ? (FLAG_UPDATE_CURRENT | FLAG_MUTABLE) : FLAG_UPDATE_CURRENT;
	}

	@Nullable private static RemoteInput findFreeFormRemoteInput(final @Nullable Action action) {
		if (action == null || action.actionIntent == null) return null;
		final RemoteInput[] inputs = action.getRemoteInputs();
		if (inputs == null) return null;
		for (final RemoteInput input : inputs)
			if (input != null && input.getAllowFreeFormInput()) return input;
		return null;
	}

	@Nullable private static Action findReplyAction(@Nullable final Action[] actions) {
		if (actions != null) for (final Action action : actions)
			if (findFreeFormRemoteInput(action) != null) return action;
		return null;
	}

	@Nullable private Action replyFromActions(final int id, final Action[] actions, @Nullable final Message latest) {
		final Action action = findReplyAction(actions);
		if (action != null) {
			if (BuildConfig.DEBUG) Log.d(TAG, "Found reply action via notification actions fallback");
			return buildNativeReplyAction(id, action.actionIntent, findFreeFormRemoteInput(action), quickReplyChoices(latest));
		}
		if (BuildConfig.DEBUG) Log.d(TAG, "No reply action found in notification actions");
		return null;
	}

	/** Keep the native target even when CarExtender omits its RemoteInput descriptor. */
	private Action buildNativeReplyAction(int id, PendingIntent target, @Nullable RemoteInput source,
			@Nullable CharSequence[] choices) {
		final String resultKey = source == null ? DEFAULT_AUTO_REPLY_RESULT_KEY : source.getResultKey();
		return buildReplyAction(proxyDirectReply(id, target, resultKey), resultKey,
				source == null ? null : source.getExtras(), choices);
	}

	private static Action buildReplyAction(PendingIntent target, String resultKey,
			@Nullable Bundle extras, @Nullable CharSequence[] choices) {
		RemoteInput.Builder input = new RemoteInput.Builder(resultKey).setAllowFreeFormInput(true).setLabel(REPLY_LABEL);
		if (extras != null) input.addExtras(extras);
		if (choices != null) {
			input.setChoices(choices);
			if (SDK_INT >= Q) input.setEditChoicesBeforeSending(RemoteInput.EDIT_CHOICES_BEFORE_SENDING_DISABLED);
		}
		Action.Builder action = new Action.Builder(null, REPLY_LABEL, target).addRemoteInput(input.build())
				.setAllowGeneratedReplies(true);
		if (SDK_INT >= P) action.setSemanticAction(Action.SEMANTIC_ACTION_REPLY);
		return action.build();
	}

	/** Proxy RemoteInput through the local submission and dispatch lifecycle. */
	private PendingIntent proxyDirectReply(final int id, final PendingIntent on_reply, final String resultKey) {
		final Intent proxy = new Intent(ACTION_REPLY)
				.putExtra(EXTRA_REPLY_ACTION, on_reply).putExtra(EXTRA_RESULT_KEY, resultKey)
				.setData(Uri.fromParts(SCHEME_ID, Integer.toString(id), null));
		return PendingIntent.getBroadcast(mContext, REPLY_REQUEST_CODE_BASE + id,
				proxy.setPackage(mContext.getPackageName()), pendingIntentFlags());
	}

	/** Replace deliverable text replies while retaining every other native operation in order. */
	private static void replaceReplyAction(final Notification n, final Action replyAction) {
		final Action[] existing = n.actions;
		final List<Action> merged = new ArrayList<>();
		if (existing != null) for (final Action action : existing) {
			if (findFreeFormRemoteInput(action) == null) merged.add(action);
		}
		merged.add(replyAction);
		setActions(n, merged.toArray(new Action[0]));
	}

	private final Set<String> mPendingReplies = new java.util.HashSet<>();

	private final BroadcastReceiver mReplyReceiver = new BroadcastReceiver() { @Override public void onReceive(final Context context, final Intent proxy_intent) {
		final PendingIntent reply_action = proxy_intent.getParcelableExtra(EXTRA_REPLY_ACTION);
		final String result_key = proxy_intent.getStringExtra(EXTRA_RESULT_KEY);
		final Uri data = proxy_intent.getData(); final Bundle results = RemoteInput.getResultsFromIntent(proxy_intent);
		if (data == null || reply_action == null || result_key == null || results == null) {
			logReply("native_drop", "reason=missing_metadata");
			return;
		}
		final CharSequence input = results.getCharSequence(result_key);
		if (input == null || input.length() == 0) {
			logReply("native_drop", "reason=missing_input resultKey=" + result_key + " availableKeys=" + results.keySet());
			return;
		}
		final String part = data.getSchemeSpecificPart();
		final int id;
		try { id = Integer.parseInt(part); }
		catch (NumberFormatException invalid) { logReply("native_drop", "reason=invalid_id"); return; }
		logReply("native_receiver", "notificationId=" + part + " resultKey=" + result_key + " inputLength=" + input.length());
		// M3: 防止无限循环 — 使用 id:text 作为 key，避免 hashCode 碰撞
		final String replyKey = part + ":" + input.toString();
		if (mPendingReplies.contains(replyKey)) { logReply("native_drop", "reason=duplicate_input notificationId=" + id); return; }
		mPendingReplies.add(replyKey);
		final ReplyTarget replyTarget = mController.replyTarget(id);
		submitBeforeReply(id, replyTarget);
		boolean dispatched = false;
		try {
			final Intent input_data = addTargetPackageAndWakeUp(reply_action);
			RemoteInput.addResultsToIntent(new RemoteInput[]{ new RemoteInput.Builder(result_key).build() }, input_data, results);
			logReply("native_remote_input_attached", "resultKey=" + result_key + " inputLength=" + input.length());

			reply_action.send(mContext, 0, input_data, (pendingIntent, intent, _result_code, _result_data, _result_extras) -> {
				logReply("native_pending_intent_callback", "notificationId=" + part + " resultCode=" + _result_code);
			}, null);
			dispatched = true;
		} catch (final PendingIntent.CanceledException e) {
			logReply("native_dispatch_failed", "reason=pending_intent_cancelled notificationId=" + id);
			Log.w(TAG, "NX_REPLY stage=native_dispatch_failed reason=pending_intent_cancelled notificationId=" + part, e);
		} catch (final RuntimeException e) {
			logReply("native_dispatch_failed", "type=" + e.getClass().getSimpleName() + " notificationId=" + id);
			Log.w(TAG, "NX_REPLY stage=native_dispatch_failed reason=runtime notificationId=" + part, e);
		} finally {
			finishReply(id, replyTarget, dispatched ? input : null);
			// 延迟清除防循环标志
			mMainHandler.post(() -> mPendingReplies.remove(replyKey));
		}
	} };

	/** @param id the notification id */
	private void submitBeforeReply(int id, ReplyTarget target) {
		logReply("read_requested", "notificationId=" + id);
		try { mController.onReplySubmitted(id, target); }
		catch (RuntimeException failure) { logReply("read_history_failed", "notificationId=" + id + " type=" + failure.getClass().getSimpleName()); }
		try { markRead(target == null ? null : target.readAction()); }
		catch (RuntimeException failure) { logReply("read_action_failed", "notificationId=" + id + " type=" + failure.getClass().getSimpleName()); }
	}

	private void finishReply(int id, ReplyTarget target, @Nullable CharSequence reply) {
		try { mController.onReplyFinished(id, target, reply); }
		catch (RuntimeException failure) { logReply("reply_ui_failed", "notificationId=" + id + " type=" + failure.getClass().getSimpleName()); }
	}

	private void markRead(@Nullable final PendingIntent action) {
		if (action == null) { logReply("read_action_skipped", "reason=missing_action"); return; }
		try {
			action.send(mContext, 0, addTargetPackageAndWakeUp(action));
			logReply("read_action_dispatched", "");
		} catch (final PendingIntent.CanceledException e) {
			logReply("read_action_failed", "reason=pending_intent_cancelled");
			Log.w(TAG, "Mark-read action is already cancelled");
		}
	}

	/** Ensure the PendingIntent works even if WeChat is stopped or background-restricted. */
	@NonNull private static Intent addTargetPackageAndWakeUp(final PendingIntent action) {
		return new Intent().addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES).setPackage(action.getCreatorPackage());
	}

	interface Controller {
		default ReplyTarget replyTarget(int id) { return null; }
		default void onReplySubmitted(int id, ReplyTarget target) {}
		default void onReplyFinished(int id, ReplyTarget target, @Nullable CharSequence reply) {}
	}

	MessagingBuilder(final Context context, final Controller controller) {
		this(context, controller, true);
	}

	MessagingBuilder(final Context context, final Controller controller, final boolean quickReplyEnabled) {
		mContext = context;
		mController = controller;
		mQuickReplyEnabled = quickReplyEnabled;
		mUserSelf = new Person.Builder().setName("我").setIcon(sCachedSelfIcon).build();
		loadSelfIconAsync(context);

		{
			final IntentFilter filter = new IntentFilter(ACTION_REPLY); filter.addDataScheme(SCHEME_ID);
			ContextCompat.registerReceiver(context, mReplyReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED);
		}
		{
			final IntentFilter filter = new IntentFilter(ACTION_SYNTHETIC_REPLY); filter.addDataScheme(SCHEME_ID);
			ContextCompat.registerReceiver(context, mSyntheticReplyReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED);
		}

	}

	private Person selfUser() {
		IconCompat cached = sCachedSelfIcon;
		Person current = mUserSelf;
		if (cached != null && current.getIcon() == null) {
			current = new Person.Builder().setName("我").setIcon(cached).build();
			mUserSelf = current;
		}
		return current;
	}

	// M5: 头像缓存（进程内只解析一次；像素可复用，无需定时刷新）
	private static volatile IconCompat sCachedSelfIcon = null;
	private static final AtomicBoolean sSelfIconLoading = new AtomicBoolean();

	private static void loadSelfIconAsync(final Context context) {
		if (sCachedSelfIcon != null || context == null
				|| !WeChatDecorator.WECHAT_PACKAGE.equals(context.getPackageName())
				|| !sSelfIconLoading.compareAndSet(false, true)) return;
		final Context appContext = context.getApplicationContext() != null ? context.getApplicationContext() : context;
		final Thread loader = new Thread(() -> {
			try {
				IconCompat icon = loadSelfIcon(appContext);
				if (icon != null) sCachedSelfIcon = icon;
			} finally {
				if (sCachedSelfIcon == null) sSelfIconLoading.set(false);
			}
		}, "nevo-self-icon");
		loader.setDaemon(true);
		loader.start();
	}

	/**
	 * 动态加载自己的微信头像
	 * 1. 从 SharedPreferences 读取 wxid
	 * 2. 计算 MD5 得到头像文件路径
	 * 3. 从宿主微信私有目录加载头像
	 */
	@Nullable
	private static IconCompat loadSelfIcon(final Context wechatContext) {
		if (sCachedSelfIcon != null) return sCachedSelfIcon;
		if (wechatContext == null || !WeChatDecorator.WECHAT_PACKAGE.equals(wechatContext.getPackageName())) return null;
		try {
			SharedPreferences accountPrefs = wechatContext.getSharedPreferences(
					"com.tencent.mm_preferences_account_history", Context.MODE_PRIVATE);
			String wxid = null;
			for (String key : accountPrefs.getAll().keySet()) {
				if (key.startsWith("wxid_")) {
					wxid = key;
					break;
				}
			}
			if (wxid == null) return null;

			byte[] digest = MessageDigest.getInstance("MD5").digest(wxid.getBytes(StandardCharsets.UTF_8));
			char[] hex = new char[digest.length * 2];
			for (int i = 0; i < digest.length; i++) {
				hex[i * 2] = Character.forDigit((digest[i] >>> 4) & 0xf, 16);
				hex[i * 2 + 1] = Character.forDigit(digest[i] & 0xf, 16);
			}
			String md5 = new String(hex);

			// Respect the host user's data directory (including work profiles).
			File wechatDataDir = wechatContext.getDataDir();
			if (wechatDataDir == null) return null;
			File[] dirs = new File(wechatDataDir, "MicroMsg").listFiles();
			if (dirs == null) return null;

			File userHashDir = null;
			for (File dir : dirs) {
				if (dir.isDirectory() && dir.getName().length() > 20 && new File(dir, "avatar").exists()) {
					userHashDir = dir;
					break;
				}
			}
			if (userHashDir == null) return null;

			File avatarFile = new File(userHashDir, "avatar/" + md5.substring(0, 2) + "/"
					+ md5.substring(2, 4) + "/user_" + md5 + ".png");
			if (!avatarFile.isFile()) return null;

			Bitmap bitmap = BitmapFactory.decodeFile(avatarFile.getAbsolutePath());
			if (bitmap == null) return null;

			int size = Math.max(1, (int) (48 * wechatContext.getResources().getDisplayMetrics().density));
			Bitmap scaled = Bitmap.createScaledBitmap(bitmap, size, size, true);
			if (scaled != bitmap) bitmap.recycle();
			if (BuildConfig.DEBUG) Log.d(TAG, "loadSelfIcon: success, size=" + scaled.getWidth() + "x" + scaled.getHeight());
			IconCompat icon = IconCompat.createWithBitmap(scaled);
			sCachedSelfIcon = icon;
			return icon;
		} catch (Exception e) {
			Log.w(TAG, "loadSelfIcon failed: " + e.getClass().getSimpleName());
			return null;
		}
	}

	static boolean canUseSyntheticReply(CharSequence ticker, boolean hasTarget, boolean receiverVerified) {
		return NotificationMessages.isChat(ticker) && hasTarget && receiverVerified;
	}

	@Nullable Action buildSyntheticReplyAction(final Conversation conversation, final int id, final Notification n,
			final boolean receiverVerified) {
		return buildSyntheticReplyAction(conversation, id, n, receiverVerified, null);
	}

	@Nullable private Action buildSyntheticReplyAction(final Conversation conversation, final int id, final Notification n,
			final boolean receiverVerified, @Nullable final Message latest) {
		if (!canUseSyntheticReply(n.tickerText, n.contentIntent != null && !TextUtils.isEmpty(conversation.key),
				receiverVerified)) {
			logReply("action_synthetic_skipped", "notificationId=" + id + " reason=unverified_dispatch_target");
			return null;
		}

		// Reply is only exposed when the target receiver was verified in this process.
		final Intent replyIntent = new Intent(ACTION_SYNTHETIC_REPLY)
				.putExtra(KEY_USERNAME, conversation.key)
				.setData(Uri.fromParts(SCHEME_ID, Integer.toString(id), null))
				.setPackage(mContext.getPackageName());
		final PendingIntent replyPendingIntent = PendingIntent.getBroadcast(mContext,
				REPLY_REQUEST_CODE_BASE + id + 1, replyIntent, pendingIntentFlags());
		logReply("action_synthetic", "notificationId=" + id);
		return buildReplyAction(replyPendingIntent, "synthetic_reply_result_key", null, quickReplyChoices(latest));
	}

	private static boolean isSyntheticReplyAvailable() {
		try {
			return WeChatReplyRuntime.isSyntheticReplyAvailable();
		} catch (final NoClassDefFoundError unavailable) {
			// Ordinary module/test processes do not have the compile-only Xposed API.
			// They can rebuild messages and forward native replies, but cannot dispatch synthetic ones.
			logReply("action_synthetic_skipped", "reason=xposed_api_unavailable");
			return false;
		}
	}

	private final BroadcastReceiver mSyntheticReplyReceiver = new BroadcastReceiver() { @Override public void onReceive(final Context context, final Intent proxy_intent) {
		final Uri data = proxy_intent.getData();
		final Bundle results = RemoteInput.getResultsFromIntent(proxy_intent);
		final String talker = proxy_intent.getStringExtra(KEY_USERNAME);
		if (data == null || results == null || TextUtils.isEmpty(talker)) {
			logReply("synthetic_drop", "reason=missing_data_or_results");
			return;
		}
		final String part = data.getSchemeSpecificPart();
		final int notif_id;
		try { notif_id = Integer.parseInt(part); } catch (final NumberFormatException e) { return; }
		String reply_text = null;
		for (String key : results.keySet()) {
			final CharSequence val = results.getCharSequence(key);
			if (val != null && val.length() > 0) { reply_text = val.toString(); break; }
		}
		if (reply_text == null) {
			logReply("synthetic_drop", "notificationId=" + notif_id + " reason=missing_input keys=" + results.keySet());
			return;
		}
		logReply("synthetic_receiver", "notificationId=" + notif_id + " inputLength=" + reply_text.length());
		boolean dispatched = false;
		final ReplyTarget replyTarget = mController.replyTarget(notif_id);
		submitBeforeReply(notif_id, replyTarget);
		try {
			// 直接调用 MMAutoMessageReplyReceiver.onReceive，绕过广播系统
			final Intent reply_intent = new Intent(WeChatReplyProfile.REPLY_ACTION)
					.setPackage(WeChatDecorator.WECHAT_PACKAGE)
					.putExtra(KEY_USERNAME, talker)
					.putExtra("reply_content", reply_text)
					.putExtra("notification_id", notif_id);
			dispatched = dispatchSyntheticReply(context, reply_intent);
		} catch (final RuntimeException e) {
			logReply("synthetic_dispatch_failed", "notificationId=" + notif_id + " type=" + e.getClass().getSimpleName());
			Log.w(TAG, "NX_REPLY stage=synthetic_dispatch_failed notificationId=" + notif_id, e);
			return;
		} finally {
			finishReply(notif_id, replyTarget, dispatched ? reply_text : null);
		}
		if (!dispatched) {
			logReply("synthetic_dispatch_failed", "notificationId=" + notif_id + " reason=dispatch_rejected");
			return;
		}
		logReply("synthetic_dispatched", "notificationId=" + notif_id);
	}};

	boolean dispatchSyntheticReply(Context context, Intent intent) {
		return WeChatReplyRuntime.invokeMMAutoReply(context, intent);
	}

	// M4: 跟踪注册状态，防止重复注销或泄漏
	private volatile boolean mClosed = false;

	void close() {
		if (mClosed) return;
		mClosed = true;
		mMainHandler.removeCallbacksAndMessages(null);
		try { mContext.unregisterReceiver(mReplyReceiver); } catch (final RuntimeException ignored) {}
		try { mContext.unregisterReceiver(mSyntheticReplyReceiver); } catch (final RuntimeException ignored) {}
		mPendingReplies.clear();
	}

	private final Handler mMainHandler = new Handler(Looper.getMainLooper());
	private final Context mContext;
	private static final String REPLY_LABEL = "回复";
	private final Controller mController;
	private final boolean mQuickReplyEnabled;
	private volatile Person mUserSelf;
	private static final String TAG = WeChatDecorator.TAG;
}
