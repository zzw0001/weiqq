package com.oasisfeng.nevo.decorators.wechat;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;

/** Small metadata-only index; all time-to-live checks use a monotonic clock. */
final class ImageEventIndex {
	static final int CAPACITY = 64;
	static final long TTL_MS = 30000;
	static final long RECENT_WINDOW_MS = 2000;
	/** WeChat's own notification timestamp lags the message by seconds, so observation time is the primary anchor. */
	static final long OBSERVED_WINDOW_MS = 5000;
	private final LinkedHashMap<String, Entry> entries = new LinkedHashMap<>();

	/** Tolerates either timestamp being expressed in seconds or milliseconds; the window itself stays absolute. */
	static boolean isRecent(long messageTime, long notificationTime) {
		if (messageTime <= 0 || notificationTime <= 0) return false;
		return near(messageTime, notificationTime)
				|| near(messageTime, notificationTime * 1000)
				|| near(messageTime * 1000, notificationTime);
	}

	private static boolean near(long actual, long expected) {
		return actual >= expected - RECENT_WINDOW_MS && actual <= expected + RECENT_WINDOW_MS;
	}

	synchronized void put(String talker, long messageId, long msgSvrId, long created, List<String> paths, long now) {
		List<Path> ranked = new ArrayList<>();
		for (String path : paths) ranked.add(new Path(path, ImagePreviewPolicy.QUALITY_UNKNOWN));
		putRanked(talker, messageId, msgSvrId, created, ranked, now);
	}

	synchronized void putRanked(String talker, long messageId, long msgSvrId, long created, List<Path> paths, long now) {
		prune(now);
		if (talker == null || talker.isEmpty() || messageId <= 0 || created <= 0) return;
		String key = talker + ':' + messageId;
		Entry previous = entries.remove(key);
		LinkedHashMap<String, Integer> merged = new LinkedHashMap<>();
		for (Path path : paths) merge(merged, path);
		if (previous != null) for (Path path : previous.paths) merge(merged, path);
		List<Path> bounded = new ArrayList<>();
		for (java.util.Map.Entry<String, Integer> path : merged.entrySet()) {
			bounded.add(new Path(path.getKey(), path.getValue()));
		}
		bounded.sort((a, b) -> Integer.compare(b.quality, a.quality));
		if (bounded.size() > 4) bounded = new ArrayList<>(bounded.subList(0, 4));
		if (bounded.isEmpty()) return;
		long stableMsgSvrId = msgSvrId > 0 ? msgSvrId : previous == null ? 0 : previous.msgSvrId;
		entries.put(key, new Entry(key, talker, messageId, stableMsgSvrId, created, bounded, now,
				previous != null && previous.msgSvrId == stableMsgSvrId ? previous.message : null));
		while (entries.size() > CAPACITY) entries.remove(entries.keySet().iterator().next());
	}

	/** Stores message identity before the image pipeline publishes any path. */
	synchronized void putIdentity(String talker, long messageId, long msgSvrId, long created, long now, Object message) {
		prune(now);
		if (talker == null || talker.isEmpty() || messageId <= 0 || msgSvrId <= 0) return;
		String key = talker + ':' + messageId;
		Entry previous = entries.remove(key);
		List<Path> paths = previous == null ? Collections.emptyList() : previous.paths;
		long stableCreated = previous != null && previous.created > 0 ? previous.created : created;
		entries.put(key, new Entry(key, talker, messageId, msgSvrId, stableCreated, paths, now,
				message == null ? null : new WeakReference<>(message)));
		while (entries.size() > CAPACITY) entries.remove(entries.keySet().iterator().next());
	}

	private static void merge(LinkedHashMap<String, Integer> merged, Path path) {
		if (path == null || path.value == null || path.value.isEmpty() || path.value.length() > 4096) return;
		Integer quality = merged.get(path.value);
		if (quality == null || quality < path.quality) merged.put(path.value, path.quality);
	}

	synchronized Entry select(String talker, long serverId, long notificationTime, long observedAt, long now) {
		prune(now);
		if (talker == null || talker.isEmpty()) return null;
		Entry result = null;
		for (Entry entry : entries.values()) {
			if (!entry.talker.equals(talker)) continue;
			// A verified notification message ID is stronger than either clock. Never fall back to another image.
			if (serverId > 0 ? entry.msgSvrId != serverId : !matches(entry, notificationTime, observedAt)) continue;
			if (result != null) return null; // Never guess between messages in the same conversation.
			result = entry;
		}
		return result;
	}

	Entry select(String talker, ImagePreviewLoader.Identity identity, long notificationTime, long observedAt, long now) {
		if (identity != null && !identity.talker().equals(talker)) return null;
		return select(talker, identity == null ? 0 : identity.serverId(), notificationTime, observedAt, now);
	}

	/** Counts only metadata, for diagnosing a rejected selection without exposing identities or paths. */
	synchronized String selectionCounts(String talker, long notificationTime, long observedAt, long now) {
		prune(now);
		int sameTalker = 0, matchingWithPaths = 0, matchingWithoutPaths = 0;
		int timeWithPaths = 0, timeWithoutPaths = 0;
		for (Entry entry : entries.values()) {
			if (!entry.talker.equals(talker)) continue;
			sameTalker++;
			if (!matches(entry, notificationTime, observedAt)) continue;
			boolean timeMatch = entry.created > 0 && notificationTime > 0
					&& isRecent(entry.created, notificationTime);
			if (entry.paths.isEmpty()) {
				matchingWithoutPaths++;
				if (timeMatch) timeWithoutPaths++;
			} else {
				matchingWithPaths++;
				if (timeMatch) timeWithPaths++;
			}
		}
		return "indexed=" + entries.size() + " sameTalker=" + sameTalker
				+ " matchingWithPaths=" + matchingWithPaths + " matchingWithoutPaths=" + matchingWithoutPaths
				+ " timeWithPaths=" + timeWithPaths + " timeWithoutPaths=" + timeWithoutPaths;
	}

	private static boolean matches(Entry entry, long notificationTime, long observedAt) {
		if (entry.created > 0 && notificationTime > 0 && isRecent(entry.created, notificationTime)) return true;
		return Math.abs(entry.observed - observedAt) <= OBSERVED_WINDOW_MS;
	}

	synchronized int size(long now) { prune(now); return entries.size(); }
	synchronized Entry get(String key, long now) { prune(now); return entries.get(key); }
	private void prune(long now) {
		Iterator<Entry> iterator = entries.values().iterator();
		while (iterator.hasNext()) if (now - iterator.next().observed >= TTL_MS) iterator.remove();
	}

	static final class Entry {
		final String key, talker;
		final long msgLocalId, msgSvrId, created, observed;
		final List<Path> paths;
		final WeakReference<Object> message;
		Entry(String key, String talker, long msgLocalId, long msgSvrId, long created, List<Path> paths, long observed, WeakReference<Object> message) {
			this.message = message;
			this.msgLocalId = msgLocalId;
			this.key = key; this.talker = talker; this.msgSvrId = msgSvrId; this.created = created;
			this.paths = paths; this.observed = observed;
		}
	}

	static final class Path {
		final String value;
		final int quality;
		Path(String value, int quality) { this.value = value; this.quality = quality; }
	}
}
