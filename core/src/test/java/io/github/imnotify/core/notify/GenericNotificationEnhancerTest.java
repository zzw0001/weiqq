package io.github.imnotify.core.notify;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;

import androidx.core.app.NotificationCompat;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.Collections;

import io.github.imnotify.core.model.ConversationSnapshot;
import io.github.imnotify.core.model.NormalizedMessage;
import io.github.imnotify.core.model.Sender;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, manifest = Config.NONE)
public class GenericNotificationEnhancerTest {
	@Test public void preservesOriginalLargeContactAvatarInRebuiltNotification() {
		final Context context = RuntimeEnvironment.getApplication();
		final Bitmap avatar = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888);
		avatar.eraseColor(Color.RED);
		final Notification original = new NotificationCompat.Builder(context, "chat")
				.setSmallIcon(android.R.drawable.sym_action_chat)
				.setLargeIcon(avatar)
				.setContentTitle("Alice")
				.setContentText("你好")
				.build();
		final ConversationExtractor extractor = request -> new ConversationSnapshot(
				"qq", "qq|1|peer", "Alice", false, Sender.self("我"),
				Collections.singletonList(new NormalizedMessage("qq|1|peer", "m1",
						new Sender("peer", "Alice", false), "你好", 1000L,
						NormalizedMessage.Kind.TEXT, null, true, false)),
				null, null, false);
		final GenericNotificationEnhancer enhancer = new GenericNotificationEnhancer(
				"qq", extractor, null, null, null, null);
		final EnhancementResult result = enhancer.enhance(new EnhancementRequest(context,
				context.getSystemService(NotificationManager.class), null, 7, original, null));

