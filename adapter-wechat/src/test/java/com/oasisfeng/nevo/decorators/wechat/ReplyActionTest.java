package com.oasisfeng.nevo.decorators.wechat;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.Context;
import android.content.Intent;

import androidx.core.app.NotificationCompat.MessagingStyle;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, manifest = Config.NONE)
public class ReplyActionTest {
    @Test public void replyActionNeverInjectsQuickReplyChoices() {
        Context context = RuntimeEnvironment.getApplication();
        MessagingBuilder builder = new MessagingBuilder(context, new MessagingBuilder.Controller() {});
        try {
            Notification notification = rawNotification(context, "这是最终版吗？", 100, 1);
            builder.buildConversation(conversation(), 1, notification, List.of());
            RemoteInput input = input(notification);
            assertNull(input.getChoices());
            assertTrue(input.getAllowFreeFormInput());
            assertEquals("native-key", input.getResultKey());
        } finally {
            builder.close();
        }
    }

    @Test public void sameReplyActionUsesTheLatestMessageAndFollowsExistingRoundCompletion() {
        Context context = RuntimeEnvironment.getApplication();
        MessagingBuilder builder = new MessagingBuilder(context, new MessagingBuilder.Controller() {});
        ConversationManager.Conversation conversation = conversation();
        try {
            Notification first = rawNotification(context, "这是最终版吗？", 100, 1);
            MessagingStyle firstStyle = builder.buildConversation(conversation, 1, first, List.of());
            NotificationMessages.flatIntoExtras(firstStyle, first.extras);
            assertNull(input(first).getChoices());
            assertTrue(input(first).getAllowFreeFormInput());

            Notification media = rawNotification(context, "[图片]", 200, 2);
            MessagingStyle mediaStyle = builder.buildConversation(conversation, 1, media, List.of(first));
            NotificationMessages.flatIntoExtras(mediaStyle, media.extras);
            assertEquals(2, mediaStyle.getMessages().size());
            assertNull(input(media).getChoices());
            assertEquals(first.actions[0].actionIntent, media.actions[0].actionIntent);

            NotificationMessages.markRecall(media, 2);
            builder.buildConversation(conversation, 1, media, List.of(first));
            assertNull(input(media).getChoices());

            long token = media.extras.getLong(WeChatNotificationRemoval.NOTIFICATION_ROUND_TOKEN);
            conversation.round.end(token);
            Notification completed = NotificationMessages.completeReplyUi(context, media, "收到");
            assertFalse(completed.extras.getBoolean(NotificationMessages.HIDE_SMART_REPLIES));
            assertTrue(input(completed).getAllowFreeFormInput());
            assertEquals(media.actions[0].actionIntent, completed.actions[0].actionIntent);

            Notification next = rawNotification(context, "你知道几点到吗？", 300, 3);
            MessagingStyle nextStyle = builder.buildConversation(conversation, 1, next, List.of(first, completed));
            assertEquals(1, nextStyle.getMessages().size());
            assertNull(input(next).getChoices());
        } finally {
            builder.close();
        }
    }

    private static ConversationManager.Conversation conversation() {
        ConversationManager.Conversation conversation = new ConversationManager.Conversation(1);
        conversation.title = "Synthetic peer";
        conversation.setType(ConversationManager.Conversation.TYPE_DIRECT_MESSAGE);
        return conversation;
    }

    private static Notification rawNotification(Context context, String text, long when, long serverId) {
        PendingIntent target = PendingIntent.getBroadcast(context, 1,
                new Intent("test.REPLY").setPackage(context.getPackageName()), PendingIntent.FLAG_IMMUTABLE);
        Notification notification = new Notification.Builder(context, "reply-action-test")
                .setWhen(when).setContentTitle("Synthetic peer").setContentText(text).setTicker("Synthetic peer: " + text)
                .addAction(new Notification.Action.Builder(null, "Reply", target)
                        .addRemoteInput(new RemoteInput.Builder("native-key").build()).build()).build();
        notification.extras.putLong(NotificationMessages.SERVER_ID, serverId);
        return notification;
    }

    private static RemoteInput input(Notification notification) {
        return notification.actions[0].getRemoteInputs()[0];
    }
}
