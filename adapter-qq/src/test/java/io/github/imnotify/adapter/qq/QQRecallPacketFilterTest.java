package io.github.imnotify.adapter.qq;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

public class QQRecallPacketFilterTest {
	private static final String SELF = "u_self";

	@Test public void c2cRecallFromOtherIsDropped() {
		final byte[] push = msgPush(c2cRecall("u_other"));
		final QQRecallPacketFilter.Result result =
				QQRecallPacketFilter.filter(QQRecallPacketFilter.CMD_MSG_PUSH, push, SELF);
		assertTrue(result.drop);
		assertEquals(1, result.blocked);
	}

	@Test public void c2cRecallFromSelfIsKept() {
		final byte[] push = msgPush(c2cRecall(SELF));
		final QQRecallPacketFilter.Result result =
				QQRecallPacketFilter.filter(QQRecallPacketFilter.CMD_MSG_PUSH, push, SELF);
		assertFalse(result.drop);
		assertEquals(null, result.replacement);
		assertEquals(0, result.blocked);
	}

	@Test public void normalMessagePushIsKept() {
		final byte[] message = concat(
				fieldBytes(2, concat(fieldVarint(1, 1), fieldVarint(2, 0))),
				fieldBytes(3, fieldBytes(2, new byte[]{1, 2, 3})));
		final byte[] push = fieldBytes(1, message);
		final QQRecallPacketFilter.Result result =
				QQRecallPacketFilter.filter(QQRecallPacketFilter.CMD_MSG_PUSH, push, SELF);
		assertFalse(result.drop);
		assertEquals(null, result.replacement);
	}

	@Test public void groupRecallFromOtherIsDroppedAndSelfIsKept() {
		final byte[] other = fieldBytes(1, groupRecallMessage("u_other"));
		final QQRecallPacketFilter.Result blocked =
				QQRecallPacketFilter.filter(QQRecallPacketFilter.CMD_MSG_PUSH, other, SELF);
		assertTrue(blocked.drop);
		assertEquals(1, blocked.blocked);

		final byte[] self = fieldBytes(1, groupRecallMessage(SELF));
		final QQRecallPacketFilter.Result allowed =
				QQRecallPacketFilter.filter(QQRecallPacketFilter.CMD_MSG_PUSH, self, SELF);
		assertFalse(allowed.drop);
		assertEquals(null, allowed.replacement);
	}

	@Test public void infoSyncPushHasOnlyBlockedRecallRemoved() {
		final byte[] body = concat(
				fieldString(2, "123456"),
				fieldBytes(8, groupRecallMessage("u_other")));
		final byte[] sync = fieldBytes(4, body);
		final byte[] infoSync = concat(fieldVarint(1, 0), fieldBytes(8, sync));
		final QQRecallPacketFilter.Result result = QQRecallPacketFilter.filter(
				QQRecallPacketFilter.CMD_INFO_SYNC_PUSH, infoSync, SELF);
		assertFalse(result.drop);
		assertEquals(1, result.blocked);
		assertNotSame(infoSync, result.replacement);
		// Filtering the rewritten packet again is a no-op (no remaining recall).
		final QQRecallPacketFilter.Result again = QQRecallPacketFilter.filter(
				QQRecallPacketFilter.CMD_INFO_SYNC_PUSH, result.replacement, SELF);
		assertEquals(0, again.blocked);
		assertEquals(null, again.replacement);

		final byte[] selfSync = fieldBytes(8, fieldBytes(4, concat(
				fieldString(2, "123456"),
				fieldBytes(8, groupRecallMessage(SELF)))));
		final QQRecallPacketFilter.Result selfResult = QQRecallPacketFilter.filter(
				QQRecallPacketFilter.CMD_INFO_SYNC_PUSH, selfSync, SELF);
		assertEquals(0, selfResult.blocked);
		assertEquals(null, selfResult.replacement);
	}

	@Test public void malformedOrUnknownPacketsFailOpen() {
		final byte[] garbage = new byte[]{(byte) 0xff, (byte) 0xff, 0x00, 0x01};
		final QQRecallPacketFilter.Result result =
				QQRecallPacketFilter.filter(QQRecallPacketFilter.CMD_MSG_PUSH, garbage, SELF);
		assertFalse(result.drop);
		assertEquals(null, result.replacement);
		final QQRecallPacketFilter.Result unknown =
				QQRecallPacketFilter.filter("other.cmd", garbage, SELF);
		assertFalse(unknown.drop);
	}

