/*
 * Copyright (C) 2015 The Nevolution Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.oasisfeng.nevo.decorators.wechat;

import io.github.imnotify.core.text.NotificationMarkdown;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;

import java.util.List;

import androidx.annotation.ColorInt;
import androidx.core.app.NotificationCompat.MessagingStyle;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.drawable.IconCompat;

import static android.os.Build.VERSION.SDK_INT;

import com.oasisfeng.nevo.decorators.wechat.ConversationManager.Conversation;
import com.oasisfeng.nevo.sdk.Decorating;
import com.oasisfeng.nevo.sdk.NevoDecoratorService;
import com.oasisfeng.nevo.decorators.wechat.BuildConfig;

/**
 * Bring state-of-art notification experience to WeChat.
 *
 * Created by Oasis on 2015/6/1.
 *
 * @class WeChatImageDecorator.
 * 
 */
public class WeChatDecorator extends NevoDecoratorService {
	
	public static final String WECHAT_PACKAGE = "com.tencent.mm";
	private static final long GROUP_CHAT_SORT_KEY_SHIFT = 24 * 60 * 60 * 1000L;			// Sort group chat like one day older message.
	private static final String CHANNEL_MESSAGE = "message_channel_new_id";				// Channel ID used by WeChat for all message notifications
	private static final String OLD_CHANNEL_MESSAGE = "message";						//   old name for migration
	private static final String CHANNEL_MISC = "reminder_channel_id";					// Channel ID used by WeChat for misc. notifications
	private static final String CHANNEL_DND = "message_dnd_mode_channel_id";			// Channel ID used by WeChat for its own DND mode
	private static final String CHANNEL_GROUP_CONVERSATION = "group";					// WeChat has no separate group for group conversation

	private static final @ColorInt int PRIMARY_COLOR = 0xFF33B332;
	private static final @ColorInt int LIGHT_COLOR = 0xFF00FF00;

	// 记录最近一次视频通话邀请时间（从 id=41 通知获取，用于修正 CarExtender 固定发送的 [语音通话]）
	private static volatile long sLastVideoCallInviteAt = 0;
	public static final String EXTRA_SUPPRESSED_RECALL = "nevo.wechat.suppressedRecall";

	static final String TAG = "WeChatDecorator";

	@Override public LocalDecorator createLocalDecorator(String packageName) {
		return new Local(this.prefKey);
	}

	public static class Local extends LocalDecorator {
		private record ReadTarget(Conversation conversation, long token) {}
		private static final WeChatProfileSelector PROFILE_SELECTOR = new WeChatProfileSelector(3);
		public static WeChatProfileSelector profileSelector() { return PROFILE_SELECTOR; }
		private WeChatProfileSelector.Cache mProfileCache;
		public void configureProfileCache(WeChatProfileSelector.Cache cache) { mProfileCache = cache; }
		public Local(String prefKey) {
			super(prefKey);
		}
		
		private final WeChatImageEvents imageEvents = new WeChatImageEvents();
		private final ImagePreviewLoader imagePreviews = new ImagePreviewLoader(imageEvents);
		private final WeChatReadEvents readEvents = new WeChatReadEvents();
		private final WeChatRecallEvents recallEvents = new WeChatRecallEvents();
		private final WeChatAvatar avatars = new WeChatAvatar();
		private final WeChatGroupAvatars groupAvatars = new WeChatGroupAvatars();
		static final String PREF_VOICE = "WeChatDecorator.voice_auto_transcribe";
		private final WeChatVoiceAdapter voiceAdapter = new WeChatVoiceAdapter();
		private final VoiceTranscriptionQueue voiceQueue = new VoiceTranscriptionQueue(SystemClock::elapsedRealtime, this::scheduleVoice,
				stage -> { if (BuildConfig.DEBUG) Log.d("WeChat.Voice", "stage=" + stage); });
		private boolean mVoiceAutoTranscribeEnabled;
		private Notification bypassingPost;
		private android.os.Handler avatarHandler;
		private java.util.concurrent.ScheduledExecutorService bgExecutor;
		private static final String AWAIT_AVATAR = "nevo.wechat.awaitAvatar";
		private final WeChatAvatar.InitialGate<android.util.Pair<String, Integer>, Notification, android.graphics.Bitmap> initialAvatars =
				new WeChatAvatar.InitialGate<>(SystemClock::uptimeMillis, this::scheduleAvatar, this::runBackground);
		private boolean postingInitialAvatar;
		private static final String PREF_IMAGE_PREVIEW = "WeChatDecorator.image_preview";
		private static final String PREF_IMAGE_PREVIEW_LARGE = "WeChatDecorator.image_preview_large";
		/** Opt-in: without the setting, notifications keep WeChat's original [图片] text. */
		private boolean mImagePreviewEnabled;
		private boolean mImagePreviewLargeEnabled;
		private boolean mMarkdownEnabled;
		private static void imageLog(String stage, String details) {
			if (BuildConfig.DEBUG) Log.i(TAG, "NX_IMAGE stage=" + stage + " " + details);
		}
	
		/**
		 * 
		 * Created by Oasis on 2018-11-30.
		 * Modify by Kr328 on 2019-1-5
		 * Modify by notXX on 2019-8-5
		 */
		public void onPackageReady(ClassLoader classLoader) {
			if (mVoiceAutoTranscribeEnabled) voiceAdapter.install(getAppContext(), classLoader);
			avatars.initialize(getAppContext(), classLoader);
			groupAvatars.install(getAppContext(), classLoader);
			readEvents.install(getAppContext(), classLoader, this::captureRead);
			recallEvents.install(getAppContext(), classLoader, this::onRecalled,
					PROFILE_SELECTOR, mProfileCache);
			if (! mImagePreviewEnabled) {
				imageLog("hooks_skipped", "reason=preview_disabled");
				return;
			}
			imageEvents.install(getAppContext(), classLoader, PROFILE_SELECTOR, mProfileCache);
			imagePreviews.installLargePreview(getAppContext(), classLoader, PROFILE_SELECTOR, mProfileCache);
		}

