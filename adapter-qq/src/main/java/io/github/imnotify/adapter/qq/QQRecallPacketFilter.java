package io.github.imnotify.adapter.qq;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Minimal, read-mostly protobuf wire filter for QQ recall pushes. It parses only the fields needed
 * to identify recall metadata and preserves every untouched field byte-for-byte. Only incoming
 * C2C/group recalls by someone else are blocked; self-recall and malformed/unrelated pushes pass
 * through unchanged so QQ keeps native behavior on any parse mismatch.
 *
 * Protocol facts verified on QQ 9.2.70/13350 (MsgPush):
 * - MsgPush{1:Message}; Message{1:Head{2:sender_uid,6:receiver_uid},2:Content{1:type,2:sub_type,
 *   3:sub_seq},3:Body{2:operation_info}};
 * - C2C recall: type 528 / subType 138 (observed also 139 on self-recall echoes),
 *   operation_info = C2CRecall{1:repeated Info{1:operator_uid,2:receiver_uid,4:msg_id,
 *   5:msg_time,6:msg_random,20:msg_seq}};
 * - Group recall: type 732 / subType 17, operation_info has a 7-byte binary header followed by
 *   GroupRecall{4:peer_id,11:Info{1:operator_uid,3:repeated MsgInfo{1:msg_seq,2:msg_time,
 *   3:msg_random,6:sender_uid}}};
 * - InfoSyncPush{8:SyncRecallOperateInfo{4:repeated SyncInfoBody{2:peer_uid,
 *   8:repeated Message}}} with the same body layout for QQMessage.
 */
final class QQRecallPacketFilter {
	static final String CMD_MSG_PUSH = "trpc.msg.olpush.OlPushService.MsgPush";
	static final String CMD_INFO_SYNC_PUSH = "trpc.msg.register_proxy.RegisterProxy.InfoSyncPush";
	static final int TYPE_C2C_RECALL = 528;
	static final int SUB_TYPE_C2C_RECALL = 138;
	static final int SUB_TYPE_C2C_RECALL_ECHO = 139;
	static final int TYPE_GROUP_RECALL = 732;
	static final int SUB_TYPE_GROUP_RECALL = 17;
	static final int GROUP_HEADER_SIZE = 7;

	private static final byte[] EMPTY = new byte[0];

	/** Metadata used only in-memory to mark the already visible message after blocking a recall. */
	static final class BlockedTarget {
		final int chatType; // 1 = C2C, 2 = group
		@NonNull final String peerUid;
		final long msgSeq;
		final long msgRandom;
		final long msgTime;
		@NonNull final String senderUid;
		final long msgId;

		BlockedTarget(int chatType, @Nullable String peerUid, long msgSeq, long msgRandom,
				long msgTime, @Nullable String senderUid, long msgId) {
			this.chatType = chatType;
			this.peerUid = peerUid == null ? "" : peerUid;
			this.msgSeq = msgSeq;
			this.msgRandom = msgRandom;
			this.msgTime = msgTime;
			this.senderUid = senderUid == null ? "" : senderUid;
			this.msgId = msgId;
		}
	}

	static final class Result {
		final boolean drop;
		@Nullable final byte[] replacement;
		final int blocked;
		@NonNull final List<BlockedTarget> targets;

		private Result(boolean drop, @Nullable byte[] replacement, int blocked,
				@NonNull List<BlockedTarget> targets) {
			this.drop = drop;
			this.replacement = replacement;
			this.blocked = blocked;
			this.targets = targets;
		}
	}

	private static final Result KEEP = new Result(false, null, 0, Collections.emptyList());

	private QQRecallPacketFilter() {}

	@NonNull static Result filter(@Nullable String cmd, @Nullable byte[] payload,
			@Nullable String selfUid) {
		if (cmd == null || payload == null || payload.length == 0) return KEEP;
		try {
			if (CMD_MSG_PUSH.equals(cmd)) return filterMsgPush(payload, selfUid);
			if (CMD_INFO_SYNC_PUSH.equals(cmd)) return filterInfoSyncPush(payload, selfUid);
		} catch (RuntimeException malformed) {
			// Fail open: an unknown packet shape keeps QQ's native behavior.
		}
		return KEEP;
	}

	@NonNull private static Result filterMsgPush(@NonNull byte[] payload,
			@Nullable String selfUid) {
		final List<Field> top = parseFields(payload);
		if (top == null) return KEEP;
		final List<Field> messageFields = fieldsOf(top, 1, 2);
		if (messageFields.size() != 1) return KEEP;
		final byte[] messagePayload = messageFields.get(0).payload;
		final RecallMessage message = parseRecallMessage(messagePayload);
		if (message == null || !message.recallType) return KEEP;
		final List<BlockedTarget> targets = blockedTargets(message, selfUid, "");
		if (targets.isEmpty()) return KEEP;
		return new Result(true, null, targets.size(), targets);
	}

