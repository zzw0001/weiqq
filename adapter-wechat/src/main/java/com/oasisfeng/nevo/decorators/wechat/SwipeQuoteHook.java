package com.oasisfeng.nevo.decorators.wechat;

import android.annotation.SuppressLint;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewGroupOverlay;
import android.view.animation.DecelerateInterpolator;
import android.widget.TextView;

import com.oasisfeng.nevo.xposed.compat.XC_MethodHook;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

import io.github.imnotify.core.adapter.AdapterContext;
import io.github.imnotify.core.config.ModuleSettings;

/**
 * Left-swipe a chat message to quote it, with a drag-follow animation and a quote badge.
 *
 * Trigger rule: the finger has to slide left all the way onto the other party's avatar
 * (ChattingAvatarImageView). Releasing there quotes the message; releasing earlier springs the row
 * back without quoting. For outgoing (right-avatar) rows the mirrored distance on the left is used.
 *
 * 8.0.80 anchors:
 * - message row binding: nm5.g.h(qw5.s0 holder, qw5.c item, position, ...)
 * - shared item container: com.tencent.mm.ui.chatting.viewitems.kh (overrides
 *   onInterceptTouchEvent, so hook the concrete method)
 * - avatar: com.tencent.mm.ui.chatting.view.ChattingAvatarImageView
 * - ChatFooter.R(f9, ga5.i) -> boolean sets the referring/quote message.
 */
final class SwipeQuoteHook {
	private static final String TAG = "WeChat.Enhance";
	private static final String ADAPTER_CLASS = "nm5.g";
	private static final String MSG_CLASS = "com.tencent.mm.storage.f9";
	private static final String CONTAINER_CLASS = "com.tencent.mm.ui.chatting.viewitems.kh";
	private static final String AVATAR_CLASS = "com.tencent.mm.ui.chatting.view.ChattingAvatarImageView";
	private static final String CHAT_FOOTER_CLASS = "com.tencent.mm.pluginsdk.ui.chat.ChatFooter";
	private static final Map<View, State> STATES = Collections.synchronizedMap(new WeakHashMap<>());

	private static final class State {
		final Object msg;
		float downX, downY;
		float targetX, progress;
		boolean dragging, fired, disabled;
		TextView badge;

		State(Object msg) { this.msg = msg; }
	}

	private SwipeQuoteHook() {}