		private MessagingBuilder mMessagingBuilder;
		private final MessagingBuilder.Controller mReplyController = new MessagingBuilder.Controller() {
			@Override public ReplyTarget replyTarget(int id) { return Local.this.captureReplyTarget(id); }
			@Override public void onReplySubmitted(int id, ReplyTarget target) { Local.this.onReplySubmitted(id, target); }
			@Override public void onReplyFinished(int id, ReplyTarget target, CharSequence reply) { Local.this.onReplyFinished(id, target, reply); }

		};
		private boolean mActive;
		private boolean cancelAllObserved;
		private boolean mRoundResetReceiverRegistered;
		private final ConversationManager mConversationManager = new ConversationManager(LocalDecorator::hasArchivedNotifications);
		private final BroadcastReceiver mRoundResetReceiver = new BroadcastReceiver() {
			@Override public void onReceive(final Context context, final Intent intent) {
				if (!WeChatNotificationRemoval.ACTION_RESET_ROUND.equals(intent.getAction())
						|| !intent.hasExtra(WeChatNotificationRemoval.EXTRA_NOTIFICATION_ID)) return;
				final int id = intent.getIntExtra(WeChatNotificationRemoval.EXTRA_NOTIFICATION_ID, 0);
				final long removed = intent.getLongExtra(WeChatNotificationRemoval.EXTRA_ROUND_TOKEN, 0);
				final boolean matched = clearReadNotifications(id, removed, true);
				if (BuildConfig.DEBUG) Log.d("WeChat.Identity", "source=removal_receiver id=" + id
						+ " matched=" + matched + " tokenPresent=" + (removed != 0));
			}
		};

		@Override public void onCreate(SharedPreferences pref) {
			// Match image settings: read once when the WeChat process initializes.
			mVoiceAutoTranscribeEnabled = pref.getBoolean(PREF_VOICE, true);
			imageLog("process_init", "revision=image-events-9");
			super.onCreate(pref);
			mImagePreviewEnabled = io.github.imnotify.core.config.ModuleSettings.readBoolean(
					pref, io.github.imnotify.core.config.ModuleSettings.KEY_IMAGE_PREVIEW);
			mActive = true;
			// Use only locally available thumbnails/mid-images observed from WeChat's own thumbnail
			// pipeline. Actively invoking WeChat's image download service can race with WeChat's
			// notification refresh on OriginOS and leave the image notification dismissed; keep the
			// downloader disabled so the notification always stays and still shows a local preview.
			mImagePreviewLargeEnabled = false;
			mMarkdownEnabled = pref.getBoolean(io.github.imnotify.core.config.ModuleSettings.KEY_MARKDOWN, false);
			Log.i("WeChat.Markdown", "source=markdown_settings enabled=" + mMarkdownEnabled);
			imagePreviews.setLargePreviewEnabled(mImagePreviewLargeEnabled);
			String imageWait = null;
			try { imageWait = pref.getString(ImagePreviewPolicy.PREF_WAIT_MS, null); }
			catch (ClassCastException invalidType) { /* Invalid stored values use the default timeout. */ }
			int waitMillis = ImagePreviewPolicy.waitMillis(imageWait);
			imagePreviews.setWaitMillis(waitMillis);

			mMessagingBuilder = new MessagingBuilder(getAppContext(), mReplyController);
			if (!mRoundResetReceiverRegistered) {
				ContextCompat.registerReceiver(getAppContext(), mRoundResetReceiver,
						new IntentFilter(WeChatNotificationRemoval.ACTION_RESET_ROUND), ContextCompat.RECEIVER_EXPORTED);
				mRoundResetReceiverRegistered = true;
			}
			imageLog("decorator_ready", "disabled=" + isDisabled() + " image_preview=" + mImagePreviewEnabled
					+ " image_large=" + mImagePreviewLargeEnabled + " image_wait_ms=" + waitMillis);
		}

		/** Capture before WeChat changes unread state; the completion never looks up a newer target. */
		private synchronized Runnable captureRead(String talker) {
			if (!mActive || isDisabled()) return null;
			List<ReadTarget> targets = new java.util.ArrayList<>();
			for (int id : mConversationManager.idsForTalker(talker)) {
				Notification latest = getArchivedNotification(id);
				Conversation conversation = mConversationManager.getConversation(id);
				if (latest != null && latest.extras.getBoolean(NotificationMessages.STORED)
						&& NotificationMessages.belongsTo(conversation, latest))
					targets.add(new ReadTarget(conversation,
							latest.extras.getLong(WeChatNotificationRemoval.NOTIFICATION_ROUND_TOKEN)));
			}
			return targets.isEmpty() ? null : () -> {
				for (ReadTarget target : targets) endRound(target.conversation(), target.token(), false);
			};
		}

		private synchronized boolean clearReadNotifications(int id, long token, boolean refresh) {
			// The exported removal receiver must reference an actually archived generation.
			boolean found = getArchivedNotifications(id).stream().anyMatch(n -> WeChatNotificationRemoval.tokenMatches(
					n.extras.getLong(WeChatNotificationRemoval.NOTIFICATION_ROUND_TOKEN), token));
			return found && endRound(mConversationManager.getConversation(id), token, refresh);
		}

		private synchronized boolean endRound(Conversation expected, long token, boolean refresh) {
			if (!mActive || isDisabled() || expected == null || token <= 0) return false;
			int id = expected.id;
			if (mConversationManager.getConversation(id) != expected) return false;
			expected.round.end(token);
			Notification previous = getArchivedNotification(id);
			clearArchivedNotificationsThrough(id, n -> WeChatNotificationRemoval.tokenMatches(
					n.extras.getLong(WeChatNotificationRemoval.NOTIFICATION_ROUND_TOKEN), token));
			imagePreviews.discardReadTasks(id, token);
			if (previous != null) ImagePreviewLoader.clearReadPresentation(previous, token);
			for (Notification notification : getArchivedNotifications(id)) {
				Conversation view = mConversationManager.historySnapshot(expected, notification);
				NotificationMessages.clearReadHistory(view, notification, token);
				ImagePreviewLoader.clearReadPresentation(notification, token);
			}
			for (android.util.Pair<String, Integer> key : initialAvatars.keys()) {
				Notification pending = initialAvatars.get(key);
				if (key.second == id && pending != null && !expected.round.retains(
						pending.extras.getLong(WeChatNotificationRemoval.NOTIFICATION_ROUND_TOKEN))) initialAvatars.cancel(key);
			}
			Notification latest = getArchivedNotification(id);
			if (refresh && latest != null) repostIfActive(id, latest.clone(),
					latest.extras.getLong(WeChatNotificationRemoval.NOTIFICATION_ROUND_TOKEN), token);
			return true;
		}

