package com.oasisfeng.nevo.decorators.wechat;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.oasisfeng.nevo.sdk.NevoDecoratorService;

import io.github.imnotify.core.model.ConversationSnapshot;
import io.github.imnotify.core.model.NormalizedMessage;
import io.github.imnotify.core.model.ReplyCallback;
import io.github.imnotify.core.reply.DirectReplyHandler;
import io.github.imnotify.core.reply.NotificationActions;

/**
 * Adapter-side direct reply route for the normalized model. It extracts WeChat's native
 * reply PendingIntent (CarExtender or an existing RemoteInput action) and dispatches the
 * filled RemoteInput result without inventing any host component.
 */
final class WeChatDirectReplyHandler implements DirectReplyHandler {
	@Override public boolean isAvailable(@NonNull NormalizedMessage message) {
		return true; // Actual availability is decided per notification in prepare().
	}

	@Override @Nullable
	public Registration prepare(@NonNull ConversationSnapshot conversation, @NonNull NormalizedMessage latest,
			@NonNull Notification sourceNotification) {
		try {
			PendingIntent target = null;
			RemoteInput source = null;
			Notification.CarExtender.UnreadConversation car = null;
			try { car = new Notification.CarExtender(sourceNotification).getUnreadConversation(); }
			catch (RuntimeException ignored) {}
			if (car != null) {
				target = car.getReplyPendingIntent();
				source = car.getRemoteInput();
				if (source == null && target != null && conversation != null) {
					// WeChat may omit the RemoteInput descriptor; the default result key is verified upstream.
				}
			}
			if (target == null) {
				if (sourceNotification.actions != null) {
					for (Notification.Action action : sourceNotification.actions) {
						RemoteInput input = NotificationActions.findFreeFormRemoteInput(action);
						if (input != null && action.actionIntent != null) {
							target = action.actionIntent;
							source = input;
							break;
						}
					}
				}
			}
			if (target == null) return null;
			final PendingIntent replyTarget = target;
			final String resultKey = source != null && source.getResultKey() != null
					? source.getResultKey() : WeChatReplyProfile.RESULT_KEY;
			final Bundle inputExtras = source != null && source.getExtras() != null ? new Bundle(source.getExtras()) : null;
			final CharSequence[] choices = new CharSequence[]{"好的", "收到"};
			return new Registration() {
				@Override public String resultKey() { return resultKey; }
				@Override public CharSequence label() { return "回复"; }
				@Override public CharSequence[] choices() { return choices; }
				@Override public void dispatch(@NonNull CharSequence text, @NonNull ReplyCallback.Completion completion) {
					try {
						Context context = NevoDecoratorService.getAppContext();
						if (context == null) {
							completion.onResult(false, "missing_context");
							return;
						}
						Intent inputData = new Intent()
								.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
								.setPackage(replyTarget.getCreatorPackage());
						Bundle results = new Bundle();
						results.putCharSequence(resultKey, text);
						RemoteInput.addResultsToIntent(
								new RemoteInput[]{new RemoteInput.Builder(resultKey).addExtras(
										inputExtras == null ? new Bundle() : inputExtras).build()},
								inputData, results);
						replyTarget.send(context, 0, inputData, null, null);
						completion.onResult(true, "native_pending_intent");
					} catch (PendingIntent.CanceledException cancelled) {
						completion.onResult(false, "pending_intent_cancelled");
					} catch (RuntimeException failure) {
						completion.onResult(false, "runtime_" + failure.getClass().getSimpleName());
					}
				}
			};
		} catch (Throwable failure) {
			return null;
		}
	}
}