	static void install(AdapterContext context, SharedPreferences preferences, String key) throws Throwable {
		final ClassLoader loader = context.classLoader;
		final Class<?> adapterClass = Class.forName(ADAPTER_CLASS, false, loader);
		final Class<?> holderClass = Class.forName("qw5.s0", false, loader);
		final Class<?> itemClass = Class.forName("qw5.c", false, loader);
		final Class<?> msgClass = Class.forName(MSG_CLASS, false, loader);
		final Class<?> containerClass = Class.forName(CONTAINER_CLASS, false, loader);
		final Method onBind = adapterClass.getDeclaredMethod("h", holderClass, itemClass, int.class, int.class, boolean.class, java.util.List.class);
		onBind.setAccessible(true);
		final Field adapterField = findField(adapterClass, "com.tencent.mm.ui.chatting.adapter.k");

		XposedBridge.hookMethod(onBind, new XC_MethodHook() {
			@Override protected void afterHookedMethod(MethodHookParam param) {
				if (!ModuleSettings.readBoolean(preferences, key)) return;
				try {
					final View container = findContainer(findView(param.args[0]));
					if (container == null) return;
					final Object msg = findMsg(param, msgClass, adapterField, param.thisObject);
					if (msg == null) return;
					if (STATES.get(container) == null) {
						STATES.put(container, new State(msg));
						attachTouchListener(container, msgClass, preferences, key);
					} else {
						// Recycled row: refresh bound message; active gestures read this state object.
						final State old = STATES.get(container);
						if (old != null && old.msg != msg) STATES.put(container, new State(msg));
					}
				} catch (Throwable ignored) {}
			}
		});

		// The container overrides onInterceptTouchEvent: hook the concrete override directly.
		final Method intercept = containerClass.getDeclaredMethod("onInterceptTouchEvent", MotionEvent.class);
		intercept.setAccessible(true);
		XposedBridge.hookMethod(intercept, new XC_MethodHook() {
			@Override protected void afterHookedMethod(MethodHookParam param) {
				if (!ModuleSettings.readBoolean(preferences, key)) return;
				if (!(param.thisObject instanceof View) || !(param.args[0] instanceof MotionEvent)) return;
				final View container = (View) param.thisObject;
				final State state = STATES.get(container);
				if (state == null) return;
				final MotionEvent event = (MotionEvent) param.args[0];
				final int action = event.getActionMasked();
				if (action == MotionEvent.ACTION_DOWN) {
					reset(state, container, event);
				} else if (action == MotionEvent.ACTION_MOVE && !state.dragging && !state.disabled) {
					final float dx = event.getRawX() - state.downX;
					final float dy = event.getRawY() - state.downY;
					final int slop = ViewConfiguration.get(container.getContext()).getScaledTouchSlop();
					if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) && dx < 0) {
						if (beginDrag(container, state)) {
							// Steal the gesture stream from the clickable bubble child; the rest of the
							// MOVE/UP events are then handled by our OnTouchListener on the container.
							param.setResult(Boolean.TRUE);
							updateDrag(container, state, event);
						}
					}
				}
			}
		});
		Log.i(TAG, "swipe_quote hooked=" + ADAPTER_CLASS + ".h + " + CONTAINER_CLASS + ".onInterceptTouchEvent");
	}

	private static void reset(State state, View container, MotionEvent event) {
		state.downX = event.getRawX();
		state.downY = event.getRawY();
		state.dragging = false;
		state.fired = false;
		state.disabled = false;
		state.targetX = Float.NaN;
		state.progress = 0f;
		if (container.getTranslationX() != 0f) container.setTranslationX(0f);
	}

	/** Resolves the avatar X coordinate the finger has to reach; returns false if swiping is pointless. */
	private static boolean beginDrag(View container, State state) {
		final View avatar = findAvatar(container);
		if (avatar == null || avatar.getWidth() <= 0) return false;
		final int[] rowLoc = new int[2];
		final int[] avatarLoc = new int[2];
		container.getLocationOnScreen(rowLoc);
		avatar.getLocationOnScreen(avatarLoc);
		final float avatarCenter = avatarLoc[0] + avatar.getWidth() / 2f;
		final float rowCenter = rowLoc[0] + container.getWidth() / 2f;
		float target;
		if (avatarCenter < rowCenter) {
			// Incoming message (other party's avatar on the left): finger must slide onto the avatar
			// (roughly its inner three quarters) before release quotes.
			target = avatarLoc[0] + avatar.getWidth() * 0.75f;
		} else {
			// Outgoing message (own avatar on the right): mirror the same distance on the left.
			target = avatarLoc[0] + avatar.getWidth() * 0.25f;
		}
		final int slop = ViewConfiguration.get(container.getContext()).getScaledTouchSlop();
		if (state.downX <= target + slop) {
			// Finger already starts on/inside the avatar area: don't treat it as a swipe.
			state.disabled = true;
			return false;
		}
		state.targetX = target;
		state.dragging = true;
		state.fired = false;
		Log.i(TAG, "swipe_quote drag start downX=" + state.downX + " targetX=" + target);
		if (container.getParent() != null) container.getParent().requestDisallowInterceptTouchEvent(true);
		return true;
	}

	private static void updateDrag(View container, State state, MotionEvent event) {
		if (Float.isNaN(state.targetX)) return;
		final float rawX = event.getRawX();
		final float dx = rawX - state.downX;
		final float total = state.downX - state.targetX; // positive
		final float progress = total <= 0f ? 1f : clamp((-dx) / total, 0f, 1f);
		state.progress = progress;
		final float maxTranslate = container.getWidth() * 0.7f;
		final float translation = Math.max(-maxTranslate, Math.min(0f, dx));
		container.setTranslationX(translation);
		updateBadge(container, state, progress);
	}

	private static void finishDrag(View container, State state, boolean allowFire, Class<?> msgClass) {
		final boolean shouldQuote = allowFire && state.dragging && !state.fired && state.progress >= 1f;
		if (shouldQuote) {
			state.fired = true;
			fireQuote(container, state, msgClass);
		}
		state.dragging = false;
		state.targetX = Float.NaN;
		state.progress = 0f;
		if (container.getParent() != null) container.getParent().requestDisallowInterceptTouchEvent(false);
		container.animate().translationX(0f).setDuration(220L).setInterpolator(new DecelerateInterpolator()).start();
		dismissBadge(container, state);
	}

	private static void updateBadge(View container, State state, float progress) {
		try {
			final View rootView = container.getRootView();
			if (!(rootView instanceof ViewGroup)) return;
			final ViewGroup root = (ViewGroup) rootView;
			if (root.getWidth() <= 0) return;
			final int size = dp(container, 46);
			final int margin = dp(container, 16);
			if (state.badge == null) {
				final TextView badge = new TextView(container.getContext());
				badge.setText("引用");
				badge.setTextColor(Color.WHITE);
				badge.setTextSize(13f);
				badge.setGravity(android.view.Gravity.CENTER);
				badge.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
				final GradientDrawable bg = new GradientDrawable();
				bg.setShape(GradientDrawable.OVAL);
				bg.setColor(0xFF07C160);
				badge.setBackground(bg);
				badge.setAlpha(0f);
				final ViewGroupOverlay overlay = root.getOverlay();
				overlay.add(badge);
				state.badge = badge;
			}
			final TextView badge = state.badge;
			badge.measure(View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY),
					View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY));
			badge.layout(0, 0, size, size);
			final int[] rootLoc = new int[2];
			final int[] rowLoc = new int[2];
			root.getLocationOnScreen(rootLoc);
			container.getLocationOnScreen(rowLoc);
			final float y = clamp(rowLoc[1] - rootLoc[1] + (container.getHeight() - size) / 2f,
					margin, Math.max(margin, root.getHeight() - size - margin));
			final float hiddenX = root.getWidth() + margin;
			final float visibleX = root.getWidth() - size - margin;
			badge.setX(hiddenX + (visibleX - hiddenX) * progress);
			badge.setY(y);
			badge.setAlpha(clamp(progress * 1.6f, 0f, 1f));
			final float scale = 0.75f + 0.35f * progress; // slightly overshoots at 1.0 for a "pop"
			badge.setScaleX(scale);
			badge.setScaleY(scale);
		} catch (Throwable ignored) {}
	}

	private static void dismissBadge(View container, State state) {
		final TextView badge = state.badge;
		state.badge = null;
		if (badge == null) return;
		try {
			final View rootView = container.getRootView();
			final float rootWidth = rootView.getWidth() > 0 ? rootView.getWidth() : 1080f;
			final float targetX = rootWidth + dp(container, 24);
			badge.animate().alpha(0f).x(targetX).setDuration(160L)
					.withEndAction(new Runnable() {
						@Override public void run() {
							try {
								if (rootView instanceof ViewGroup) ((ViewGroup) rootView).getOverlay().remove(badge);
							} catch (Throwable ignored) {}
						}
					}).start();
		} catch (Throwable failure) {
			try {
				if (rootViewOf(container) instanceof ViewGroup) ((ViewGroup) rootViewOf(container)).getOverlay().remove(badge);
			} catch (Throwable ignored) {}
		}
	}

	private static View rootViewOf(View v) { return v.getRootView(); }

	/** Handles gestures starting on blank space inside the row (no child owns DOWN). */
	@SuppressLint("ClickableViewAccessibility")
	private static void attachTouchListener(final View container, final Class<?> msgClass,
			final SharedPreferences preferences, final String key) {
		final View.OnTouchListener current = getAttachedTouchListener(container);
		if (current instanceof SwipeTouchListener) return;
		container.setOnTouchListener(new SwipeTouchListener(current, msgClass, preferences, key));
	}

	private static final class SwipeTouchListener implements View.OnTouchListener {
		private final View.OnTouchListener delegate;
		private final Class<?> msgClass;
		private final SharedPreferences preferences;
		private final String key;
		SwipeTouchListener(View.OnTouchListener delegate, Class<?> msgClass,
				SharedPreferences preferences, String key) {
			this.delegate = delegate;
			this.msgClass = msgClass;
			this.preferences = preferences;
			this.key = key;
		}

		@Override public boolean onTouch(View v, MotionEvent event) {
			boolean consumed = false;
			try {
				final State state = STATES.get(v);
				if (state != null && ModuleSettings.readBoolean(preferences, key)) {
					switch (event.getActionMasked()) {
						case MotionEvent.ACTION_DOWN:
							reset(state, v, event);
							// Claim DOWN so the non-clickable container keeps receiving MOVE events.
							consumed = true;
							break;
						case MotionEvent.ACTION_MOVE:
							if (!state.dragging && !state.disabled) {
								final float dx = event.getRawX() - state.downX;
								final float dy = event.getRawY() - state.downY;
								final int slop = ViewConfiguration.get(v.getContext()).getScaledTouchSlop();
								if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) && dx < 0) {
									beginDrag(v, state);
								}
							}
							if (state.dragging) {
								updateDrag(v, state, event);
								consumed = true;
							}
							break;
						case MotionEvent.ACTION_UP:
							if (state.dragging) {
								finishDrag(v, state, true, msgClass);
								consumed = true;
							}
							break;
						case MotionEvent.ACTION_CANCEL:
							if (state.dragging) {
								finishDrag(v, state, false, msgClass);
								consumed = true;
							}
							break;
						default:
							break;
					}
				}
			} catch (Throwable ignored) {}
			if (delegate != null) {
				try { delegate.onTouch(v, event); } catch (Throwable ignored) {}
			}
			return consumed;
		}
	}

	/** Reads View.mListenerInfo.mOnTouchListener so installing our listener does not clobber WeChat's. */
	private static View.OnTouchListener getAttachedTouchListener(View view) {
		try {
			Object info = getFieldValue(view, "mListenerInfo");
			if (info == null) return null;
			final Object listener = getFieldValue(info, "mOnTouchListener");
			return listener instanceof View.OnTouchListener ? (View.OnTouchListener) listener : null;
		} catch (Throwable ignored) {
			return null;
		}
	}

	private static Object getFieldValue(Object target, String name) {
		for (Class<?> c = target.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
			try {
				final Field f = c.getDeclaredField(name);
				f.setAccessible(true);
				return f.get(target);
			} catch (NoSuchFieldException ignored) {}
			catch (Throwable ignored) { return null; }
		}
		return null;
	}

	private static View findContainer(View view) {
		if (view == null) return null;
		if (CONTAINER_CLASS.equals(view.getClass().getName())) return view;
		View current = view;
		for (int depth = 0; depth < 8 && current != null; depth++) {
			if (CONTAINER_CLASS.equals(current.getClass().getName())) return current;
			if (!(current.getParent() instanceof View)) break;
			current = (View) current.getParent();
		}
		return null;
	}

	private static View findAvatar(View root) {
		if (root == null) return null;
		if (AVATAR_CLASS.equals(root.getClass().getName())) return root;
		if (root instanceof ViewGroup) {
			final ViewGroup group = (ViewGroup) root;
			for (int i = 0; i < group.getChildCount(); i++) {
				final View found = findAvatar(group.getChildAt(i));
				if (found != null) return found;
			}
		}
		return null;
	}

	private static void fireQuote(View row, State state, Class<?> msgClass) {
		try {
			final View footer = findFooter(row.getRootView());
			if (footer == null) {
				Log.w(TAG, "swipe_quote ChatFooter not found");
				return;
			}
			for (Class<?> current = footer.getClass(); current != null && current != Object.class; current = current.getSuperclass()) {
				for (Method method : current.getDeclaredMethods()) {
					final Class<?>[] params = method.getParameterTypes();
					if (params.length < 1 || params.length > 2) continue;
					if (!params[0].isAssignableFrom(msgClass) && !params[0].isAssignableFrom(state.msg.getClass())) continue;
					if (method.getReturnType() != boolean.class && method.getReturnType() != Boolean.class) continue;
					method.setAccessible(true);
					final Object result = params.length == 1 ? method.invoke(footer, state.msg) : method.invoke(footer, state.msg, null);
					Log.i(TAG, "swipe_quote invoked " + method.getName() + " result=" + result + " msg=" + state.msg.getClass().getSimpleName());
					return;
				}
			}
			Log.w(TAG, "swipe_quote no referring method on " + footer.getClass().getName());
		} catch (Throwable failure) {
			Log.w(TAG, "swipe_quote failed type=" + failure.getClass().getSimpleName());
		}
	}

	private static View findFooter(View view) {
		if (view == null) return null;
		if (CHAT_FOOTER_CLASS.equals(view.getClass().getName())) return view;
		if (view instanceof ViewGroup) {
			final ViewGroup group = (ViewGroup) view;
			for (int i = 0; i < group.getChildCount(); i++) {
				final View found = findFooter(group.getChildAt(i));
				if (found != null) return found;
			}
		}
		return null;
	}

	private static int dp(View view, int value) {
		return Math.round(value * view.getResources().getDisplayMetrics().density);
	}

	private static float clamp(float value, float min, float max) {
		return value < min ? min : (value > max ? max : value);
	}

	private static Field findField(Class<?> clazz, String typeName) {
		try {
			final Class<?> target = Class.forName(typeName, false, clazz.getClassLoader());
			for (Class<?> current = clazz; current != null && current != Object.class; current = current.getSuperclass()) {
				for (Field field : current.getDeclaredFields()) {
					if (target.isAssignableFrom(field.getType())) {
						field.setAccessible(true);
						return field;
					}
				}
			}
		} catch (Throwable ignored) {}
		return null;
	}

	private static View findView(Object holder) {
		if (holder == null) return null;
		if (holder instanceof View) return (View) holder;
		// RecyclerView.ViewHolder declares the row root as "itemView"; holder subclasses may also
		// keep other View references (e.g. the parent ScrollControlRecyclerView), so prefer it.
		for (Class<?> current = holder.getClass(); current != null && current != Object.class; current = current.getSuperclass()) {
			try {
				final Field field = current.getDeclaredField("itemView");
				if (View.class.isAssignableFrom(field.getType())) {
					field.setAccessible(true);
					final Object value = field.get(holder);
					if (value instanceof View) return (View) value;
				}
			} catch (NoSuchFieldException ignored) {}
			catch (Throwable ignored) {}
		}
		for (Class<?> current = holder.getClass(); current != null && current != Object.class; current = current.getSuperclass()) {
			for (Field field : current.getDeclaredFields()) {
				if (!View.class.isAssignableFrom(field.getType())) continue;
				try {
					field.setAccessible(true);
					final Object value = field.get(holder);
					if (value instanceof View) return (View) value;
				} catch (Throwable ignored) {}
			}
		}
		return null;
	}

	private static Object findMsg(XC_MethodHook.MethodHookParam param, Class<?> msgClass, Field adapterField, Object adapter) {
		try {
			if (param.args.length > 1 && param.args[1] != null) {
				final Object found = findMsgRecursive(param.args[1], msgClass, 2);
				if (found != null) return found;
			}
			if (adapterField != null && param.args.length > 2 && param.args[2] instanceof Integer) {
				final Object dataAdapter = adapterField.get(adapter);
				if (dataAdapter != null) {
					for (Method m : dataAdapter.getClass().getMethods()) {
						if (!"getItem".equals(m.getName()) || m.getParameterCount() != 1 || m.getParameterTypes()[0] != int.class) continue;
						return m.invoke(dataAdapter, param.args[2]);
					}
				}
			}
		} catch (Throwable ignored) {}
		return null;
	}

	private static Object findMsgRecursive(Object value, Class<?> msgClass, int depth) {
		if (value == null) return null;
		if (msgClass.isInstance(value)) return value;
		if (depth <= 0) return null;
		for (Class<?> current = value.getClass(); current != null && current != Object.class; current = current.getSuperclass()) {
			for (Field field : current.getDeclaredFields()) {
				if (field.getType().isPrimitive()) continue;
				try {
					field.setAccessible(true);
					final Object found = findMsgRecursive(field.get(value), msgClass, depth - 1);
					if (found != null) return found;
				} catch (Throwable ignored) {}
			}
		}
		return null;
	}
}