		private synchronized ReplyTarget captureReplyTarget(int id) {
			Notification latest = getArchivedNotification(id);
			Conversation current = mConversationManager.getConversation(id);
			// The ended card can still accept another reply while its archive is already retired.
			if (latest == null) {
				NotificationManager manager = getAppContext().getSystemService(NotificationManager.class);
				for (android.service.notification.StatusBarNotification active : manager.getActiveNotifications()) {
					Notification n = active.getNotification();
					String peerId = n.extras.getString(NotificationMessages.PEER_ID);
					if (active.getId() != id || !n.extras.getBoolean(NotificationMessages.STORED) || peerId == null) continue;
					// A process restart can leave a normalized card alive without an in-memory archive.
					if (current.notificationPeerId == null && current.title == null && current.key == null) {
						mConversationManager.historySnapshot(current, n);
						current.title = n.extras.getCharSequence(NotificationMessages.TITLE,
								n.extras.getCharSequence(Notification.EXTRA_TITLE));
						current.contentIntent = n.contentIntent;
					}
					if (peerId.equals(current.notificationPeerId)) {
						if (!cancelAllObserved) current.presentation.restore(active.getTag(),
								n.extras.getLong(WeChatNotificationRemoval.NOTIFICATION_ROUND_TOKEN));
						latest = n;
						break;
					}
				}
			}
			return latest == null ? null : new ReplyTarget(
					latest.extras.getLong(WeChatNotificationRemoval.NOTIFICATION_ROUND_TOKEN), current, latest.deleteIntent);
		}

		private synchronized void onReplyFinished(int id, ReplyTarget target, CharSequence reply) {
			if (!mActive || isDisabled() || target == null) return;
			NotificationManager manager = getAppContext().getSystemService(NotificationManager.class);
			for (android.service.notification.StatusBarNotification active : manager.getActiveNotifications()) {
				Notification n = active.getNotification();
				if (active.getId() != id || !canCompleteReply(id, active.getTag(), target, n)) continue;
				Notification completed = NotificationMessages.completeReplyUi(getAppContext(), n, reply);
				Notification previous = bypassingPost;
				bypassingPost = completed;
				try {
					manager.notify(active.getTag(), id, completed);
				} finally { bypassingPost = previous; }
				return;
			}
		}

		/** System active cards can lag a locally accepted notify/cancel; both identities must agree. */
		synchronized boolean canCompleteReply(int id, String tag, ReplyTarget target, Notification n) {
			Conversation current = mConversationManager.getConversation(id);
			return mActive && !isDisabled() && target != null && target.conversation() != null && target.conversation().id == id
					&& n.extras.getBoolean(NotificationMessages.STORED)
					&& target.matches(current, n.extras.getLong(WeChatNotificationRemoval.NOTIFICATION_ROUND_TOKEN),
							n.extras.getString(NotificationMessages.PEER_ID))
					&& current.presentation.allows(tag, target.token());
		}

		private synchronized void onReplySubmitted(int id, ReplyTarget target) {
			if (target != null && target.conversation() != null && target.conversation().id == id)
				endRound(target.conversation(), target.token(), false);
		}

		void repostIfActive(int id, Notification notification, long expectedToken, long readToken) {
			NotificationManager manager = getAppContext().getSystemService(NotificationManager.class);
			for (android.service.notification.StatusBarNotification active : manager.getActiveNotifications()) {
				if (active.getId() != id || !WeChatNotificationRemoval.tokenMatches(expectedToken,
						active.getNotification().extras.getLong(WeChatNotificationRemoval.NOTIFICATION_ROUND_TOKEN))) continue;
				imagePreviews.discardRead(id, notification, readToken);
				notification.flags |= Notification.FLAG_ONLY_ALERT_ONCE;
				manager.notify(active.getTag(), id, notification);
				break;
			}
		}

		/** Re-read the live card on each attempt so replies, previews and removals cannot be rolled back. */
		private android.service.notification.StatusBarNotification avatarTarget(NotificationManager manager,
				String tag, int id, long token, Conversation expected) {
			if (!mActive || isDisabled() || !avatars.available()
					|| mConversationManager.getConversation(id) != expected || !expected.round.retains(token)) return null;
			for (android.service.notification.StatusBarNotification active : manager.getActiveNotifications()) {
				Notification current = active.getNotification();
				if (active.getId() == id && java.util.Objects.equals(tag, active.getTag())
						&& WeChatNotificationRemoval.tokenMatches(token,
							current.extras.getLong(WeChatNotificationRemoval.NOTIFICATION_ROUND_TOKEN))
						&& current.extras.getBoolean(NotificationMessages.STORED)
						&& java.util.Objects.equals(expected.notificationPeerId, current.extras.getString(NotificationMessages.PEER_ID))
						&& !current.extras.getBoolean(NotificationMessages.RECALL_PROMPT)
						&& current.getLargeIcon() == null) return active;
			}
			return null;
		}

		private void requestAvatar(NotificationManager manager, String tag, int id, Notification notification,
				Conversation expected) {
			if (!avatars.available()) return;
			long token = notification.extras.getLong(WeChatNotificationRemoval.NOTIFICATION_ROUND_TOKEN);
			WeChatAvatar.startDeferred(this::scheduleAvatar, this::runBackground,
					() -> avatarTarget(manager, tag, id, token, expected),
					active -> avatars.load(expected.key),
					(active, bitmap) -> {
				Notification updated = Notification.Builder.recoverBuilder(getAppContext(), active.getNotification().clone())
						.setLargeIcon(bitmap).setOnlyAlertOnce(true).build();
				manager.notify(tag, id, updated);
				if (BuildConfig.DEBUG) Log.d("WeChat.Avatar", "source=refresh_posted");
			});
		}

		private void requestVoice(NotificationManager manager, String tag, int id, Notification notification, Conversation expected) {
			if (!mVoiceAutoTranscribeEnabled) return;
			long serverId = notification.extras.getLong(NotificationMessages.SERVER_ID);
			if (!NotificationMessages.isFirstAppearance(notification, serverId)) return;
			WeChatVoiceAdapter.Capture capture = voiceAdapter.find(expected.key, serverId);
			if (capture == null) return;
			long token = notification.extras.getLong(WeChatNotificationRemoval.NOTIFICATION_ROUND_TOKEN);
			scheduleVoice(() -> voiceQueue.submit(capture.id, capture,
					() -> voiceTarget(tag, id, expected, token, capture),
					text -> finishVoice(manager, tag, id, expected, token, capture, text)), 0);
		}

		private synchronized boolean voiceTarget(String tag, int id, Conversation expected, long token, WeChatVoiceAdapter.Capture capture) {
			if (!mActive || !mVoiceAutoTranscribeEnabled || !capture.valid() || mConversationManager.getConversation(id) != expected
					|| !expected.round.retains(token)) return false;
			Notification latest = getArchivedNotification(id);
			if (latest == null || !expected.presentation.allows(tag,
					latest.extras.getLong(WeChatNotificationRemoval.NOTIFICATION_ROUND_TOKEN))
					|| !java.util.Objects.equals(expected.notificationPeerId, latest.extras.getString(NotificationMessages.PEER_ID))
					|| !NotificationMessages.containsServerId(latest, capture.id.serverId())) return false;
			return !RecallHistory.contains(latest.extras.getLongArray(NotificationMessages.RECALLED_IDS),
					capture.id.serverId());
		}