	@Test public void c2cRecallEchoSubtypeAndTargetsAreParsed() {
		final byte[] push = fieldBytes(1, recallMessage(528, 139, c2cRecall("u_other")));
		final QQRecallPacketFilter.Result result =
				QQRecallPacketFilter.filter(QQRecallPacketFilter.CMD_MSG_PUSH, push, SELF);
		assertTrue(result.drop);
		assertEquals(1, result.targets.size());
		final QQRecallPacketFilter.BlockedTarget target = result.targets.get(0);
		assertEquals(1, target.chatType);
		assertEquals("u_other", target.peerUid);
		assertEquals("u_other", target.senderUid);
		assertEquals(42L, target.msgSeq);
		assertEquals(0L, target.msgRandom);
		final byte[] selfPush = fieldBytes(1, recallMessage(528, 139, c2cRecall(SELF)));
		final QQRecallPacketFilter.Result selfResult =
				QQRecallPacketFilter.filter(QQRecallPacketFilter.CMD_MSG_PUSH, selfPush, SELF);
		assertFalse(selfResult.drop);
		assertTrue(selfResult.targets.isEmpty());
	}

	@Test public void groupTargetsCarryPeerAndSenderIdentity() {
		final byte[] push = fieldBytes(1, groupRecallMessage("u_other"));
		final QQRecallPacketFilter.Result result =
				QQRecallPacketFilter.filter(QQRecallPacketFilter.CMD_MSG_PUSH, push, SELF);
		assertTrue(result.drop);
		assertEquals(1, result.targets.size());
		final QQRecallPacketFilter.BlockedTarget target = result.targets.get(0);
		assertEquals(2, target.chatType);
		assertEquals("123456", target.peerUid);
		assertEquals("u_other", target.senderUid);
		assertEquals(99L, target.msgSeq);
	}

	@Test public void infoSyncRecallReportsRewrittenTarget() {
		final byte[] body = concat(
				fieldString(2, "123456"),
				fieldBytes(8, groupRecallMessage("u_other")));
		final byte[] infoSync = concat(fieldVarint(1, 0), fieldBytes(8, fieldBytes(4, body)));
		final QQRecallPacketFilter.Result result = QQRecallPacketFilter.filter(
				QQRecallPacketFilter.CMD_INFO_SYNC_PUSH, infoSync, SELF);
		assertFalse(result.drop);
		assertEquals(1, result.blocked);
		assertEquals(1, result.targets.size());
		assertEquals(99L, result.targets.get(0).msgSeq);
		assertEquals("123456", result.targets.get(0).peerUid);
	}

	// ---- minimal protobuf builders ----

	private static byte[] c2cRecall(String operatorUid) {
		final byte[] info = concat(
				fieldString(1, operatorUid),
				fieldString(2, SELF),
				fieldVarint(20, 42));
		return fieldBytes(1, info);
	}

	private static byte[] groupRecall(String operatorUid) {
		final byte[] info = concat(
				fieldString(1, operatorUid),
				fieldBytes(3, concat(fieldVarint(1, 99), fieldString(6, operatorUid))));
		final byte[] group = concat(
				fieldVarint(1, 7),
				fieldVarint(4, 123456),
				fieldBytes(11, info));
		return concat(new byte[]{1, 0, 0, 0, 0, 0, 0}, group);
	}

	private static byte[] groupRecallMessage(String operatorUid) {
		return recallMessage(732, 17, groupRecall(operatorUid));
	}

	private static byte[] recallMessage(int type, int subType, byte[] content) {
		final byte[] head = concat(fieldVarint(1, type), fieldVarint(2, subType));
		final byte[] body = fieldBytes(2, content);
		return concat(fieldBytes(2, head), fieldBytes(3, body));
	}

	private static byte[] msgPush(byte[] content) {
		return fieldBytes(1, recallMessage(528, 138, content));
	}

	private static byte[] fieldVarint(int number, long value) {
		final ByteArrayOutputStream out = new ByteArrayOutputStream();
		writeVarint(out, ((long) number << 3) | 0);
		writeVarint(out, value);
		return out.toByteArray();
	}

	private static byte[] fieldBytes(int number, byte[] payload) {
		final ByteArrayOutputStream out = new ByteArrayOutputStream();
		writeVarint(out, ((long) number << 3) | 2);
		writeVarint(out, payload.length);
		out.write(payload, 0, payload.length);
		return out.toByteArray();
	}

	private static byte[] fieldString(int number, String value) {
		return fieldBytes(number, value.getBytes(StandardCharsets.UTF_8));
	}

	private static void writeVarint(ByteArrayOutputStream out, long value) {
		long remaining = value;
		while ((remaining & ~0x7fL) != 0) {
			out.write((int) ((remaining & 0x7f) | 0x80));
			remaining >>>= 7;
		}
		out.write((int) remaining);
	}

	private static byte[] concat(byte[]... parts) {
		final ByteArrayOutputStream out = new ByteArrayOutputStream();
		for (byte[] part : parts) out.write(part, 0, part.length);
		return out.toByteArray();
	}
}
