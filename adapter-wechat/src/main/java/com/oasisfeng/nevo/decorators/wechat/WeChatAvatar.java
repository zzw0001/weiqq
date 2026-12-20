package com.oasisfeng.nevo.decorators.wechat;

import android.content.Context;
import android.graphics.Bitmap;
import android.util.Log;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/** Uses WeChat's account-aware avatar service; never guesses an account directory or contact name. */
final class WeChatAvatar {
    private volatile Method lookup;

    @FunctionalInterface
    interface Scheduler { void post(Runnable task, long delayMillis); }

    /** Pending first posts. All calls, including scheduled tasks, run under the owner's lock. */
    static final class InitialGate<K, N, A> {
        private final LongSupplier clock;
        private final Scheduler scheduler;
        private final Executor loader;
        private final Map<K, Pending> pending = new HashMap<>();

        private final class Pending {
            final K key;
            final N notification;
            final long deadline;
            final BooleanSupplier valid;
            final Supplier<A> load;
            final BiConsumer<N, A> publish;

            Pending(K key, N notification, long deadline, BooleanSupplier valid, Supplier<A> load,
                    BiConsumer<N, A> publish) {
                this.key = key;
                this.notification = notification;
                this.deadline = deadline;
                this.valid = valid;
                this.load = load;
                this.publish = publish;
            }
        }

        InitialGate(LongSupplier clock, Scheduler scheduler) {
            this(clock, scheduler, null);
        }

        InitialGate(LongSupplier clock, Scheduler scheduler, Executor loader) {
            this.clock = clock;
            this.scheduler = scheduler;
            this.loader = loader;
        }

        boolean offer(K key, N notification, BooleanSupplier valid, Supplier<A> load, BiConsumer<N, A> publish) {
            Pending previous = pending.get(key);
            if (previous == null && pending.size() >= 64) return false;
            Pending request = new Pending(key, notification,
                    previous == null ? clock.getAsLong() + 500 : previous.deadline,
                    valid, load, publish);
            pending.put(key, request);
            scheduler.post(() -> attempt(request), 0);
            return true;
        }

        private void attempt(Pending request) {
            if (pending.get(request.key) != request) return;
            if (!request.valid.getAsBoolean()) { pending.remove(request.key); return; }
            if (loader == null) {
                complete(request, request.load.get());
                return;
            }
            try {
                loader.execute(() -> {
                    A avatar = request.load.get();
                    scheduler.post(() -> complete(request, avatar), 0);
                });
            } catch (RejectedExecutionException ignored) {
                pending.remove(request.key, request);
            }
        }

        private void complete(Pending request, A avatar) {
            if (pending.get(request.key) != request || !request.valid.getAsBoolean()) {
                pending.remove(request.key, request);
                if (avatar instanceof Bitmap && !((Bitmap) avatar).isRecycled()) ((Bitmap) avatar).recycle();
                return;
            }
            long remaining = request.deadline - clock.getAsLong();
            if (avatar != null || remaining <= 0) {
                pending.remove(request.key); // Remove before publishing: notify may re-enter the owner.
                request.publish.accept(request.notification, avatar);
            } else {
                scheduler.post(() -> attempt(request), Math.min(50, remaining));
            }
        }

        boolean contains(K key) { return pending.containsKey(key); }
        N get(K key) { Pending value = pending.get(key); return value == null ? null : value.notification; }
        List<K> keys() { return new ArrayList<>(pending.keySet()); }
        void cancel(K key) { pending.remove(key); }
        void clear() { pending.clear(); }
    }

    /** Bounded, nonblocking retries for a cold avatar. The caller owns notification identity/lifetime. */
    static <T> void startDeferred(Scheduler scheduler, Supplier<T> lookupTarget,
                                  Function<T, Bitmap> load, BiConsumer<T, Bitmap> publish) {
        startDeferred(scheduler, null, lookupTarget, load, publish);
    }

    static <T> void startDeferred(Scheduler scheduler, Executor loader, Supplier<T> lookupTarget,
                                  Function<T, Bitmap> load, BiConsumer<T, Bitmap> publish) {
        attemptDeferred(scheduler, loader, lookupTarget, load, publish, 0);
    }

    private static <T> void attemptDeferred(Scheduler scheduler, Executor loader, Supplier<T> lookupTarget,
                                            Function<T, Bitmap> load, BiConsumer<T, Bitmap> publish, int attempt) {
        scheduler.post(() -> {
            T target = lookupTarget.get();
            if (target == null) return;
            if (loader == null) {
                finishDeferred(scheduler, null, lookupTarget, load, publish, attempt, load.apply(target));
                return;
            }
            try {
                loader.execute(() -> {
                    Bitmap bitmap = load.apply(target);
                    scheduler.post(() -> finishDeferred(scheduler, loader, lookupTarget, load, publish, attempt, bitmap), 0);
                });
            } catch (RejectedExecutionException ignored) {}
        }, 100L << attempt);
    }

    private static <T> void finishDeferred(Scheduler scheduler, Executor loader, Supplier<T> lookupTarget,
                                           Function<T, Bitmap> load, BiConsumer<T, Bitmap> publish,
                                           int attempt, Bitmap bitmap) {
        if (bitmap != null) {
            T refreshed = lookupTarget.get();
            if (refreshed == null) {
                if (!bitmap.isRecycled()) bitmap.recycle();
                return;
            }
            publish.accept(refreshed, bitmap);
        } else if (attempt < 5) {
            attemptDeferred(scheduler, loader, lookupTarget, load, publish, attempt + 1);
        }
    }

    static boolean supported(String name, long code) {
        return "8.0.80".equals(name) && (code == 3200 || code == 3202 || code == 3220)
                || "8.0.79".equals(name) && (code == 3182 || code == 3183);
    }

    static Method resolve(Class<?> owner, Class<?> bitmap) throws ReflectiveOperationException {
        Method method = owner.getDeclaredMethod("a", String.class);
        if (!Modifier.isPublic(method.getModifiers()) || !Modifier.isStatic(method.getModifiers())
                || method.getReturnType() != bitmap) throw new NoSuchMethodException("Avatar signature");
        return method;
    }

    void initialize(Context context, ClassLoader loader) {
        lookup = null;
        try {
            WeChatProfileSelector.BuildId build = WeChatProfileSelector.BuildId.ofWeChat(context);
            if (!supported(build.versionName, build.versionCode)) return;
            lookup = resolve(Class.forName("com.tencent.mm.modelavatar.g", false, loader), Bitmap.class);
            Log.i("WeChat.Avatar", "source=lookup_ready");
        } catch (Exception failure) { logFailure(failure); }
    }

    boolean available() { return lookup != null; }

    Bitmap load(String talker) {
        Method method = lookup;
        if (method == null || talker == null || talker.isEmpty() || (talker.contains("@") && !talker.endsWith("@chatroom"))) return null;
        try {
            Bitmap bitmap = (Bitmap) method.invoke(null, talker);
            // WeChat owns and may recycle its cached bitmap. Keep an independent notification copy.
            return bitmap == null || bitmap.isRecycled() ? null : bitmap.copy(Bitmap.Config.ARGB_8888, false);
        } catch (IllegalAccessException | IllegalArgumentException failure) {
            lookup = null;
            logFailure(failure);
            return null;
        } catch (InvocationTargetException | RuntimeException failure) {
            logFailure(failure);
            return null;
        }
    }

    private static void logFailure(Exception failure) {
        Log.w("WeChat.Avatar", "source=lookup_unavailable type=" + failure.getClass().getSimpleName());
    }
}