	@NonNull private static Result filterInfoSyncPush(@NonNull byte[] payload,
			@Nullable String selfUid) {
		final List<Field> top = parseFields(payload);
		if (top == null) return KEEP;
		final List<byte[]> rebuilt = new ArrayList<>(top.size());
		final List<BlockedTarget> targets = new ArrayList<>();
		boolean changed = false;
		for (Field field : top) {
			if (field.number == 8 && field.wire == 2) {
				final SyncRewrite rewrite = filterSyncRecall(field.payload, selfUid);
				if (rewrite != null && rewrite.blocked > 0) {
					changed = true;
					targets.addAll(rewrite.targets);
					if (rewrite.payload != null) {
						rebuilt.add(encodeLengthDelimited(8, rewrite.payload));
					}
					continue;
				}
			}
			rebuilt.add(field.raw);
		}
		if (!changed) return KEEP;
		return new Result(false, concat(rebuilt), targets.size(), targets);
	}

	private static final class SyncRewrite {
		@Nullable final byte[] payload;
		final int blocked;
		@NonNull final List<BlockedTarget> targets;

		SyncRewrite(@Nullable byte[] payload, int blocked, @NonNull List<BlockedTarget> targets) {
			this.payload = payload;
			this.blocked = blocked;
			this.targets = targets;
		}
	}

	@Nullable private static SyncRewrite filterSyncRecall(@NonNull byte[] payload,
			@Nullable String selfUid) {
		final List<Field> sync = parseFields(payload);
		if (sync == null) return null;
		final List<byte[]> rebuiltSync = new ArrayList<>(sync.size());
		final List<BlockedTarget> targets = new ArrayList<>();
		boolean syncChanged = false;
		boolean keptBody = false;
		int blocked = 0;
		for (Field field : sync) {
			if (field.number == 4 && field.wire == 2) {
				final List<Field> body = parseFields(field.payload);
				if (body == null) {
					rebuiltSync.add(field.raw);
					keptBody = true;
					continue;
				}
				final String syncPeerUid = utf8(bytesField(body, 2));
				final List<byte[]> rebuiltBody = new ArrayList<>(body.size());
				boolean bodyChanged = false;
				boolean keptMessage = false;
				for (Field bodyField : body) {
					if (bodyField.number == 8 && bodyField.wire == 2) {
						final RecallMessage message = parseRecallMessage(bodyField.payload);
						if (message != null && message.recallType) {
							final List<BlockedTarget> blockedTargets =
									blockedTargets(message, selfUid, syncPeerUid);
							if (!blockedTargets.isEmpty()) {
								bodyChanged = true;
								blocked += blockedTargets.size();
								targets.addAll(blockedTargets);
								continue;
							}
						}
						keptMessage = true;
					}
					rebuiltBody.add(bodyField.raw);
				}
				if (bodyChanged && !keptMessage) {
					syncChanged = true;
					continue; // Drop the now-empty sync body containing only blocked recalls.
				}
				if (bodyChanged) {
					syncChanged = true;
					rebuiltSync.add(encodeLengthDelimited(4, concat(rebuiltBody)));
					keptBody = true;
				} else {
					rebuiltSync.add(field.raw);
					keptBody = true;
				}
			} else {
				rebuiltSync.add(field.raw);
			}
		}
		if (!syncChanged) return new SyncRewrite(payload, 0, Collections.emptyList());
		return new SyncRewrite(keptBody ? concat(rebuiltSync) : null, blocked, targets);
	}

