package io.github.imnotify.adapter.qq;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

public class QQMessageMarksTest {
	@After public void tearDown() {
		QQMessageMarks.clearAll();
	}

	@Test public void c2cRecallTargetMatchesMessageIdentity() {
		final QQRecallPacketFilter.BlockedTarget target = new QQRecallPacketFilter.BlockedTarget(
				1, "u_other", 38L, 1172835169L, 1797858203L, "u_other", 72057595210763105L);
		QQMessageMarks.addRecallTargets(Collections.singletonList(target));
		final QQMessageMarks.MessageSnapshot match = new QQMessageMarks.MessageSnapshot(
				1, "u_other", "", "u_other", 7721742184983314015L, 38L, 1172835169L, 1797858203L);
		assertTrue(QQMessageMarks.matchesRecall(match));
		assertFalse(QQMessageMarks.matchesRecall(new QQMessageMarks.MessageSnapshot(
				1, "u_other", "", "u_other", 7721742184983314015L, 37L, 1172835169L, 1797858203L)));
		assertFalse(QQMessageMarks.matchesRecall(new QQMessageMarks.MessageSnapshot(
				1, "u_other", "", "u_other", 7721742184983314015L, 38L, 1172835168L, 1797858203L)));
		assertFalse(QQMessageMarks.matchesRecall(new QQMessageMarks.MessageSnapshot(
				1, "u_someone_else", "", "u_other", 7721742184983314015L, 38L, 1172835169L, 1797858203L)));
	}

	@Test public void recallListenerNotifiedOnNewTargets() {
		final AtomicInteger calls = new AtomicInteger();
		QQMessageMarks.setRecallListener(calls::incrementAndGet);
		final QQRecallPacketFilter.BlockedTarget target = new QQRecallPacketFilter.BlockedTarget(
				2, "123456", 99L, 0L, 0L, "u_other", 0L);
		QQMessageMarks.addRecallTargets(Collections.singletonList(target));
		assertEquals(1, calls.get());
		final QQMessageMarks.MessageSnapshot group = new QQMessageMarks.MessageSnapshot(
				2, "123456", "", "u_other", 0L, 99L, 0L, 0L);
		assertTrue(QQMessageMarks.matchesRecall(group));
	}

	@Test public void flashMarksTrackLocalMessageIdsOnly() {
		QQMessageMarks.markFlash(1001L);
		QQMessageMarks.markFlash(0L);
		assertTrue(QQMessageMarks.isFlash(1001L));
		assertFalse(QQMessageMarks.isFlash(0L));
		assertFalse(QQMessageMarks.isFlash(1002L));
	}

	@Test public void boundedRecallMarksDropOldestEntries() {
		final List<QQRecallPacketFilter.BlockedTarget> targets = new ArrayList<>();
		for (int i = 1; i <= 600; i++) {
			targets.add(new QQRecallPacketFilter.BlockedTarget(
					1, "u_other", i, i, i, "u_other", 0L));
		}
		QQMessageMarks.addRecallTargets(targets);
		assertEquals(512, QQMessageMarks.recallSnapshot().size());
		assertFalse(QQMessageMarks.matchesRecall(new QQMessageMarks.MessageSnapshot(
				1, "u_other", "", "u_other", 0L, 1L, 1L, 1L)));
		assertTrue(QQMessageMarks.matchesRecall(new QQMessageMarks.MessageSnapshot(
				1, "u_other", "", "u_other", 0L, 600L, 600L, 600L)));
	}
}
