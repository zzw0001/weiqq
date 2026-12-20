package io.github.imnotify.adapter.qq;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.oasisfeng.nevo.sdk.NevoDecoratorService;

import io.github.imnotify.core.adapter.AdapterContext;
import io.github.imnotify.core.config.ModuleSettings;
import io.github.imnotify.core.model.ConversationSnapshot;
import io.github.imnotify.core.model.NormalizedMessage;
import io.github.imnotify.core.model.ReplyCallback;
import io.github.imnotify.core.reply.DirectReplyHandler;
import io.github.imnotify.core.reply.NotificationActions;

/**
 * QQ direct reply baseline: only reuses a free-form RemoteInput action that QQ itself put
 * on the notification. If QQ does not provide one, no reply action is offered.
 *
 * TODO(QQ): a validated QQ-specific native/synthetic reply route may be added only after
 * QQVersionRegistry has an exact profile and QQReplyRoute has been confirmed on device.
 */
final class QQDirectReplyHandler implements DirectReplyHandler {
	private final AdapterContext adapterContext;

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
			if (sourceNotification.actions == null) return null;
			for (Notification.Action action : sourceNotification.actions) {
				RemoteInput input = NotificationActions.findFreeFormRemoteInput(action);
				if (input == null || action.actionIntent == null) continue;
				final PendingIntent target = action.actionIntent;
				final String resultKey = input.getResultKey() == null ? "imnotify_reply" : input.getResultKey();
				final Bundle sourceExtras = input.getExtras() == null ? new Bundle() : new Bundle(input.getExtras());
				return new Registration() {
					final boolean quickReplies = ModuleSettings.readBoolean(adapterContext.preferences, ModuleSettings.KEY_QQ_QUICK_REPLY);
					@Override public String resultKey() { return resultKey; }
					@Override public CharSequence label() { return "回复"; }
					@Override public CharSequence[] choices() {
						// Quick reply only augments an already existing QQ RemoteInput; it never creates a reply route.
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
}
