package io.github.imnotify.adapter.qq;

import android.content.SharedPreferences;
import android.util.Log;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.oasisfeng.nevo.xposed.compat.XC_MethodHook;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import io.github.imnotify.core.config.ModuleSettings;
import io.github.imnotify.core.enhance.HookGuard;
import io.github.imnotify.core.enhance.PluginContext;

/**
 * Simplifies the QQ side drawer by filtering selected entries out of the menu list built in
 * QQSettingMeMenuPanelPartV3.onInitView(View) and refreshing the AsyncListDiffer adapter.
 * Verified on 9.2.70/13350: the panel's only ArrayList field is the item list, each item wraps a
 * QQSettingMeBizBean, and the panel's adapter field has a public setItems(List) method.
 */
final class SimplifySidebarHook {
	private static final String TAG = "ImNotify.QQ.Enhance";

	static final String[] ITEM_KEYS = {
			ModuleSettings.KEY_QQ_ENHANCE_SLIM_ALBUM,
			ModuleSettings.KEY_QQ_ENHANCE_SLIM_FAVORITE,
			ModuleSettings.KEY_QQ_ENHANCE_SLIM_DOCUMENT,
			ModuleSettings.KEY_QQ_ENHANCE_SLIM_WALLET,
			ModuleSettings.KEY_QQ_ENHANCE_SLIM_VIP_IDENTITY,
			ModuleSettings.KEY_QQ_ENHANCE_SLIM_DECORATION,
			ModuleSettings.KEY_QQ_ENHANCE_SLIM_VIP_CARD
	};

	static final String[] ITEM_IDS = {
			"d_album",
			"d_favorite",
			"d_document",
			"d_qqwallet",
			"d_vip_identity",
			"d_decoration",
			"d_vip_card"
	};

	private static final String FREE_TRAFFIC_ID = "d_vip_card";

	private SimplifySidebarHook() {}

	static void install(@NonNull PluginContext context, @NonNull String key) throws Throwable {
		QQEnhanceSupport.requireSupported(context, QQEnhanceProfile.ID_SLIM_SIDEBAR);
		final Class<?> panelClass = Class.forName(
				QQEnhanceProfile.TARGET_SETTING_ME_PANEL, false, context.classLoader());

		Method onInitView = null;
		for (Method method : panelClass.getDeclaredMethods()) {
			if (!QQEnhanceProfile.METHOD_ON_INIT_VIEW.equals(method.getName())) continue;
			if (method.getReturnType() != void.class) continue;
			final Class<?>[] params = method.getParameterTypes();
			if (params.length != 1 || params[0] != View.class) continue;
			if (onInitView != null) throw new IllegalStateException("ambiguous_on_init_view");
			onInitView = method;
		}
		if (onInitView == null) throw new NoSuchMethodException("QQSettingMe onInitView(View)");
		onInitView.setAccessible(true);

		Field listField = null;
		for (Field field : panelClass.getDeclaredFields()) {
			if (Modifier.isStatic(field.getModifiers())) continue;
			if (field.getType() != ArrayList.class) continue;
			if (listField != null) throw new IllegalStateException("ambiguous_sidebar_list_field");
			listField = field;
		}
		if (listField == null) throw new NoSuchFieldException("QQSettingMe item list field");
		listField.setAccessible(true);

		Field adapterField = null;
		Method setItems = null;
		for (Field field : panelClass.getDeclaredFields()) {
			if (Modifier.isStatic(field.getModifiers())) continue;
			final Method candidate = findSetItems(field.getType());
			if (candidate == null) continue;
			if (adapterField != null) throw new IllegalStateException("ambiguous_sidebar_adapter_field");
			adapterField = field;
			setItems = candidate;
		}
		if (adapterField == null || setItems == null) {
			throw new NoSuchFieldException("QQSettingMe adapter field");
		}
		adapterField.setAccessible(true);
		setItems.setAccessible(true);

		final Field list = listField;
		final Field adapter = adapterField;
		final Method refresh = setItems;
		final AtomicReference<Field> beanFieldRef = new AtomicReference<>();

		final XC_MethodHook hook = HookGuard.after(QQEnhanceProfile.ID_SLIM_SIDEBAR,
				"setting_me_filter", context.failures(), param -> {
					if (!ModuleSettings.readBoolean(context.preferences(), key)) return;
					final Set<String> selected = selectedIds(context.preferences());
					if (selected.isEmpty()) return;
					final Object panel = param.thisObject;
					if (panel == null) return;
					final Object rawList = list.get(panel);
					if (!(rawList instanceof ArrayList)) return;
					@SuppressWarnings("unchecked")
					final ArrayList<Object> items = (ArrayList<Object>) rawList;
					if (items.isEmpty()) return;
					final Object adapterInstance = adapter.get(panel);
					if (adapterInstance == null) return;

					Field beanField = beanFieldRef.get();
					if (beanField == null) {
						final Object first = items.get(0);
						if (first == null) return;
						beanField = resolveBeanField(first.getClass());
						beanFieldRef.compareAndSet(null, beanField);
						beanField = beanFieldRef.get();
					}
					final int removed = filterItems(items, beanField, selected);
					if (removed > 0) {
						refresh.invoke(adapterInstance, items);
						Log.i(TAG, "slim_sidebar removed=" + removed + " remaining=" + items.size());
					}
				});
		XposedBridge.hookMethod(onInitView, hook);
		Log.i(TAG, "installed id=" + QQEnhanceProfile.ID_SLIM_SIDEBAR
				+ " target=" + QQEnhanceProfile.TARGET_SETTING_ME_PANEL + "." + onInitView.getName());
	}

