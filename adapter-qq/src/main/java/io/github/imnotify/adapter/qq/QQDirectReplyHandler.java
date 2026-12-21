package io.github.imnotify.adapter.qq;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.oasisfeng.nevo.sdk.NevoDecoratorService;

import java.lang.reflect.Method;

import io.github.imnotify.core.adapter.AdapterContext;
import io.github.imnotify.core.config.ModuleSettings;
import io.github.imnotify.core.model.ConversationSnapshot;
import io.github.imnotify.core.model.NormalizedMessage;
import io.github.imnotify.core.model.ReplyCallback;
import io.github.imnotify.core.reply.DirectReplyHandler;
import io.github.imnotify.core.reply.NotificationActions;

/**
 * QQ 9.2.70 direct reply.
 *
 * Primary route: QQ's own notification pipeline does not expose a Notification.Action RemoteInput
 * on 9.2.70, so the reply action created by the shared layer dispatches through QQ's verified
 * notification-reply sender interface IMsgSendHelper.sendText(peerUid, chatType, content), using
 * the conversation target captured from MsgNotifyItem / RecentContactInfo.
 *
 * Fallback: if a future QQ build/notification carries a native free-form RemoteInput action, the
 * original behaviour of reusing that action is kept.
 */
final class QQDirectReplyHandler implements DirectReplyHandler {
	private static final String TAG = "ImNotify.QQ";
	private static final String REPLY_RESULT_KEY = "imnotify_reply";

	private final AdapterContext adapterContext;
	private static volatile Object sSendHelper;
	private static volatile Method sSendText;

	QQDirectReplyHandler(@NonNull AdapterContext adapterContext) {
		this.adapterContext = adapterContext;
	}

	@Override public boolean isAvailable(@NonNull NormalizedMessage message) {
		return true; // Availability is decided per notification in prepare().
	}

	@Override @Nullable
	public Registration prepare(@NonNull ConversationSnapshot conversation, @NonNull NormalizedMessage latest,
			@NonNull Notification sourceNotification) {
		try {
			final QQNotificationTargetStore.Target target = QQNotificationTargetStore.find(conversation.conversationId());
			if (target != null && target.isValid()) {
				Log.i(TAG, "reply_route internal chatType=" + target.chatType);
				return internalRegistration(target);
			}
			final Registration fallback = nativeRemoteInputRegistration(sourceNotification);
			Log.i(TAG, "reply_route " + (fallback != null ? "native_remote_input" : "none"));
			return fallback;
		} catch (Throwable failure) {
			return null;
		}
	}

	private Registration internalRegistration(QQNotificationTargetStore.Target target) {
		return new Registration() {
			final boolean quickReplies = ModuleSettings.readBoolean(adapterContext.preferences, ModuleSettings.KEY_QQ_QUICK_REPLY);
			@Override public String resultKey() { return REPLY_RESULT_KEY; }
			@Override public CharSequence label() { return "回复"; }
			@Override public CharSequence[] choices() {
				return quickReplies ? new CharSequence[]{"好的", "收到"} : null;
			}
			@Override public void dispatch(@NonNull CharSequence text, @NonNull ReplyCallback.Completion completion) {
				final boolean sent = sendTextViaQq(target.peerUid, target.chatType, text.toString());
				completion.onResult(sent, sent ? "qq_imsg_send_helper" : "qq_send_failed");
			}
		};
	}

	@Nullable
	private Registration nativeRemoteInputRegistration(Notification sourceNotification) {
		try {
			if (sourceNotification.actions == null) return null;
			for (Notification.Action action : sourceNotification.actions) {
				RemoteInput input = NotificationActions.findFreeFormRemoteInput(action);
				if (input == null || action.actionIntent == null) continue;
				final PendingIntent target = action.actionIntent;
				final String resultKey = input.getResultKey() == null ? REPLY_RESULT_KEY : input.getResultKey();
				final Bundle sourceExtras = input.getExtras() == null ? new Bundle() : new Bundle(input.getExtras());
				return new Registration() {
					final boolean quickReplies = ModuleSettings.readBoolean(adapterContext.preferences, ModuleSettings.KEY_QQ_QUICK_REPLY);
					@Override public String resultKey() { return resultKey; }
					@Override public CharSequence label() { return "回复"; }
					@Override public CharSequence[] choices() {
						return quickReplies ? new CharSequence[]{"好的", "收到"} : null;
					}
					@Override public void dispatch(@NonNull CharSequence text, @NonNull ReplyCallback.Completion completion) {
						try {
							Context context = adapterContext.appContext();
							if (context == null) context = NevoDecoratorService.getAppContext();
							if (context == null) {
								completion.onResult(false, "missing_context");
								return;
							}
							Intent inputData = new Intent()
									.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
									.setPackage(target.getCreatorPackage());
							Bundle results = new Bundle();
							results.putCharSequence(resultKey, text);
							RemoteInput.addResultsToIntent(new RemoteInput[]{
									new RemoteInput.Builder(resultKey).addExtras(sourceExtras).build()},
									inputData, results);
							target.send(context, 0, inputData, null, null);
							completion.onResult(true, "existing_remote_input_action");
						} catch (PendingIntent.CanceledException cancelled) {
							completion.onResult(false, "pending_intent_cancelled");
						} catch (RuntimeException failure) {
							completion.onResult(false, "runtime_" + failure.getClass().getSimpleName());
						}
					}
				};
			}
			return null;
		} catch (Throwable failure) {
			return null;
		}
	}

	private synchronized boolean sendTextViaQq(@NonNull String peerUid, int chatType, @NonNull String content) {
		try {
			Object helper = sSendHelper;
			Method sendText = sSendText;
			if (helper == null || sendText == null) {
				final ClassLoader loader = adapterContext.classLoader;
				final Class<?> qroute = Class.forName("com.tencent.mobileqq.qroute.QRoute", false, loader);
				final Method api = qroute.getMethod("api", Class.class);
				final Class<?> helperInterface = Class.forName("com.tencent.qqnt.aio.api.IMsgSendHelper", false, loader);
				helper = api.invoke(null, helperInterface);
				if (helper == null) {
					final Class<?> impl = Class.forName("com.tencent.qqnt.aio.api.impl.MsgSendHelperImpl", false, loader);
					helper = impl.getDeclaredConstructor().newInstance();
				}
				sendText = helperInterface.getMethod("sendText", String.class, int.class, String.class);
				sendText.setAccessible(true);
				sSendHelper = helper;
				sSendText = sendText;
			}
			sendText.invoke(helper, peerUid, chatType, content);
			Log.i(TAG, "qq_reply_sent chatType=" + chatType);
			return true;
		} catch (Throwable failure) {
			Throwable cause = failure.getCause() != null ? failure.getCause() : failure;
			Log.w(TAG, "qq_reply_send_failed type=" + cause.getClass().getSimpleName()
					+ (cause.getMessage() != null ? " msg=" + cause.getMessage() : ""));
			return false;
		}
	}
}
