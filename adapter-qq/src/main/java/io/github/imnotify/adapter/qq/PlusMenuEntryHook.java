package io.github.imnotify.adapter.qq;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.util.Log;
import android.widget.PopupWindow;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.oasisfeng.nevo.xposed.compat.XC_MethodHook;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import io.github.imnotify.core.config.ModuleSettings;
import io.github.imnotify.core.enhance.HookGuard;
import io.github.imnotify.core.enhance.PluginContext;

/**
 * Adds a "WQ" entry to the QQ conversation "+" popup menu. Verified on 9.2.70/13350:
 * PopupMenuDialog.conversationPlusBuild(Activity, List, OnClickActionListener, OnDismissListener)
 * builds the recent-page plus menu; MenuItem(int, String, String, int) is its row model.
 * The hook appends one item before the menu is built and wraps the passed click listener so only
 * the WQ row is intercepted (opens the module app) while every original row still dispatches to
 * the host listener unchanged.
 */
final class PlusMenuEntryHook {
	private static final String TAG = "ImNotify.QQ.Enhance";
	private static final String MODULE_PACKAGE = "io.github.imnotify";
	private static final int MENU_ITEM_ID = 0x57510001;
	private static final String MENU_TITLE = "WQ";

	private PlusMenuEntryHook() {}

	static void install(@NonNull PluginContext context, @NonNull String key) throws Throwable {
		QQEnhanceSupport.requireSupported(context, QQEnhanceProfile.ID_PLUS_MENU);
		final ClassLoader loader = context.classLoader();
		final Class<?> dialogClass = Class.forName(
				QQEnhanceProfile.TARGET_POPUP_MENU_DIALOG, false, loader);
		final Class<?> itemClass = Class.forName(
				QQEnhanceProfile.TARGET_POPUP_MENU_ITEM, false, loader);
		final Class<?> clickListenerClass = Class.forName(
				QQEnhanceProfile.TARGET_POPUP_MENU_CLICK_LISTENER, false, loader);
		final Class<?> dismissListenerClass = Class.forName(
				QQEnhanceProfile.TARGET_POPUP_MENU_DISMISS_LISTENER, false, loader);
		if (!clickListenerClass.isInterface() || !dismissListenerClass.isInterface()) {
			throw new IllegalStateException("popup_menu_listener_not_interface");
		}
		if (!PopupWindow.class.isAssignableFrom(dialogClass)) {
			throw new IllegalStateException("popup_menu_dialog_not_popupwindow");
		}
		final Method onClickAction = clickListenerClass.getMethod(
				QQEnhanceProfile.METHOD_POPUP_MENU_ON_CLICK_ACTION, itemClass);
		if (onClickAction.getReturnType() != void.class) {
			throw new NoSuchMethodException("OnClickActionListener.onClickAction");
		}
		final Method build = dialogClass.getMethod(
				QQEnhanceProfile.METHOD_CONVERSATION_PLUS_BUILD,
				Activity.class, List.class, clickListenerClass, dismissListenerClass);
		if (!Modifier.isStatic(build.getModifiers()) || build.getReturnType() != dialogClass) {
			throw new NoSuchMethodException("PopupMenuDialog.conversationPlusBuild");
		}
		final Constructor<?> itemConstructor = itemClass.getConstructor(
				int.class, String.class, String.class, int.class);
		if (!Modifier.isPublic(itemConstructor.getModifiers())) {
			throw new NoSuchMethodException("PopupMenuDialog.MenuItem(int,String,String,int)");
		}
		build.setAccessible(true);
		onClickAction.setAccessible(true);

		final Context appContext = context.appContext();
		if (appContext == null) throw new IllegalStateException("app_context_missing");
		final Method onClick = onClickAction;
		XposedBridge.hookMethod(build, HookGuard.before(
				QQEnhanceProfile.ID_PLUS_MENU, "conversation_plus_build",
				context.failures(), param -> {
					if (!ModuleSettings.readBoolean(context.preferences(), key)) return;
					if (param.args.length < 4) return;
					final Object original = param.args[1];
					if (!(original instanceof List)) return;
					final List<Object> items = new ArrayList<>();
					for (Object entry : (List<?>) original) items.add(entry);
					final Object extraItem = itemConstructor.newInstance(MENU_ITEM_ID, MENU_TITLE,
							MENU_TITLE, android.R.drawable.ic_menu_manage);
					items.add(extraItem);
					param.args[1] = items;
					final Object originalListener = param.args[2];
					param.args[2] = Proxy.newProxyInstance(loader,
							new Class<?>[]{clickListenerClass},
							(proxy, method, args) -> {
								if (QQEnhanceProfile.METHOD_POPUP_MENU_ON_CLICK_ACTION
										.equals(method.getName()) && args != null
										&& args.length == 1 && args[0] == extraItem) {
									openModule(context, appContext);
									return null;
								}
								if (method.getDeclaringClass() == Object.class) {
									switch (method.getName()) {
										case "toString": return "ImNotifyPlusMenuListener";
										case "hashCode": return System.identityHashCode(proxy);
										case "equals": return proxy == args[0];
										default: return null;
									}
								}
								if (originalListener != null) {
									try {
										return onClick.invoke(originalListener, args);
									} catch (InvocationTargetException failure) {
										throw failure.getCause() != null
												? failure.getCause() : failure;
									}
								}
								return null;
							});
				}));
		Log.i(TAG, "installed id=" + QQEnhanceProfile.ID_PLUS_MENU
				+ " target=" + QQEnhanceProfile.TARGET_POPUP_MENU_DIALOG
				+ "." + QQEnhanceProfile.METHOD_CONVERSATION_PLUS_BUILD);
	}

	private static void openModule(@NonNull PluginContext context, @Nullable Context hostContext) {
		try {
			final Context app = hostContext != null ? hostContext : context.appContext();
			if (app == null) return;
			final Intent launch = app.getPackageManager().getLaunchIntentForPackage(MODULE_PACKAGE);
			if (launch == null) {
				Log.w(TAG, "plus_menu_open_failed reason=module_not_installed");
				return;
			}
			launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
			app.startActivity(launch);
		} catch (Throwable failure) {
			Log.w(TAG, "plus_menu_open_failed type=" + failure.getClass().getSimpleName());
		}
	}
}
