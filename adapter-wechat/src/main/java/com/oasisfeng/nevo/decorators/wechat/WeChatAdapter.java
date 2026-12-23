package com.oasisfeng.nevo.decorators.wechat;

import android.content.Context;
import android.service.notification.StatusBarNotification;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Collections;

import io.github.imnotify.core.adapter.AdapterContext;
import io.github.imnotify.core.adapter.AdapterDescriptor;
import io.github.imnotify.core.adapter.ImAdapter;
import io.github.imnotify.core.adapter.VersionSupport;
import io.github.imnotify.core.media.ImagePreviewProvider;
import io.github.imnotify.core.notify.NotificationEnhancer;
import io.github.imnotify.core.reply.DirectReplyHandler;

/**
 * WeChat integration facade. All host-specific hook installation and profiles stay inside
 * this module; the application entry point only knows this ImAdapter contract.
 */
public final class WeChatAdapter implements ImAdapter {
	public static final String ADAPTER_ID = WeChatVersionSupport.ADAPTER_ID;
	private static final AdapterDescriptor DESCRIPTOR = new AdapterDescriptor(
			ADAPTER_ID, "微信", Collections.singleton(WeChatDecorator.WECHAT_PACKAGE), WeChatDecorator.WECHAT_PACKAGE);
	private final WeChatVersionSupport versionSupport = new WeChatVersionSupport();

	@Override @NonNull public AdapterDescriptor descriptor() {
		return DESCRIPTOR;
	}

	@Override @NonNull public VersionSupport versionSupport() {
		return versionSupport;
	}

	@Override public void install(@NonNull AdapterContext context) {
		WeChatHookInstaller.install(context);
	}

	@Override public void installSecondaryProcess(@NonNull AdapterContext context) {
		if (context.preferences == null
				|| !io.github.imnotify.core.config.ModuleSettings.readBoolean(
						context.preferences, io.github.imnotify.core.config.ModuleSettings.KEY_ENABLED)) return;
		WeChatEnhanceHooks.install(context, context.preferences);
	}

	@Override public void installSystemUiHooks(@NonNull AdapterContext context) {
		WeChatHookInstaller.installSystemUiHooks(context);
	}

	@Override @Nullable public NotificationEnhancer notificationEnhancer(@NonNull AdapterContext context) {
		return WeChatHookInstaller.enhancer();
	}

	@Override @Nullable public ImagePreviewProvider imagePreviewProvider(@NonNull AdapterContext context) {
		return new WeChatImagePreviewProvider(context);
	}

	@Override @Nullable public DirectReplyHandler directReplyHandler(@NonNull AdapterContext context) {
		return new WeChatDirectReplyHandler();
	}

	@Override public void onNotificationRemoved(@NonNull AdapterContext context,
			@NonNull StatusBarNotification removed, int reason) {
		try {
			Context app = context.appContext();
			if (app != null) WeChatRemovalRead.handleRemoved(app, removed, reason);
		} catch (Throwable failure) {
			com.oasisfeng.nevo.xposed.compat.XposedBridge.rethrowFrameworkError(failure);
		}
	}
}