	/**
	 * Returns blocked targets for a recall message. Empty means keep native behavior, either
	 * because the recall is by the current account or because the payload shape is not recognized.
	 */
	@NonNull private static List<BlockedTarget> blockedTargets(@NonNull RecallMessage message,
			@Nullable String selfUid, @NonNull String fallbackPeerUid) {
		final boolean hasSelf = selfUid != null && !selfUid.isEmpty();
		if (message.type == TYPE_C2C_RECALL) {
			final List<Field> recall = parseFields(message.content);
			if (recall == null) return Collections.emptyList();
			final List<Field> infos = fieldsOf(recall, 1, 2);
			if (infos.isEmpty()) return Collections.emptyList();
			final List<BlockedTarget> out = new ArrayList<>();
			for (Field infoField : infos) {
				final List<Field> info = parseFields(infoField.payload);
				if (info == null) return Collections.emptyList();
				final String operatorUid = utf8(bytesField(info, 1));
				final String receiverUid = utf8(bytesField(info, 2));
				if (hasSelf && !operatorUid.isEmpty() && operatorUid.equals(selfUid)) {
					continue;
				}
				final long msgSeq = varintField(info, 20, 0);
				final long msgId = varintField(info, 4, 0);
				final long msgTime = varintField(info, 5, 0);
				final long msgRandom = varintField(info, 6, 0);
				String peer = !operatorUid.isEmpty() && !operatorUid.equals(selfUid)
						? operatorUid
						: (!receiverUid.isEmpty() && !receiverUid.equals(selfUid)
						? receiverUid : fallbackPeerUid);
				if (peer.isEmpty()) peer = fallbackPeerUid;
				out.add(new BlockedTarget(1, peer, msgSeq, msgRandom, msgTime,
						operatorUid, msgId));
			}
			return out;
		}
		if (message.type == TYPE_GROUP_RECALL) {
			if (message.content.length <= GROUP_HEADER_SIZE) return Collections.emptyList();
			final List<Field> group = parseFields(message.content,
					GROUP_HEADER_SIZE, message.content.length);
			if (group == null) return Collections.emptyList();
			final byte[] recallInfoPayload = bytesField(group, 11);
			if (recallInfoPayload == null) return Collections.emptyList();
			final List<Field> recallInfo = parseFields(recallInfoPayload);
			if (recallInfo == null) return Collections.emptyList();
			final String operatorUid = utf8(bytesField(recallInfo, 1));
			if (hasSelf && !operatorUid.isEmpty() && operatorUid.equals(selfUid)) {
				return Collections.emptyList();
			}
			final long peerId = varintField(group, 4, 0);
			final String peer = peerId > 0 ? Long.toString(peerId) : fallbackPeerUid;
			final List<Field> msgInfos = fieldsOf(recallInfo, 3, 2);
			if (msgInfos.isEmpty()) return Collections.emptyList();
			final List<BlockedTarget> out = new ArrayList<>();
			for (Field msgInfoField : msgInfos) {
				final List<Field> msgInfo = parseFields(msgInfoField.payload);
				if (msgInfo == null) return Collections.emptyList();
				out.add(new BlockedTarget(2, peer, varintField(msgInfo, 1, 0),
						varintField(msgInfo, 3, 0), varintField(msgInfo, 2, 0),
						utf8(bytesField(msgInfo, 6)), 0));
			}
			return out;
		}
		return Collections.emptyList();
	}

	private static final class RecallMessage {
		final int type;
		final int subtype;
		final int subSeq;
		@NonNull final byte[] content;
		final boolean recallType;

		RecallMessage(int type, int subtype, int subSeq, @NonNull byte[] content) {
			this.type = type;
			this.subtype = subtype;
			this.subSeq = subSeq;
			this.content = content;
			this.recallType = isRecall(type, subtype, subSeq);
		}

		private static boolean isRecall(int type, int subtype, int subSeq) {
			if (type == TYPE_C2C_RECALL) {
				return subtype == SUB_TYPE_C2C_RECALL || subtype == SUB_TYPE_C2C_RECALL_ECHO
						|| ((subtype == 0 || subtype == -1)
						&& (subSeq == SUB_TYPE_C2C_RECALL || subSeq == SUB_TYPE_C2C_RECALL_ECHO));
			}
			if (type == TYPE_GROUP_RECALL) {
				return subtype == SUB_TYPE_GROUP_RECALL
						|| ((subtype == 0 || subtype == -1) && subSeq == SUB_TYPE_GROUP_RECALL);
			}
			return false;
		}
	}

	@Nullable private static RecallMessage parseRecallMessage(@NonNull byte[] messageBytes) {
		final List<Field> message = parseFields(messageBytes);
		if (message == null) return null;
		final byte[] contentHeadPayload = bytesField(message, 2);
		if (contentHeadPayload == null) return null;
		final List<Field> contentHead = parseFields(contentHeadPayload);
		if (contentHead == null) return null;
		final int type = (int) varintField(contentHead, 1, 0);
		final int subtype = (int) varintField(contentHead, 2, 0);
		final int subSeq = (int) varintField(contentHead, 3, 0);
		final byte[] bodyPayload = bytesField(message, 3);
		if (bodyPayload == null) {
			return new RecallMessage(type, subtype, subSeq, EMPTY);
		}
		final List<Field> body = parseFields(bodyPayload);
		if (body == null) return new RecallMessage(type, subtype, subSeq, EMPTY);
		final byte[] content = bytesField(body, 2);
		return new RecallMessage(type, subtype, subSeq, content == null ? EMPTY : content);
	}