		private synchronized void finishVoice(NotificationManager manager, String tag, int id, Conversation expected, long token,
				WeChatVoiceAdapter.Capture capture, String text) {
			if (!voiceTarget(tag, id, expected, token, capture)) return;
			// The archive is updated as well so a later message or deferred first-avatar post retains the result.
			for (Notification archived : getArchivedNotifications(id)) {
				if (expected.round.retains(archived.extras.getLong(WeChatNotificationRemoval.NOTIFICATION_ROUND_TOKEN))
						&& java.util.Objects.equals(expected.notificationPeerId, archived.extras.getString(NotificationMessages.PEER_ID)))
					VoiceNotificationText.apply(archived, capture.id.serverId(), text);
			}
			for (android.service.notification.StatusBarNotification active : manager.getActiveNotifications()) {
				if (active.getId() != id || !java.util.Objects.equals(tag, active.getTag())) continue;
				Notification current = active.getNotification();
				if (!expected.presentation.allows(tag, current.extras.getLong(WeChatNotificationRemoval.NOTIFICATION_ROUND_TOKEN))
						|| !java.util.Objects.equals(expected.notificationPeerId, current.extras.getString(NotificationMessages.PEER_ID))) return;
				Notification copy = current.clone();
				if (!VoiceNotificationText.apply(copy, capture.id.serverId(), text)) return;
				Notification result = Notification.Builder.recoverBuilder(getAppContext(), copy).setOnlyAlertOnce(true).build();
				markActionsSerialized(result);
				Notification previous = bypassingPost;
				bypassingPost = result;
				try { manager.notify(tag, id, result); }
				finally { bypassingPost = previous; }
				return;
			}
		}

		private android.os.Handler mainHandler() {
			if (avatarHandler == null) avatarHandler = new android.os.Handler(android.os.Looper.getMainLooper());
			return avatarHandler;
		}

		private synchronized java.util.concurrent.ScheduledExecutorService backgroundExecutor() {
			if (bgExecutor == null) {
				bgExecutor = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(runnable -> {
					Thread thread = new Thread(runnable, "nevo-wechat-bg");
					thread.setDaemon(true);
					return thread;
				});
			}
			return bgExecutor;
		}

		private void runBackground(Runnable task) {
			java.util.concurrent.ScheduledExecutorService executor;
			synchronized (this) {
				if (!mActive) return;
				executor = backgroundExecutor();
			}
			try {
				executor.execute(() -> {
					try { task.run(); }
					catch (RuntimeException failure) {
						Log.w("WeChat.Avatar", "source=bg_failed type=" + failure.getClass().getSimpleName());
					}
				});
			} catch (java.util.concurrent.RejectedExecutionException ignored) {}
		}

		private void scheduleVoice(Runnable task, long delay) {
			java.util.concurrent.ScheduledExecutorService executor;
			synchronized (this) {
				if (!mActive) return;
				executor = backgroundExecutor();
			}
			try {
				executor.schedule(() -> {
					try { task.run(); }
					catch (RuntimeException failure) {
						Log.w("WeChat.Voice", "source=voice_failed type=" + failure.getClass().getSimpleName());
					}
				}, Math.max(0, delay), java.util.concurrent.TimeUnit.MILLISECONDS);
			} catch (java.util.concurrent.RejectedExecutionException ignored) {}
		}

		private void scheduleAvatar(Runnable task, long delay) {
			mainHandler().postDelayed(() -> {
				synchronized (Local.this) {
					try { task.run(); }
					catch (RuntimeException failure) {
						Log.w("WeChat.Avatar", "source=refresh_failed type=" + failure.getClass().getSimpleName());
					}
				}
			}, delay);
		}

		@Override public synchronized boolean beforePost(NotificationManager manager, String tag, int id, Notification n,
				boolean cancellationObserved) {
			if (n == bypassingPost) return false;
			Conversation current = mConversationManager.getConversation(id);
			if (rejectsSnapshot(current, n)) return true;
			boolean fresh = n.extras.getBoolean(AWAIT_AVATAR);
			n.extras.remove(AWAIT_AVATAR);
			if (postingInitialAvatar) return false;
			android.util.Pair<String, Integer> key = android.util.Pair.create(tag, id);
			boolean replacing = initialAvatars.contains(key);
			Notification latestPost = getArchivedNotification(id);
			if ((fresh || replacing) && latestPost != null && !WeChatNotificationRemoval.tokenMatches(
					n.extras.getLong(WeChatNotificationRemoval.NOTIFICATION_ROUND_TOKEN),
					latestPost.extras.getLong(WeChatNotificationRemoval.NOTIFICATION_ROUND_TOKEN))) return true;
			if (!fresh && !replacing || isDisabled() || !avatars.available() || n.getLargeIcon() != null
					|| !n.extras.getBoolean(NotificationMessages.STORED)
					|| n.extras.getBoolean(NotificationMessages.RECALL_PROMPT)) {
				initialAvatars.cancel(key);
				return false;
			}
			if (!replacing) for (android.service.notification.StatusBarNotification active : manager.getActiveNotifications()) {
				if (active.getId() == id && java.util.Objects.equals(tag, active.getTag())) {
					requestAvatar(manager, tag, id, n, current);
					return false;
				}
			}
			if (!cancellationObserved) {
				initialAvatars.cancel(key);
				requestAvatar(manager, tag, id, n, current);
				return false;
			}
			long token = n.extras.getLong(WeChatNotificationRemoval.NOTIFICATION_ROUND_TOKEN);
			boolean deferred = initialAvatars.offer(key, n.clone(), () -> {
				Notification latest = getArchivedNotification(id);
				return mActive && !isDisabled() && mConversationManager.getConversation(id) == current
						&& latest != null && current.round.retains(token) && WeChatNotificationRemoval.tokenMatches(token,
							latest.extras.getLong(WeChatNotificationRemoval.NOTIFICATION_ROUND_TOKEN))
						&& !latest.extras.getBoolean(NotificationMessages.RECALL_PROMPT);
			}, () -> avatars.load(current.key), (pending, bitmap) -> {
				// Recall/read metadata may have changed while waiting; use the validated current archive.
				Notification latest = getArchivedNotification(id);
				Notification outgoing = prepareInitialAvatar(getAppContext(), latest, bitmap);
				boolean needsDecoration = outgoing.getLargeIcon() != null || hasRecallMetadata(outgoing);
				if (!needsDecoration && hasSerializedActions(latest)) markActionsSerialized(outgoing);
				if (needsDecoration) {
					postingInitialAvatar = true;
					try { manager.notify(tag, id, outgoing); }
					finally { postingInitialAvatar = false; }
				} else {
					Notification previous = bypassingPost;
					bypassingPost = outgoing;
					try { manager.notify(tag, id, outgoing); }
					finally { bypassingPost = previous; }
				}
				if (outgoing.getLargeIcon() == null) requestAvatar(manager, tag, id, outgoing, current);
				if (BuildConfig.DEBUG) Log.i("WeChat.Avatar", "source=initial_dispatched avatar=" + (outgoing.getLargeIcon() != null));
			});
			if (!deferred) requestAvatar(manager, tag, id, n, current);
			return deferred;
		}

