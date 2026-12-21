package io.github.imnotify.core.enhance;

import android.content.Context;

import com.oasisfeng.nevo.xposed.compat.XC_MethodHook;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, manifest = Config.NONE)
public class HookFailureStoreTest {
	@Test public void recordsOnlyMetadataAndCoalescesIdenticalFailures() {
		final Context context = RuntimeEnvironment.getApplication();
		final HookFailureStore store = HookFailureStore.forContext(context);
		store.clear();

		recordThrowing(store, "secret chat text /data/user/0/qq");
		recordThrowing(store, "different secret");
		store.record("hide_qq_show", "conversation_title_show", new NoSuchMethodException());

		final List<HookFailure> records = store.read();
		assertEquals(2, records.size());
		final HookFailure coalesced = records.get(0);
		assertEquals("slim_sidebar", coalesced.pluginId);
		assertEquals("setting_me_filter", coalesced.hook);
		assertEquals("java.lang.IllegalStateException", coalesced.errorType);
		assertEquals(2, coalesced.count);
		assertFalse(coalesced.frame.contains("/data/"));
		assertFalse(coalesced.toString().contains("secret"));

		// Persisted records survive a new store instance over the same private preferences.
		final HookFailureStore reopened = HookFailureStore.forContext(context);
		assertEquals(2, reopened.read().size());
		reopened.clear();
		assertTrue(reopened.read().isEmpty());
	}

	private static void recordThrowing(HookFailureStore store, String message) {
		store.record("slim_sidebar", "setting_me_filter", new IllegalStateException(message));
	}

	@Test public void recordSanitizedCoalescesIdenticalMetadataAndStripsSeparators() {
		final HookFailureStore store = new HookFailureStore(null);
		store.recordSanitized("p", "h", "java.lang.RuntimeException", "frame\tline");
		store.recordSanitized("p", "h", "java.lang.RuntimeException", "frame line");
		final List<HookFailure> records = store.read();
		assertEquals(1, records.size());
		assertEquals(2, records.get(0).count);
		assertEquals("frame line", records.get(0).frame);
		assertEquals("java.lang.RuntimeException", records.get(0).errorType);
	}

	@Test public void boundsHistoryInMemoryWhenNoContextIsAvailable() {
		final HookFailureStore store = new HookFailureStore(null);
		for (int i = 0; i < HookFailureStore.MAX_RECORDS + 12; i++) {
			store.record("plugin_" + i, "hook", new RuntimeException());
		}
		final List<HookFailure> records = store.read();
		assertEquals(HookFailureStore.MAX_RECORDS, records.size());
		assertEquals("plugin_12", records.get(0).pluginId);
		assertEquals("plugin_41", records.get(records.size() - 1).pluginId);
	}

	@Test public void hookGuardIsolatesExceptionsAndStillRunsNativePath() {
		final HookFailureStore store = new HookFailureStore(null);
		final AtomicBoolean beforeRan = new AtomicBoolean();
		final XC_MethodHook hook = HookGuard.before("p", "h", store, param -> {
			beforeRan.set(true);
			throw new IllegalStateException("boom");
		});
		final XC_MethodHook.MethodHookParam param = new XC_MethodHook.MethodHookParam();
		param.args = new Object[0];
		callBefore(hook, param);
		assertTrue(beforeRan.get());
		assertFalse(param.hasThrowable());
		assertEquals(1, store.read().size());
		assertEquals("p", store.read().get(0).pluginId);
	}

	private static void callBefore(XC_MethodHook hook, XC_MethodHook.MethodHookParam param) {
		try {
			final java.lang.reflect.Method method = XC_MethodHook.class
					.getDeclaredMethod("beforeHookedMethod", XC_MethodHook.MethodHookParam.class);
			method.setAccessible(true);
			method.invoke(hook, param);
		} catch (java.lang.reflect.InvocationTargetException failure) {
			throw new AssertionError("hook guard leaked exception", failure.getCause());
		} catch (ReflectiveOperationException failure) {
			throw new AssertionError(failure);
		}
	}
}