	private static final class Field {
		final int number;
		final int wire;
		final long varint;
		@NonNull final byte[] raw;
		@NonNull final byte[] payload;

		Field(int number, int wire, long varint, @NonNull byte[] raw,
				@NonNull byte[] payload) {
			this.number = number;
			this.wire = wire;
			this.varint = varint;
			this.raw = raw;
			this.payload = payload;
		}
	}

	private static final class Cursor {
		final byte[] data;
		final int limit;
		int pos;

		Cursor(byte[] data, int start, int limit) {
			this.data = data;
			this.pos = start;
			this.limit = limit;
		}

		long readVarint() {
			long value = 0;
			int shift = 0;
			while (pos < limit) {
				final int b = data[pos++] & 0xff;
				value |= (long) (b & 0x7f) << shift;
				if ((b & 0x80) == 0) return value;
				shift += 7;
				if (shift > 63) throw new IllegalArgumentException("varint too long");
			}
			throw new IllegalArgumentException("truncated varint");
		}
	}

	@Nullable static List<Field> parseFields(@NonNull byte[] data) {
		return parseFields(data, 0, data.length);
	}

	@Nullable private static List<Field> parseFields(@NonNull byte[] data, int start, int end) {
		if (start < 0 || end < start || end > data.length) return null;
		final List<Field> fields = new ArrayList<>();
		final Cursor cursor = new Cursor(data, start, end);
		while (cursor.pos < end) {
			final int fieldStart = cursor.pos;
			final long tag = cursor.readVarint();
			final int wire = (int) (tag & 7);
			final int number = (int) (tag >>> 3);
			if (number <= 0) return null;
			long varint = 0;
			byte[] payload = EMPTY;
			switch (wire) {
				case 0:
					varint = cursor.readVarint();
					break;
				case 1:
					cursor.pos += 8;
					if (cursor.pos > end) return null;
					break;
				case 2: {
					final long length = cursor.readVarint();
					if (length < 0 || length > end - cursor.pos) return null;
					final int len = (int) length;
					payload = Arrays.copyOfRange(data, cursor.pos, cursor.pos + len);
					cursor.pos += len;
					break;
				}
				case 5:
					cursor.pos += 4;
					if (cursor.pos > end) return null;
					break;
				default:
					return null; // groups/deprecated wire types are not used by recall pushes.
			}
			final byte[] raw = Arrays.copyOfRange(data, fieldStart, cursor.pos);
			fields.add(new Field(number, wire, varint, raw, payload));
		}
		return fields;
	}

	@Nullable private static byte[] bytesField(@NonNull List<Field> fields, int number) {
		for (Field field : fields) {
			if (field.number == number && field.wire == 2) return field.payload;
		}
		return null;
	}

	@NonNull private static List<Field> fieldsOf(@NonNull List<Field> fields, int number,
			int wire) {
		final List<Field> out = new ArrayList<>();
		for (Field field : fields) {
			if (field.number == number && field.wire == wire) out.add(field);
		}
		return out;
	}

	private static long varintField(@NonNull List<Field> fields, int number, long fallback) {
		for (Field field : fields) {
			if (field.number == number && field.wire == 0) return field.varint;
		}
		return fallback;
	}

	@NonNull private static String utf8(@Nullable byte[] bytes) {
		return bytes == null ? "" : new String(bytes, StandardCharsets.UTF_8);
	}

	private static byte[] encodeVarint(long value) {
		final ByteArrayOutputStream out = new ByteArrayOutputStream(10);
		long remaining = value;
		while ((remaining & ~0x7fL) != 0) {
			out.write((int) ((remaining & 0x7f) | 0x80));
			remaining >>>= 7;
		}
		out.write((int) remaining);
		return out.toByteArray();
	}

	private static byte[] encodeLengthDelimited(int number, @NonNull byte[] payload) {
		final ByteArrayOutputStream out = new ByteArrayOutputStream(payload.length + 8);
		final byte[] tag = encodeVarint(((long) number << 3) | 2L);
		out.write(tag, 0, tag.length);
		final byte[] length = encodeVarint(payload.length);
		out.write(length, 0, length.length);
		out.write(payload, 0, payload.length);
		return out.toByteArray();
	}

	private static byte[] concat(@NonNull List<byte[]> parts) {
		int size = 0;
		for (byte[] part : parts) size += part.length;
		final ByteArrayOutputStream out = new ByteArrayOutputStream(size);
		for (byte[] part : parts) out.write(part, 0, part.length);
		return out.toByteArray();
	}
}