		private static boolean hasRecallMetadata(Notification n) {
			if (n.extras.getBoolean(NotificationMessages.RECALL_PROMPT)) return true;
			long[] recalled = n.extras.getLongArray(NotificationMessages.RECALLED_IDS);
			return recalled != null && recalled.length > 0;
		}

		static Notification prepareInitialAvatar(Context context, Notification latest, android.graphics.Bitmap bitmap) {
			Notification outgoing = latest.clone();
			outgoing.extras.remove(AWAIT_AVATAR);
			if (RecallHistory.contains(outgoing.extras.getLongArray(NotificationMessages.RECALLED_IDS),
					outgoing.extras.getLong(NotificationMessages.SERVER_ID)))
				outgoing.extras.putBoolean(NotificationMessages.RECALL_PROMPT, true);
			if (bitmap != null) try {
				outgoing = Notification.Builder.recoverBuilder(context, outgoing).setLargeIcon(bitmap).build();
			} catch (RuntimeException failure) {
				Log.w("WeChat.Avatar", "source=initial_build_failed type=" + failure.getClass().getSimpleName());
			}
			return outgoing;
		}

		@Override public synchronized void onCancel(String tag, int id) {
			mConversationManager.getConversation(id).presentation.cancel(tag);
			android.util.Pair<String, Integer> key = android.util.Pair.create(tag, id);
			Notification pending = initialAvatars.get(key);
			initialAvatars.cancel(key);
			if (pending != null) clearReadNotifications(id,
					pending.extras.getLong(WeChatNotificationRemoval.NOTIFICATION_ROUND_TOKEN), false);
		}

		@Override public synchronized void onCancelAll() {
			cancelAllObserved = true;
			mConversationManager.cancelAllPresentations();
			for (android.util.Pair<String, Integer> key : initialAvatars.keys())
				onCancel(key.first, key.second);
		}

		private synchronized void onRecalled(String talker, long serverId) {
			if (!mActive || isDisabled()) return;
			for (int id : mConversationManager.idsForTalker(talker)) {
				for (Notification archived : getArchivedNotifications(id)) {
					if (!talker.equals(archived.extras.getString(NotificationMessages.KEY))) continue;
					NotificationMessages.markRecall(archived, serverId);
				}
				Notification latest = getArchivedNotification(id);
				if (latest == null || !talker.equals(latest.extras.getString(NotificationMessages.KEY))
						|| !NotificationMessages.containsServerId(latest, serverId)) continue;
				long token = latest.extras.getLong(WeChatNotificationRemoval.NOTIFICATION_ROUND_TOKEN);
				// Recheck the live notification on the main thread; never revive a removed/replaced one.
				mainHandler().post(() -> {
					synchronized (Local.this) {
						if (!mActive || isDisabled() || getArchivedNotification(id) != latest) return;
						NotificationManager manager = getAppContext().getSystemService(NotificationManager.class);
						for (android.service.notification.StatusBarNotification active : manager.getActiveNotifications()) {
							if (active.getId() != id || !WeChatNotificationRemoval.tokenMatches(token,
									active.getNotification().extras.getLong(WeChatNotificationRemoval.NOTIFICATION_ROUND_TOKEN))) continue;
							Notification updated = latest.clone();
							if (updated.extras.getLong(NotificationMessages.SERVER_ID) == serverId)
								updated.extras.putBoolean(NotificationMessages.RECALL_PROMPT, true);
							imagePreviews.discard(active.getTag(), id, updated);
							manager.notify(active.getTag(), id, updated);
							break;
						}
					}
				});
			}
		}

		private static boolean rejectsSnapshot(Conversation current, Notification notification) {
			Bundle extras = notification.extras;
			return extras.getBoolean(NotificationMessages.STORED) && (!current.round.retains(
					extras.getLong(WeChatNotificationRemoval.NOTIFICATION_ROUND_TOKEN))
					|| current.notificationPeerId != null && extras.getString(NotificationMessages.PEER_ID) != null
					&& !current.notificationPeerId.equals(extras.getString(NotificationMessages.PEER_ID)));
		}