		assertEquals(EnhancementResult.Kind.REPLACE, result.kind);
		assertNotNull(result.notification);
		assertNotNull(result.notification.getLargeIcon());
		final NotificationCompat.MessagingStyle style =
				NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(result.notification);
		assertNotNull(style);
		assertEquals(1, style.getMessages().size());
		assertNotNull(style.getMessages().get(0).getPerson());
		assertNull(result.notification.extras.getCharSequence(Notification.EXTRA_TEXT));
	}

	@Test public void prefersAdapterProvidedAvatarOverOriginalLargeIcon() {
		final Context context = RuntimeEnvironment.getApplication();
		final Bitmap placeholder = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888);
		placeholder.eraseColor(Color.GRAY);
		final Bitmap realAvatar = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888);
		realAvatar.eraseColor(Color.GREEN);
		final Notification original = new NotificationCompat.Builder(context, "chat")
				.setSmallIcon(android.R.drawable.sym_action_chat)
				.setLargeIcon(placeholder)
				.setContentTitle("Alice")
				.setContentText("你好")
				.build();
		final ConversationExtractor extractor = request -> new ConversationSnapshot(
				"qq", "qq|1|peer", "Alice", false, Sender.self("我"),
				Collections.singletonList(new NormalizedMessage("qq|1|peer", "m1",
						new Sender("peer", "Alice", false), "你好", 1000L,
						NormalizedMessage.Kind.TEXT, null, true, false)),
				null, null, false);
		final boolean[] providerCalled = {false};
		final ConversationAvatarProvider avatarProvider = (ctx, snapshot) -> {
			providerCalled[0] = true;
			return realAvatar;
		};
		final GenericNotificationEnhancer enhancer = new GenericNotificationEnhancer(
				"qq", extractor, null, null, null, null, avatarProvider);
		final EnhancementResult result = enhancer.enhance(new EnhancementRequest(context,
				context.getSystemService(NotificationManager.class), null, 8, original, null));

		assertEquals(EnhancementResult.Kind.REPLACE, result.kind);
		assertEquals(true, providerCalled[0]);
		assertNotNull(result.notification);
		assertNotNull(result.notification.getLargeIcon());
	}

	@Test public void usesAdapterProvidedSelfAvatarForMessagingStyleUser() {
		final Context context = RuntimeEnvironment.getApplication();
		final Bitmap selfAvatar = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888);
		selfAvatar.eraseColor(Color.BLUE);
		final Notification original = new NotificationCompat.Builder(context, "chat")
				.setSmallIcon(android.R.drawable.sym_action_chat)
				.setContentTitle("Alice")
				.setContentText("你好")
				.build();
		final ConversationExtractor extractor = request -> new ConversationSnapshot(
				"qq", "qq|1|peer", "Alice", false, Sender.self("我"),
				Collections.singletonList(new NormalizedMessage("qq|1|peer", "m1",
						new Sender("peer", "Alice", false), "你好", 1000L,
						NormalizedMessage.Kind.TEXT, null, true, false)),
				null, null, false);
		final ConversationAvatarProvider avatarProvider = new ConversationAvatarProvider() {
			@Override public Bitmap loadAvatar(Context context, ConversationSnapshot snapshot) { return null; }
			@Override public Bitmap loadSelfAvatar(Context context) { return selfAvatar; }
		};
		final GenericNotificationEnhancer enhancer = new GenericNotificationEnhancer(
				"qq", extractor, null, null, null, null, avatarProvider);
		final EnhancementResult result = enhancer.enhance(new EnhancementRequest(context,
				context.getSystemService(NotificationManager.class), null, 9, original, null));

		assertEquals(EnhancementResult.Kind.REPLACE, result.kind);
		assertNotNull(result.notification);
		final NotificationCompat.MessagingStyle style =
				NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(result.notification);
		assertNotNull(style);
		assertNotNull(style.getUser());
		assertNotNull(style.getUser().getIcon());
	}

	@Test public void preservesHostIntentsAndShortcutForMiniWindowSupport() {
		final Context context = RuntimeEnvironment.getApplication();
		final android.app.PendingIntent contentIntent = android.app.PendingIntent.getActivity(
				context, 17, new android.content.Intent(android.content.Intent.ACTION_MAIN)
						.setClassName("com.tencent.mobileqq",
								"com.tencent.mobileqq.activity.SplashActivity"),
				android.app.PendingIntent.FLAG_UPDATE_CURRENT
						| android.app.PendingIntent.FLAG_IMMUTABLE);
		final android.app.PendingIntent deleteIntent = android.app.PendingIntent.getBroadcast(
				context, 23, new android.content.Intent("com.tencent.mobileqq.REMOVE")
						.setPackage("com.tencent.mobileqq"),
				android.app.PendingIntent.FLAG_UPDATE_CURRENT
						| android.app.PendingIntent.FLAG_IMMUTABLE);
		final android.app.PendingIntent fullScreenIntent = android.app.PendingIntent.getActivity(
				context, 31, new android.content.Intent(android.content.Intent.ACTION_MAIN)
						.setClassName("com.tencent.mobileqq",
								"com.tencent.mobileqq.activity.SplashActivity"),
				android.app.PendingIntent.FLAG_UPDATE_CURRENT
						| android.app.PendingIntent.FLAG_IMMUTABLE);
		final Notification original = new Notification.Builder(context, "chat")
				.setSmallIcon(android.R.drawable.sym_action_chat)
				.setContentTitle("Alice")
				.setContentText("你好")
				.setContentIntent(contentIntent)
				.setDeleteIntent(deleteIntent)
				.setFullScreenIntent(fullScreenIntent, false)
				.setShortcutId("qq-conversation-1")
				.setTimeoutAfter(72L * 60L * 60L * 1000L)
				.build();
		final ConversationExtractor extractor = request -> new ConversationSnapshot(
				"qq", "qq|1|peer", "Alice", false, Sender.self("我"),
				Collections.singletonList(new NormalizedMessage("qq|1|peer", "m1",
						new Sender("peer", "Alice", false), "你好", 1000L,
						NormalizedMessage.Kind.TEXT, null, true, false)),
				null, null, false);
		final GenericNotificationEnhancer enhancer = new GenericNotificationEnhancer(
				"qq", extractor, null, null, null, null);
		final EnhancementResult result = enhancer.enhance(new EnhancementRequest(context,
				context.getSystemService(NotificationManager.class), null, 10, original, null));

		assertEquals(EnhancementResult.Kind.REPLACE, result.kind);
		final Notification rebuilt = result.notification;
		assertNotNull(rebuilt);
		// Same PendingIntent instances: creator package, request codes and flags untouched.
		assertEquals(contentIntent, rebuilt.contentIntent);
		assertEquals(deleteIntent, rebuilt.deleteIntent);
		assertEquals(fullScreenIntent, rebuilt.fullScreenIntent);
		assertEquals("chat", rebuilt.getChannelId());
		assertEquals("qq-conversation-1", rebuilt.getShortcutId());
		assertEquals(72L * 60L * 60L * 1000L, rebuilt.getTimeoutAfter());
		assertNull(rebuilt.contentView);
		assertNull(rebuilt.bigContentView);
		assertNull(rebuilt.headsUpContentView);
		final NotificationCompat.MessagingStyle style =
				NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(rebuilt);
		assertNotNull(style);
		assertNotNull(style.getUser());
		assertNotNull(style.getMessages().get(0).getPerson());
	}
}
