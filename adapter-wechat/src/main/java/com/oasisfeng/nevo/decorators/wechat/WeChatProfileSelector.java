package com.oasisfeng.nevo.decorators.wechat;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Per-process selection session. Each feature must consistently use one profile type and candidate list. */
public final class WeChatProfileSelector {
    public enum MatchKind { EXACT, EXPERIMENTAL, NO_MATCH, AMBIGUOUS }
    public static final class BuildId {
        public final String versionName;
        public final long versionCode, lastUpdateTime;
        public BuildId(String versionName, long versionCode, long lastUpdateTime) {
            this.versionName = versionName; this.versionCode = versionCode; this.lastUpdateTime = lastUpdateTime;
        }
        private static volatile BuildId sHostWeChatBuild;
        public static BuildId fromPackageInfo(PackageInfo info) {
            return new BuildId(info.versionName, Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode,
                    info.lastUpdateTime);
        }
        public static BuildId ofWeChat(Context context) throws PackageManager.NameNotFoundException {
            boolean hostWeChat = WeChatDecorator.WECHAT_PACKAGE.equals(context.getPackageName());
            if (hostWeChat && sHostWeChatBuild != null) return sHostWeChatBuild;
            BuildId build = fromPackageInfo(context.getPackageManager().getPackageInfo(WeChatDecorator.WECHAT_PACKAGE, 0));
            if (hostWeChat) sHostWeChatBuild = build;
            return build;
        }
    }
    public static final class Candidate<P> {
        public final String id, versionName, probeGroup;
        public final long verifiedCode;
        public final P profile;
        public Candidate(String id, String versionName, long verifiedCode, P profile) {
            this(id, versionName, verifiedCode, profile, id);
        }
        public Candidate(String id, String versionName, long verifiedCode, P profile, String probeGroup) {
            this.id = Objects.requireNonNull(id); this.versionName = Objects.requireNonNull(versionName);
            this.verifiedCode = verifiedCode; this.profile = Objects.requireNonNull(profile);
            this.probeGroup = Objects.requireNonNull(probeGroup);
        }
    }
    public interface Probe<P> { boolean valid(P profile) throws Throwable; }
    public static final String CACHE_GROUP = "nevo_wechat_profile_cache";
    public interface Cache {
        String read(String feature, BuildId build, int revision);
        void write(String feature, BuildId build, int revision, String candidateId);
        void remove(String feature, BuildId build, int revision);
    }
    /** Stores non-sensitive candidate IDs in the hooked WeChat app's private preference group. */
    public static Cache sharedPreferencesCache(SharedPreferences preferences) {
        Objects.requireNonNull(preferences);
        return new Cache() {
            @Override public String read(String feature, BuildId build, int revision) {
                return preferences.getString(cacheKey(feature, build, revision), null);
            }
            @Override public void write(String feature, BuildId build, int revision, String candidateId) {
                preferences.edit().putString(cacheKey(feature, build, revision), candidateId).apply();
            }
            @Override public void remove(String feature, BuildId build, int revision) {
                preferences.edit().remove(cacheKey(feature, build, revision)).apply();
            }
        };
    }
    public static final class Selection<P> {
        public final P profile;
        public final String id;
        public final MatchKind kind;
        private Selection(Candidate<P> candidate, MatchKind kind) {
            profile = candidate == null ? null : candidate.profile;
            id = candidate == null ? null : candidate.id;
            this.kind = kind;
        }
    }
    private final int revision;
    private final Map<String, Selection<?>> results = new HashMap<>();
    public WeChatProfileSelector(int adapterRevision) { revision = adapterRevision; }

    @SuppressWarnings("unchecked")
    public synchronized <P> Selection<P> select(String feature, BuildId build, List<Candidate<P>> candidates,
            Probe<P> probe, Cache cache) {
        String key = cacheKey(feature, build, revision);
        Selection<?> previous = results.get(key);
        if (previous != null) return (Selection<P>) previous;
        Selection<P> result = choose(feature, build, candidates, probe, cache);
        results.put(key, result);
        return result;
    }
    private <P> Selection<P> choose(String feature, BuildId build, List<Candidate<P>> candidates,
            Probe<P> probe, Cache cache) {
        for (Candidate<P> candidate : candidates)
            if (candidate.versionName.equals(build.versionName) && candidate.verifiedCode == build.versionCode) {
                boolean accepted = valid(probe, candidate);
                return new Selection<>(accepted ? candidate : null, accepted ? MatchKind.EXACT : MatchKind.NO_MATCH);
            }
        if (cache != null) {
            String cached = null;
            try { cached = cache.read(feature, build, revision); } catch (RuntimeException ignored) { }
            if (cached != null) {
                for (Candidate<P> candidate : candidates)
                    if (candidate.id.equals(cached) && candidate.versionName.equals(build.versionName)
                            && valid(probe, candidate)) {
                        diagnostic("cache_revalidated", feature);
                        return new Selection<>(candidate, MatchKind.EXPERIMENTAL);
                    }
                try { cache.remove(feature, build, revision); } catch (RuntimeException ignored) { }
            }
        }
        Candidate<P> matched = null;
        Set<String> probed = new HashSet<>();
        for (Candidate<P> candidate : candidates) {
            if (!candidate.versionName.equals(build.versionName) || !probed.add(candidate.probeGroup)
                    || !valid(probe, candidate)) continue;
            if (matched != null) return new Selection<>(null, MatchKind.AMBIGUOUS);
            matched = candidate;
        }
        if (matched == null) return new Selection<>(null, MatchKind.NO_MATCH);
        if (cache != null) try {
            cache.write(feature, build, revision, matched.id);
            diagnostic("candidate_persisted", feature);
        } catch (RuntimeException ignored) { }
        return new Selection<>(matched, MatchKind.EXPERIMENTAL);
    }
    private static <P> boolean valid(Probe<P> probe, Candidate<P> candidate) {
        try { return probe.valid(candidate.profile); }
        catch (Throwable failure) {
            XposedBridge.rethrowFrameworkError(failure);
            return false;
        }
    }
    private static void diagnostic(String stage, String feature) {
        try { android.util.Log.i("WeChat.ProfileCache", "stage=" + stage + " feature=" + feature); }
        catch (RuntimeException ignored) { }
    }
    static String cacheKey(String feature, BuildId build, int revision) {
        String name = build.versionName;
        return feature.length() + ":" + feature + ":" + (name == null ? -1 : name.length()) + ":" + name
                + ":" + build.versionCode + ":" + build.lastUpdateTime + ":" + revision;
    }
}