	@Nullable private static Method findSetItems(@NonNull Class<?> type) {
		try {
			final Method method = type.getMethod(
					QQEnhanceProfile.METHOD_SET_ITEMS, List.class);
			if (method.getReturnType() != void.class) return null;
			return method;
		} catch (NoSuchMethodException missing) {
			return null;
		}
	}

	private static Field resolveBeanField(@NonNull Class<?> itemClass) throws NoSuchFieldException {
		Field result = null;
		for (Field field : itemClass.getDeclaredFields()) {
			if (Modifier.isStatic(field.getModifiers())) continue;
			if (!field.getType().getName().equals(QQEnhanceProfile.TARGET_SETTING_ME_BEAN)) continue;
			if (result != null) throw new IllegalStateException("ambiguous_sidebar_item_bean");
			result = field;
		}
		if (result == null) throw new NoSuchFieldException("sidebar item bean field");
		result.setAccessible(true);
		return result;
	}

	@NonNull static Set<String> selectedIds(@Nullable SharedPreferences preferences) {
		final Set<String> selected = new LinkedHashSet<>();
		for (int i = 0; i < ITEM_KEYS.length; i++) {
			if (ModuleSettings.readBoolean(preferences, ITEM_KEYS[i])) selected.add(ITEM_IDS[i]);
		}
		return selected;
	}

	/**
	 * Removes entries whose QQSettingMeBizBean carries one of the selected ids and drops the
	 * divider that only separates the free-traffic card when that card is hidden. Returns the
	 * number of removed items.
	 */
	static int filterItems(@NonNull ArrayList<Object> items, @NonNull Field beanField,
			@NonNull Set<String> selectedIds) throws IllegalAccessException {
		if (items.isEmpty() || selectedIds.isEmpty()) return 0;
		Object freeTrafficDivider = null;
		if (selectedIds.contains(FREE_TRAFFIC_ID)) {
			for (int i = 1; i < items.size(); i++) {
				final Object previous = items.get(i - 1);
				final Object current = items.get(i);
				if (current == null) continue;
				final Object previousBean = beanField.get(previous);
				final Object currentBean = beanField.get(current);
				if (previousBean == null && currentBean != null
						&& beanMatches(currentBean, Collections.singleton(FREE_TRAFFIC_ID))) {
					freeTrafficDivider = previous;
					break;
				}
			}
		}
		int removed = 0;
		final java.util.Iterator<Object> iterator = items.iterator();
		while (iterator.hasNext()) {
			final Object item = iterator.next();
			if (item == null) continue;
			if (freeTrafficDivider != null && item == freeTrafficDivider) {
				iterator.remove();
				removed++;
				continue;
			}
			final Object bean = beanField.get(item);
			if (bean != null && beanMatches(bean, selectedIds)) {
				iterator.remove();
				removed++;
			}
		}
		return removed;
	}

	private static boolean beanMatches(@NonNull Object bean, @NonNull Set<String> ids)
			throws IllegalAccessException {
		for (Field field : bean.getClass().getDeclaredFields()) {
			if (Modifier.isStatic(field.getModifiers())) continue;
			if (field.getType() != String.class) continue;
			field.setAccessible(true);
			final Object value = field.get(bean);
			if (value instanceof String && ids.contains(value)) return true;
		}
		return false;
	}
}