		@Override public synchronized Decorating apply(NotificationManager nm, String tag, int id, Notification n) {
			if (n == bypassingPost) return Decorating.Processed;
			if (n.extras.getBoolean(EXTRA_SUPPRESSED_RECALL)) return Decorating.StopPost;
			Conversation current = mConversationManager.getConversation(id);
			if (rejectsSnapshot(current, n)) return Decorating.StopPost;
			if (ImagePreviewLoader.isPreview(n)) return Decorating.Processed;
			// Preserve the verified source key before conversation normalization can rewrite presentation extras.
			final ImagePreviewLoader.Identity imageIdentity = mImagePreviewEnabled ? ImagePreviewLoader.notificationIdentity(n) : null;
			NotificationMarkdown.restoreText(n.extras);
			if (BuildConfig.DEBUG) Log.d(TAG, "apply tag " + tag + " id " + id);

			// 排除通话通知（语音通话、视频通话）- 只排除通话状态通知，不排除普通消息
			if (id == 40 || id == 41) {
				final CharSequence textCheck = n.extras.getCharSequence(Notification.EXTRA_TEXT);
				if (textCheck != null) {
					final String textStr = textCheck.toString();
					if (id == 41 && textStr.contains("邀请你")) {
						if (textStr.contains("视频通话")) {
							sLastVideoCallInviteAt = SystemClock.elapsedRealtime();
							if (BuildConfig.DEBUG) Log.d(TAG, "Detected video call invitation");
						} else if (textStr.contains("语音通话")) {
							sLastVideoCallInviteAt = 0;
							if (BuildConfig.DEBUG) Log.d(TAG, "Detected voice call invitation");
						}
					}
					if (textStr.contains("邀请你") || textStr.contains("通话中") ||
						textStr.contains("calling") || textStr.contains("Voice call") || textStr.contains("Video call")) {
						if (BuildConfig.DEBUG) Log.d(TAG, "Skipping voice/video call notification");
						return Decorating.Unprocessed;
					}
				}
			}

			final Bundle extras = n.extras;
			final Notification.CarExtender.UnreadConversation originalCar = new Notification.CarExtender(n).getUnreadConversation();
			if (originalCar != null) n.deleteIntent = originalCar.getReadPendingIntent();
			CharSequence title = extras.getCharSequence(Notification.EXTRA_TITLE);
			if (extras.getBoolean(NotificationMessages.STORED) && extras.getString(NotificationMessages.TITLE) != null)
				title = extras.getString(NotificationMessages.TITLE);
			if (title == null || title.length() == 0) {
				Log.w(TAG, "Title is missing; leaving notification untouched");
				return Decorating.Unprocessed;
			}
			if (title != (title = EmojiTranslator.translate(title))) extras.putCharSequence(Notification.EXTRA_TITLE, title);
			final String storedKey = extras.getBoolean(NotificationMessages.STORED)
					|| extras.getBoolean(WeChatRecallEvents.VERIFIED_KEY) ? extras.getString(NotificationMessages.KEY) : null;
			final boolean sameTalker = ConversationClassification.sameKnownTalker(current.key, storedKey);
			final android.app.PendingIntent replyTarget = originalCar == null ? null : originalCar.getReplyPendingIntent();
			// An unchanged native reply target whose talker was resolved is stronger than a refreshed click target.
			final boolean sameResolvedReply = current.key != null && current.replyIntent != null
					&& current.replyIntent.equals(replyTarget);
			final boolean replyTargetChanged = !extras.getBoolean(NotificationMessages.STORED) && current.replyIntent != null
					&& replyTarget != null && !current.replyIntent.equals(replyTarget) && !sameTalker;
			final boolean targetChanged = !extras.getBoolean(NotificationMessages.STORED) && current.contentIntent != null
					&& n.contentIntent != null && !current.contentIntent.equals(n.contentIntent) && !sameTalker && !sameResolvedReply;
			final Conversation cached;
			if (current.title != null && (targetChanged || replyTargetChanged || !MessageIdentityPolicy.sameConversation(current.title.toString(), current.key,
					title.toString(), storedKey))) {
				mConversationManager.resetConversation(id);
				clearArchivedNotifications(id);
				cached = mConversationManager.getConversation(id);
			} else cached = current;
			cached.title = title;
			if (extras.getBoolean(WeChatRecallEvents.VERIFIED_KEY))
				mConversationManager.acceptTalker(cached, storedKey);
			cached.contentIntent = n.contentIntent;
			if (replyTarget != null) cached.replyIntent = replyTarget;
			if (!extras.getBoolean(NotificationMessages.STORED)
					|| extras.getLong(WeChatNotificationRemoval.NOTIFICATION_ROUND_TOKEN) == 0)
				extras.putLong(WeChatNotificationRemoval.NOTIFICATION_ROUND_TOKEN,
						WeChatNotificationRemoval.nextToken());
			n.color = PRIMARY_COLOR;        // Tint the small icon

			String channel_id = n.getChannelId();
			if (CHANNEL_MISC.equals(channel_id)) return Decorating.Unprocessed;	// Misc. notifications on Android 8+.
			
			final CharSequence text = extras.getCharSequence(Notification.EXTRA_TEXT);
			String content = text != null ? text.toString() : null;
			// [2条]... / [2則]...
			final NotificationMessages.UnreadPrefix unreadPrefix = NotificationMessages.parseUnreadPrefix(content);
			if (unreadPrefix != null && unreadPrefix.hasUnit()) {
				n.number = unreadPrefix.count();
				if (BuildConfig.DEBUG) Log.d(TAG, "n.number " + n.number);
				content = unreadPrefix.rest();
			}
			// 修正通话类型：微信 CarExtender 总是发送 [语音通话]，需要根据 id=41 通知修正为 [视频通话]
			if (content != null && content.contains("[语音通话]") && sLastVideoCallInviteAt != 0) {
				final long elapsed = SystemClock.elapsedRealtime() - sLastVideoCallInviteAt;
				// H3: 使用后立即清理，避免脏数据影响后续通知
				sLastVideoCallInviteAt = 0;
				if (elapsed >= 0 && elapsed < 30_000L) {  // 30秒内的通话通知有效
					content = content.replace("[语音通话]", "[视频通话]");
					extras.putCharSequence(Notification.EXTRA_TEXT, content);
					if (BuildConfig.DEBUG) Log.d(TAG, "Corrected call type to video");
				}
			}
			// 撤回...
			boolean is_recall = extras.getBoolean(NotificationMessages.RECALL_PROMPT);
			if (content != null && content.contains("撤回") && n.tickerText == null) {
				if (RecallHistory.isPrompt(content)) {
					is_recall = true;
					extras.putBoolean(NotificationMessages.RECALL_PROMPT, true);
					if (BuildConfig.DEBUG) Log.d(TAG, "recall notification detected");
				} else {
					// E.g. web login confirmation notification.
					if (BuildConfig.DEBUG) Log.d(TAG, "Skip further process for non-conversation notification");
					return Decorating.Unprocessed;
				}
			}
			if (content == null || content.isEmpty()) return Decorating.Unprocessed;

			extras.putCharSequence(Notification.EXTRA_TEXT, content);

			final Icon icon = n.getLargeIcon();
			if (icon != null) cached.icon = IconCompat.createFromIcon(getAppContext(), icon);
			final Conversation conversation = mConversationManager.snapshot(cached, n);
			if (is_recall) conversation.setType(conversation.isGroupChat()
					? Conversation.TYPE_GC_RECALL : Conversation.TYPE_DM_RECALL);
			final boolean is_group_chat = conversation.isGroupChat();
			if (is_group_chat && !CHANNEL_DND.equals(channel_id)) setChannelId(n, CHANNEL_GROUP_CONVERSATION);
			else if (channel_id == null || (!is_group_chat && CHANNEL_GROUP_CONVERSATION.equals(channel_id)))
				setChannelId(n, CHANNEL_MESSAGE);
			extras.putBoolean(Notification.EXTRA_SHOW_WHEN, true);
			setSortKey(n, String.valueOf(Long.MAX_VALUE - n.when + (is_group_chat ? GROUP_CHAT_SORT_KEY_SHIFT : 0))); // Place group chat below other messages

			if (!mActive || mMessagingBuilder == null) return Decorating.Unprocessed;
			final List<Notification> archive = getArchivedNotifications(id);
			final MessagingStyle messaging = mMessagingBuilder.buildConversation(conversation, id, n, archive, originalCar);
			if (messaging == null) return Decorating.Unprocessed;
			if (is_group_chat) applyGroupMemberIcons(messaging, conversation, nm, tag, id);
			final List<MessagingStyle.Message> messages = messaging.getMessages();
			if (messages.isEmpty()) {
				if (extras.getBoolean(NotificationMessages.RECALL_PROMPT)) {
					extras.putBoolean(EXTRA_SUPPRESSED_RECALL, true);
					clearArchivedNotifications(id);
					nm.cancel(tag, id);
				}
				return Decorating.StopPost;
			}
			NotificationMessages.stamp(conversation, n);
			cache(id, n);
			if (!extras.getBoolean(NotificationMessages.STORED)) cached.presentation.accept(tag,
					extras.getLong(WeChatNotificationRemoval.NOTIFICATION_ROUND_TOKEN));

			if (mImagePreviewEnabled) {
				if (content.endsWith("[图片]")) {
					// The car conversation resolves the talker (key_username) while rebuilding; queue on that identity.
					imagePreviews.request(getAppContext(), nm, tag, id, n, () -> cached.key, messages, imageIdentity);
				} else {
					// A later message replaces the notification; keep the image while it is still part of the conversation.
					imagePreviews.keepPreview(getAppContext(), nm, tag, id, n, conversation.key, messages);
				}
			}
			// Compact titles already include the peer; groups and self-only transcripts still need an explicit title.
			final boolean needsConversationTitle = is_group_chat || messages.stream().noneMatch(message -> message.getPerson() != null);
			messaging.setGroupConversation(is_group_chat).setConversationTitle(needsConversationTitle ? title : null);
			final boolean firstAvatarRequest = !extras.getBoolean(NotificationMessages.STORED)
					&& conversation.getType() != Conversation.TYPE_BOT
					&& !is_recall && conversation.icon == null && n.getLargeIcon() == null;
			boolean newVoiceCandidate = !extras.getBoolean(NotificationMessages.STORED)
					&& extras.getBoolean(WeChatRecallEvents.VERIFIED_KEY) && !is_recall;
			NotificationMessages.flatIntoExtras(messaging, extras);
			if (newVoiceCandidate) requestVoice(nm, tag, id, n, cached);
			WeChatNotificationAppearance.mark(n);
			NotificationMarkdown.apply(n, mMarkdownEnabled, WeChatDecorator.WECHAT_PACKAGE);
			extras.putString(Notification.EXTRA_TEMPLATE, TEMPLATE_MESSAGING);
			// A native text card also takes precedence over MessagingStyle on the first post.
			WeChatNotificationAppearance.clearNativeContentViews(n);
			if (firstAvatarRequest) extras.putBoolean(AWAIT_AVATAR, true);

			if (extras.getCharSequenceArray(Notification.EXTRA_REMOTE_INPUT_HISTORY) != null)
				n.flags |= Notification.FLAG_ONLY_ALERT_ONCE;		// No more alert for direct-replied notification.

			// 维护NotificationChannel
			channel_id = n.getChannelId();
			if (channel_id != null && nm.getNotificationChannel(channel_id) == null) {
				NotificationChannel channel = switch (channel_id) {
					case CHANNEL_GROUP_CONVERSATION -> makeChannel(CHANNEL_GROUP_CONVERSATION, "新群组消息通知");
					case CHANNEL_MESSAGE -> migrate(nm, OLD_CHANNEL_MESSAGE, CHANNEL_MESSAGE, "新消息通知");
					default -> null;
				};
				if (channel != null) {
					try {
						nm.createNotificationChannel(channel);
					} catch (Exception e) {
						Log.w(TAG, "Failed to createNotificationChannel: " + channel_id + " " + e.getMessage());
					}
				}
			}
			return Decorating.Processed;
		}

