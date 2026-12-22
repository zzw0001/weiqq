package com.oasisfeng.nevo.decorators.wechat;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.Context;
import android.content.Intent;

import androidx.core.app.NotificationCompat.MessagingStyle;
import androidx.core.app.Person;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, manifest = Config.NONE)
public class QuickReplyTest {
    private static final CharSequence[] ORDINARY = {"好的", "收到"};
    private static final CharSequence[] CONFIRMATION = {"是的", "不是", "好的", "收到"};

    @Test public void recognizesConfirmationOnlyInTheLastSentence() {
        for (String text : List.of("这是最终版吗", "你看这是不是最终版？", "能不能今天发", "我改完了。这是最终版吗？")) {
            assertArrayEquals(text, CONFIRMATION, QuickReply.choices(message(text)));
        }
        for (String text : List.of("你知道几点到吗？", "喝茶还是喝咖啡？", "你到了？",
                "这是最终版吗？我再看下。", "我不知道是不是最终版", "[图片]", "[动画表情]", "", "？？？")) {
            assertArrayEquals(text, ORDINARY, QuickReply.choices(message(text)));
        }
        MessagingStyle.Message voice = message("[语音]\n这是最终版吗？");
        voice.getExtras().putBoolean(VoiceNotificationText.PLAIN, true);
        assertArrayEquals(ORDINARY, QuickReply.choices(voice));
    }

    @Test public void handlesBothQuestionMarkWidthsTheSameWay() {
        for (String mark : List.of("？", "?")) {
            assertArrayEquals(CONFIRMATION, QuickReply.choices(message("你看这是不是最终版" + mark)));
            assertArrayEquals(ORDINARY, QuickReply.choices(message("你知道几点到吗" + mark)));
            assertArrayEquals(ORDINARY, QuickReply.choices(message("你到了" + mark)));
            assertArrayEquals(ORDINARY, QuickReply.choices(message("这是最终版吗" + mark + "我再看下。")));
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
            assertArrayEquals(CONFIRMATION, input(first).getChoices());
            assertTrue(input(first).getAllowFreeFormInput());
            assertEquals(RemoteInput.EDIT_CHOICES_BEFORE_SENDING_DISABLED, input(first).getEditChoicesBeforeSending());
            assertEquals("native-key", input(first).getResultKey());

            Notification media = rawNotification(context, "[图片]", 200, 2);
            MessagingStyle mediaStyle = builder.buildConversation(conversation, 1, media, List.of(first));
            NotificationMessages.flatIntoExtras(mediaStyle, media.extras);
            assertEquals(2, mediaStyle.getMessages().size());
            assertArrayEquals(ORDINARY, input(media).getChoices());
            assertEquals(first.actions[0].actionIntent, media.actions[0].actionIntent);

            NotificationMessages.markRecall(media, 2);
            builder.buildConversation(conversation, 1, media, List.of(first));
            assertArrayEquals(CONFIRMATION, input(media).getChoices());

            long token = media.extras.getLong(WeChatNotificationRemoval.NOTIFICATION_ROUND_TOKEN);
            conversation.round.end(token);
            Notification failed = NotificationMessages.completeReplyUi(context, media, null);
            assertFalse(failed.extras.getBoolean(NotificationMessages.HIDE_SMART_REPLIES));
            Notification completed = NotificationMessages.completeReplyUi(context, media, "收到");
            assertTrue(completed.extras.getBoolean(NotificationMessages.HIDE_SMART_REPLIES));
            assertTrue(input(completed).getAllowFreeFormInput());
            assertEquals(media.actions[0].actionIntent, completed.actions[0].actionIntent);

            Notification next = rawNotification(context, "你知道几点到吗？", 300, 3);
            MessagingStyle nextStyle = builder.buildConversation(conversation, 1, next, List.of(first, completed));
            assertEquals(1, nextStyle.getMessages().size());
            assertArrayEquals(ORDINARY, input(next).getChoices());
            assertFalse(next.extras.getBoolean(NotificationMessages.HIDE_SMART_REPLIES));
        } finally {
            builder.close();
        }
    }

    @Test public void disabledQuickRepliesKeepManualReplyAndItsNormalCompletion() {
        Context context = RuntimeEnvironment.getApplication();
        MessagingBuilder builder = new MessagingBuilder(context, new MessagingBuilder.Controller() {}, false);
        try {
            Notification notification = rawNotification(context, "这是最终版吗？", 100, 1);
            builder.buildConversation(conversation(), 1, notification, List.of());
            assertNull(input(notification).getChoices());
            assertTrue(input(notification).getAllowFreeFormInput());
            Notification completed = NotificationMessages.completeReplyUi(context, notification, "收到");
            assertFalse(completed.extras.getBoolean(NotificationMessages.HIDE_SMART_REPLIES));
        } finally {
            builder.close();
        }
    }

    private static MessagingStyle.Message message(String text) {
        return new MessagingStyle.Message(text, 1, new Person.Builder().setName("Synthetic peer").build());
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
        Notification notification = new Notification.Builder(context, "quick-reply-test")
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
