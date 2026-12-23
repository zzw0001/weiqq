package io.github.imnotify.adapter.qq;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.lang.reflect.Method;

public class DisableCrashReportHookTest {
	public static class SingleEntry {
		public void report(String tag, Object payload) {}
		public static void staticEntry(String tag, Object payload) {}
		private void privateEntry(String tag, Object payload) {}
		public int returnsInt(String tag, Object payload) { return 0; }
		public void wrongFirstParam(int value, Object payload) {}
		public void wrongArity(String tag) {}
	}

	public static class AmbiguousEntries {
		public void first(String tag, Object payload) {}
		public void second(String tag, Object payload) {}
	}

	public static class NoEntry {
		public void onlyOne(String tag) {}
	}

	@Test public void selectsTheSinglePublicTwoArgVoidEntry() throws Exception {
		final Method method = DisableCrashReportHook.findCrashReportEntry(SingleEntry.class);
		assertEquals("report", method.getName());
		assertEquals(void.class, method.getReturnType());
		assertEquals(2, method.getParameterCount());
	}

	@Test public void rejectsAmbiguousEntries() {
		try {
			DisableCrashReportHook.findCrashReportEntry(AmbiguousEntries.class);
			fail("expected ambiguous entry failure");
		} catch (IllegalStateException expected) {
			assertEquals("ambiguous_crash_report_entry", expected.getMessage());
		} catch (NoSuchMethodException unexpected) {
			fail("unexpected: " + unexpected);
		}
	}

	@Test public void rejectsMissingEntry() {
		try {
			DisableCrashReportHook.findCrashReportEntry(NoEntry.class);
			fail("expected missing entry failure");
		} catch (NoSuchMethodException expected) {
			// Expected.
		}
	}
}