		private static final char GROUP_SENDER_KEY_MARK = '\u0001';
		private static final String GROUP_HIDDEN_EXTRA = "imnotify.group.hidden";
		private static volatile IconCompat sGroupHiddenIcon;

		private static IconCompat groupHiddenIcon() {
			IconCompat icon = sGroupHiddenIcon;
			if (icon == null) {
				final android.graphics.Bitmap blank = android.graphics.Bitmap.createBitmap(
						1, 1, android.graphics.Bitmap.Config.ARGB_8888);
				sGroupHiddenIcon = icon = IconCompat.createWithBitmap(blank);
			}
			return icon;
		}

		private static String groupSenderBase(androidx.core.app.Person person) {
			String base = person.getKey();
			if (base == null || base.isEmpty()) {
				base = person.getName() == null ? "member" : person.getName().toString();
			}
			final int mark = base.indexOf(GROUP_SENDER_KEY_MARK);
			if (mark >= 0) base = base.substring(0, mark);
			return base.isEmpty() ? "member" : base;
		}

		/**
		 * Group rows show the member's real avatar instead of a name-letter placeholder. Each
		 * message gets its own sender key: Android/OriginOS groups consecutive messages from the
		 * same Person and positions the group avatar across the whole block (between two lines).
		 * A per-message key keeps one line per group so the avatar is aligned with that line.
		 * Consecutive messages from the same member after the first hide both the repeated name
		 * and avatar, matching the native group-chat digest layout.
		 *
		 * Cached icons are applied immediately; a cold room triggers one bounded background
		 * lookup that silently reposts the same conversation card when icons arrive.
		 */
		private void applyGroupMemberIcons(MessagingStyle messaging, Conversation conversation,
				NotificationManager nm, String tag, int id) {
			final String roomId = conversation.key;
			final boolean hasRoom = roomId != null && roomId.endsWith("@chatroom");
			final boolean lookup = hasRoom && groupAvatars.available();
			final List<MessagingStyle.Message> messages = messaging.getMessages();
			boolean missing = false;
			String previousBase = null;
			for (int i = 0; i < messages.size(); i++) {
				final MessagingStyle.Message message = messages.get(i);
				final androidx.core.app.Person person = message.getPerson();
				if (person == null) {
					previousBase = null;
					continue;
				}
				final String base = groupSenderBase(person);
				final boolean repeated = base.equals(previousBase);
				previousBase = base;
				final boolean wasHidden = message.getExtras().getBoolean(GROUP_HIDDEN_EXTRA, false);
				if (repeated) {
					final MessagingStyle.Message replacement = new MessagingStyle.Message(
							message.getText(), message.getTimestamp(),
							groupSenderPerson(person, groupHiddenIcon(), i, "", true));
					copyMessageContent(message, replacement);
					replacement.getExtras().putBoolean(GROUP_HIDDEN_EXTRA, true);
					messages.set(i, replacement);
					continue;
				}
				IconCompat icon = lookup ? groupAvatars.iconFor(roomId, base) : null;
				if (icon == null && !wasHidden) icon = person.getIcon();
				if (lookup && icon == null) missing = true;
				final String displayName = person.getName() != null && person.getName().length() > 0
						? person.getName().toString() : base;
				final MessagingStyle.Message replacement = new MessagingStyle.Message(
						message.getText(), message.getTimestamp(),
						groupSenderPerson(person, icon, i, displayName, false));
				copyMessageContent(message, replacement);
				replacement.getExtras().remove(GROUP_HIDDEN_EXTRA);
				messages.set(i, replacement);
			}
			if (missing) groupAvatars.requestAsync(roomId, () -> repostGroupMemberIcons(nm, tag, id, roomId));
		}

