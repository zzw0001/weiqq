package io.github.imnotify.adapter.qq;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;

public class SimplifySidebarFilterTest {
	static final class Bean {
		private final String id;
		private final String label;

		Bean(String id, String label) {
			this.id = id;
			this.label = label;
		}
	}

	static final class Item {
		private final Bean bean;

		Item(Bean bean) {
			this.bean = bean;
		}
	}

	private static Field beanField() throws Exception {
		final Field field = Item.class.getDeclaredField("bean");
		field.setAccessible(true);
		return field;
	}

	@Test public void defaultSelectionTargetsAllSidebarOptions() {
		assertEquals(new HashSet<>(Arrays.asList(SimplifySidebarHook.ITEM_IDS)),
				SimplifySidebarHook.selectedIds(null));
	}

	@Test public void removesSelectedEntriesAndFreeTrafficDivider() throws Exception {
		final ArrayList<Object> items = new ArrayList<>();
		items.add(new Item(new Bean("d_album", "相册")));
		items.add(new Item(new Bean("d_favorite", "收藏")));
		items.add(new Item(null)); // free traffic card divider (no bean)
		items.add(new Item(new Bean("d_vip_card", "免流量")));
		items.add(new Item(new Bean("d_setting", "设置")));

		final Set<String> selected = new LinkedHashSet<>(Arrays.asList("d_album", "d_vip_card"));
		final int removed = SimplifySidebarHook.filterItems(items, beanField(), selected);

		assertEquals(3, removed);
		assertEquals(2, items.size());
		assertEquals("d_favorite", ((Item) items.get(0)).bean.id);
		assertEquals("d_setting", ((Item) items.get(1)).bean.id);
	}

	@Test public void keepsDividerWhenFreeTrafficCardStays() throws Exception {
		final ArrayList<Object> items = new ArrayList<>();
		items.add(new Item(new Bean("d_album", "相册")));
		items.add(new Item(null));
		items.add(new Item(new Bean("d_vip_card", "免流量")));

		final int removed = SimplifySidebarHook.filterItems(items, beanField(),
				Collections.singleton("d_album"));

		assertEquals(1, removed);
		assertEquals(2, items.size());
		assertEquals(null, ((Item) items.get(0)).bean);
		assertEquals("d_vip_card", ((Item) items.get(1)).bean.id);
	}
}