		private static void copyMessageContent(MessagingStyle.Message from, MessagingStyle.Message to) {
			if (from.getDataMimeType() != null) to.setData(from.getDataMimeType(), from.getDataUri());
			to.getExtras().putAll(from.getExtras());
		}

		/**
		 * Clones a member Person with a unique per-message key. Consecutive rows from the same
		 * member pass a blank name and transparent icon so they read as continuation lines.
		 */
		private static androidx.core.app.Person groupSenderPerson(androidx.core.app.Person original,
				IconCompat icon, int index, String displayName, boolean hidden) {
			final String base = groupSenderBase(original);
			final androidx.core.app.Person.Builder builder = new androidx.core.app.Person.Builder()
					.setName(displayName).setKey(base + GROUP_SENDER_KEY_MARK + index)
					.setUri(original.getUri()).setBot(original.isBot()).setImportant(original.isImportant());
			final IconCompat actual = icon != null ? icon : original.getIcon();
			if (actual != null) builder.setIcon(actual);
			return builder.build();
		}

		private synchronized void repostGroupMemberIcons(NotificationManager nm, String tag, int id, String roomId) {
			if (!mActive || isDisabled() || !groupAvatars.available()) return;
			final Notification latest = getArchivedNotification(id);
			if (latest == null || !latest.extras.getBoolean(NotificationMessages.STORED)) return;
			if (!roomId.equals(latest.extras.getString(NotificationMessages.KEY))) return;
			final Notification copy = latest.clone();
			final MessagingStyle messaging = MessagingStyle.extractMessagingStyleFromNotification(copy);
			if (messaging == null || !messaging.isGroupConversation()) return;
			boolean changed = false;
			final List<MessagingStyle.Message> messages = messaging.getMessages();
			for (int i = 0; i < messages.size(); i++) {
				final MessagingStyle.Message message = messages.get(i);
				final androidx.core.app.Person person = message.getPerson();
				if (person == null || message.getExtras().getBoolean(GROUP_HIDDEN_EXTRA, false)) continue;
				if (person.getIcon() != null) continue;
				final String base = groupSenderBase(person);
				final IconCompat icon = groupAvatars.iconFor(roomId, base);
				if (icon == null) continue;
				final String displayName = person.getName() != null && person.getName().length() > 0
						? person.getName().toString() : base;
				final androidx.core.app.Person withIcon = groupSenderPerson(person, icon, i, displayName, false);
				final MessagingStyle.Message replacement = new MessagingStyle.Message(
						message.getText(), message.getTimestamp(), withIcon);
				copyMessageContent(message, replacement);
				replacement.getExtras().remove(GROUP_HIDDEN_EXTRA);
				messages.set(i, replacement);
				changed = true;
			}
			if (!changed) return;
			NotificationMessages.flatIntoExtras(messaging, copy.extras);
			final Notification result = Notification.Builder.recoverBuilder(getAppContext(), copy)
					.setOnlyAlertOnce(true).build();
			markActionsSerialized(result);
			cache(id, result);
			final Notification previous = bypassingPost;
			bypassingPost = result;
			try { nm.notify(tag, id, result); }
			finally { bypassingPost = previous; }
			if (BuildConfig.DEBUG) Log.d("WeChat.Avatar", "source=group_icons_posted");
		}

		private NotificationChannel migrate(NotificationManager nm, final String old_id, final String new_id, final String new_name) {
			final NotificationChannel oldChannel = nm.getNotificationChannel(old_id);
			nm.deleteNotificationChannel(old_id);
			return oldChannel != null ? cloneChannel(oldChannel, new_id, new_name) : makeChannel(new_id, new_name);
		}

		private NotificationChannel makeChannel(final String channel_id, final String name) {
			final NotificationChannel channel = new NotificationChannel(channel_id, name, NotificationManager.IMPORTANCE_HIGH/* Allow heads-up (by default) */);
			channel.setSound(Settings.System.DEFAULT_NOTIFICATION_URI,
					new AudioAttributes.Builder().setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
							.setUsage(AudioAttributes.USAGE_NOTIFICATION_COMMUNICATION_INSTANT).build());
			channel.enableLights(true);
			channel.setLightColor(LIGHT_COLOR);
			return channel;
		}

		static NotificationChannel cloneChannel(final NotificationChannel channel, final String id, final String new_name) {
			final NotificationChannel clone = new NotificationChannel(id, new_name, channel.getImportance());
			clone.setGroup(channel.getGroup());
			clone.setDescription(channel.getDescription());
			clone.setLockscreenVisibility(channel.getLockscreenVisibility());
			clone.setSound(channel.getSound(), channel.getAudioAttributes());
			clone.setBypassDnd(channel.canBypassDnd());
			clone.setLightColor(channel.getLightColor());
			clone.enableLights(channel.shouldShowLights());
			clone.setShowBadge(channel.canShowBadge());
			if (SDK_INT >= 35 && channel.getVibrationEffect() != null)
				clone.setVibrationEffect(channel.getVibrationEffect());
			else clone.setVibrationPattern(channel.getVibrationPattern());
			clone.enableVibration(channel.shouldVibrate());
			return clone;
		}

		@Override public synchronized void onDestroy() {
			mActive = false;
			if (bgExecutor != null) {
				bgExecutor.shutdownNow();
				bgExecutor = null;
			} else {
				voiceQueue.clear();
			}
			voiceAdapter.close();
			initialAvatars.clear();
			if (avatarHandler != null) avatarHandler.removeCallbacksAndMessages(null);
			if (mMessagingBuilder != null) {
				mMessagingBuilder.close();
				mMessagingBuilder = null;
			}
			if (mRoundResetReceiverRegistered) {
				try { getAppContext().unregisterReceiver(mRoundResetReceiver); }
				catch (final RuntimeException ignored) {}
				mRoundResetReceiverRegistered = false;
			}
			super.onDestroy();
		}

	}
}
