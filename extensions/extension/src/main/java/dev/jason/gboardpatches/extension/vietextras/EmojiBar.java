package dev.jason.gboardpatches.extension.vietextras;

import android.content.Context;
import android.graphics.Color;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;

import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Sticker button at the start of the emoji panel's category bar, before the recent emoji.
 *
 * <p>{@link BarSpace} makes room for it. Everything is found by size and place, since Gboard's names
 * for it change. If it is not found, the panel stays as it is.
 */
final class EmojiBar {
    private static final int LOOK_MS = 90;
    private static final int LOOKS = 14;
    private static final int CHECK_MS = 40;

    /** Bars without room for the button, as in a narrow floating keyboard. */
    private static final Set<View> FULL = Collections.newSetFromMap(new WeakHashMap<>());

    private static final class Bar {
        /** Width of the place the bar is in. With another one it has to be fitted anew. */
        int width;
        ImageView button;
        ViewGroup host;
        int size;
        BarSpace space;
        /** Not to be seen until there is room for it. */
        boolean repairing;
        boolean settling;
        boolean leaving;
    }

    private static final Map<View, Bar> BARS = new HashMap<>();
    private static final Map<Class<?>, Boolean> EMOJI_CLASSES = new HashMap<>();
    private static final int[] A = new int[2];
    private static final int[] B = new int[2];
    /** Changes with every panel, so that a search for an earlier one ends. */
    private static int session;
    private static long lookedAgain;
    private static ImageView pressed;
    static String status = "not looked for yet";

    private EmojiBar() {
    }

    /** Another key area is shown, or the same one for another text field. Never while drawing. */
    static void show(View keys) {
        session++;
        for (Iterator<Map.Entry<View, Bar>> it = BARS.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<View, Bar> entry = it.next();
            if (!entry.getKey().isAttachedToWindow() && BARS.size() > 2) {
                remove(entry.getKey(), entry.getValue());
                it.remove();
            }
        }
        if (KeyboardHost.isLetters(keys)) return;
        boolean wanted = wanted(keys);
        for (Iterator<Map.Entry<View, Bar>> it = BARS.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<View, Bar> entry = it.next();
            if (!entry.getKey().isAttachedToWindow() || wanted) continue;
            remove(entry.getKey(), entry.getValue());
            it.remove();
        }
        if (wanted) look(keys, session, 0);
        else status = "field takes no pictures, or switched off";
    }

    private static boolean wanted(View keys) {
        EditorInfo info = KeyboardHost.editorInfo(keys);
        return ExtrasSettings.emojiBar(keys.getContext()) && info != null
                && StickerStore.acceptsImages(info.contentMimeTypes);
    }

    /** The bar and the emoji appear a moment after the panel. */
    private static void look(View keys, int current, int looks) {
        if (current != session || !KeyboardHost.isKeyArea(keys)) return;
        if (KeyboardHost.isLetters(keys)) {
            status = "letters";
            return;
        }
        try {
            if (isEmoji(keys)) {
                View strip = findStrip(keys);
                if (strip != null && !FULL.contains(strip)) {
                    Bar bar = BARS.get(strip);
                    if (bar == null) add(strip);
                    else if (bar.repairing) settle(strip, bar);
                    return;
                }
                status = strip == null ? "emoji, but no bar" : "no room beside the bar";
            } else {
                status = "no emoji panel";
            }
        } catch (RuntimeException e) {
            Diagnostics.error("emoji bar", e);
            return;
        }
        if (looks < LOOKS) {
            // Mostly it is there soon. Later on it is not worth many frames.
            KeyboardHost.MAIN.postDelayed(() -> look(keys, current, looks + 1),
                    looks < 6 ? LOOK_MS : LOOK_MS * 3);
        }
    }

    /** From GIF back to emoji it can be a new bar in the same key area. */
    private static void lookAgain(View touched) {
        View keys = KeyboardHost.anchor();
        long now = SystemClock.uptimeMillis();
        if (keys == null || now - lookedAgain < 1000 || keys.getRootView() != touched.getRootView()
                || KeyboardHost.isLetters(keys) || !wanted(keys)) {
            return;
        }
        for (Map.Entry<View, Bar> entry : BARS.entrySet()) {
            if (entry.getKey().isShown()) return;
        }
        lookedAgain = now;
        int current = ++session;
        KeyboardHost.MAIN.postDelayed(() -> look(keys, current, LOOKS - 3), 300);
    }

    /** Everything as Gboard made it, for another mode. Never while drawing. */
    static void removeAll() {
        session++;
        for (Map.Entry<View, Bar> entry : BARS.entrySet()) remove(entry.getKey(), entry.getValue());
        FULL.clear();
        BARS.clear();
        pressed = null;
    }

    /** The keyboard with these views is gone. */
    static void forget() {
        session++;
        BARS.clear();
        pressed = null;
    }

    // Finding

    private static boolean isEmoji(View keys) {
        return hasEmojiClass(keys, new int[]{500}) || countCells(keys, keys.getWidth(), 0) >= 18;
    }

    private static boolean hasEmojiClass(View view, int[] left) {
        if (view.getVisibility() != View.VISIBLE || left[0]-- <= 0) return false;
        Class<?> type = view.getClass();
        Boolean emoji = EMOJI_CLASSES.get(type);
        if (emoji == null) {
            String name = type.getName().toLowerCase(Locale.ROOT);
            emoji = name.contains("emoji") && !name.contains("kitchen");
            EMOJI_CLASSES.put(type, emoji);
        }
        if (emoji) return true;
        if (!(view instanceof ViewGroup)) return false;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            if (hasEmojiClass(group.getChildAt(i), left)) return true;
        }
        return false;
    }

    /** Small squares, 5 to 9 in a row. Stickers and GIFs are larger, emoticons wider. */
    private static int countCells(View view, int width, int depth) {
        if (view.getVisibility() != View.VISIBLE || depth > 12) return 0;
        int w = view.getWidth();
        int h = view.getHeight();
        if (w > width * 0.08f && w < width * 0.205f && Math.abs(w - h) < 0.45f * w) return 1;
        if (!(view instanceof ViewGroup)) return 0;
        ViewGroup group = (ViewGroup) view;
        int count = 0;
        for (int i = 0; i < group.getChildCount(); i++) {
            count += countCells(group.getChildAt(i), width, depth + 1);
        }
        return count;
    }

    /** The row of categories at the top of the keyboard that can be moved sideways. */
    private static View findStrip(View keys) {
        int top = KeyboardHost.toolbarTop(keys);
        View[] best = new View[1];
        findStrip(keys.getRootView(), top, keys.getWidth(), best, 0);
        return best[0];
    }

    private static void findStrip(View view, int top, int width, View[] best, int depth) {
        if (view.getVisibility() != View.VISIBLE || depth > 30 || !(view instanceof ViewGroup)) {
            return;
        }
        ViewGroup group = (ViewGroup) view;
        int height = view.getHeight();
        if (height >= KeyboardHost.dp(view, 24) && height <= KeyboardHost.dp(view, 72)
                && view.getWidth() >= width * 0.3f && isScroller(view)) {
            view.getLocationInWindow(A);
            int middle = A[1] + height / 2;
            if (middle > top && middle < top + KeyboardHost.dp(view, 72)) {
                int items = items(group).getChildCount();
                if (items >= 4 && (best[0] == null
                        || items > items((ViewGroup) best[0]).getChildCount())) {
                    best[0] = view;
                }
                return;
            }
        }
        for (int i = 0; i < group.getChildCount(); i++) {
            findStrip(group.getChildAt(i), top, width, best, depth + 1);
        }
    }

    private static boolean isScroller(View view) {
        if (view instanceof HorizontalScrollView || view.canScrollHorizontally(1)
                || view.canScrollHorizontally(-1)) {
            return true;
        }
        for (Class<?> c = view.getClass(); c != null && c != View.class; c = c.getSuperclass()) {
            if (c.getSimpleName().equals("RecyclerView")) return true;
        }
        return false;
    }

    /** The view that holds the single icons. */
    private static ViewGroup items(ViewGroup strip) {
        ViewGroup group = strip;
        while (group.getChildCount() == 1 && group.getChildAt(0) instanceof ViewGroup) {
            group = (ViewGroup) group.getChildAt(0);
        }
        return group;
    }

    /** From one icon to the next. */
    private static int pitch(View strip) {
        ViewGroup items = items((ViewGroup) strip);
        int min = KeyboardHost.dp(strip, 26);
        int max = KeyboardHost.dp(strip, 60);
        int distance = Math.abs(items.getChildAt(2).getLeft() - items.getChildAt(1).getLeft());
        if (distance >= min && distance <= max) return distance;
        int width = items.getChildAt(1).getWidth();
        return width >= min && width <= max ? width : KeyboardHost.dp(strip, 32);
    }

    // Adding

    private static void add(View strip) {
        Bar bar = new Bar();
        bar.host = host(strip);
        if (bar.host == null) {
            status = "no place for the button in " + strip.getClass().getName();
            return;
        }
        Context context = strip.getContext();
        KeyboardTheme theme = KeyboardTheme.current(context);
        bar.size = pitch(strip);
        bar.button = PanelIcons.button(context, PanelIcons.glyph(PanelIcons.STICKER_FILLED,
                        KeyboardTheme.withAlpha(theme.text, 120), KeyboardHost.dp(strip, 17)),
                Color.TRANSPARENT, KeyboardTheme.withAlpha(theme.text, 40), "Sticker",
                v -> KeyboardHost.attempt("sticker button", StickerPanel::openSoon));
        // Constraint layouts insist on ids.
        bar.button.setId(View.generateViewId());
        bar.host.addView(bar.button, new ViewGroup.LayoutParams(bar.size, bar.size));
        bar.button.setVisibility(View.INVISIBLE);
        BARS.put(strip, bar);
        bar.width = bar.host.getWidth();
        int gap = KeyboardHost.dp(strip, 6);
        View holder = KeyboardParts.holder(strip);
        bar.space = new BarSpace(strip, holder == null ? strip.getRootView() : holder,
                bar.size, gap, hasRoomBeside(strip, bar.size, gap));
        settle(strip, bar);
    }

    /** The button shows once there is room for it. */
    private static void settle(View strip, Bar bar) {
        bar.repairing = true;
        // One chain of checks is enough.
        if (bar.settling) return;
        bar.settling = true;
        KeyboardHost.MAIN.postDelayed(() -> KeyboardHost.attempt("emoji bar", () -> {
            bar.settling = false;
            if (BARS.get(strip) != bar || !strip.isAttachedToWindow()) return;
            boolean ready = bar.space.check();
            status = "in " + strip.getClass().getName() + " / " + bar.host.getClass().getName()
                    + ", size " + bar.size + ", " + bar.space.describe();
            if (bar.space.failed()) {
                remove(strip, bar);
                BARS.remove(strip);
                FULL.add(strip);
            } else if (ready) {
                bar.repairing = false;
                strip.invalidate();
            } else {
                settle(strip, bar);
            }
        }), CHECK_MS);
    }

    /** Before the bar there is a wide search field, or nothing. A small button would be covered. */
    private static boolean hasRoomBeside(View strip, int size, int gap) {
        strip.getLocationInWindow(A);
        int x = A[0] - gap - size / 2;
        if (x - size / 2 < 0) return false;
        int y = A[1] + strip.getHeight() / 2;
        View under = strip.getRootView();
        for (boolean deeper = true; deeper; ) {
            deeper = false;
            if (!(under instanceof ViewGroup)) break;
            ViewGroup group = (ViewGroup) under;
            for (int i = group.getChildCount() - 1; i >= 0 && !deeper; i--) {
                View child = group.getChildAt(i);
                if (child.getVisibility() != View.VISIBLE || child.getAlpha() < 0.05f) continue;
                child.getLocationInWindow(B);
                if (x >= B[0] && y >= B[1] && x < B[0] + child.getWidth()
                        && y < B[1] + child.getHeight()) {
                    under = child;
                    deeper = true;
                }
            }
        }
        // The icon within a search field is small, but the field around it is not.
        for (View up = under; up != null && up.getHeight() <= strip.getHeight() * 1.5f;
                up = KeyboardParts.parent(up)) {
            if (up.getWidth() >= size * 2.2f) return true;
            if (up.isClickable()) return false;
        }
        return true;
    }

    private static void remove(View strip, Bar bar) {
        bar.host.removeView(bar.button);
        bar.space.undo();
    }

    /** Something around the bar that lets its children be placed freely. */
    private static ViewGroup host(View strip) {
        ViewGroup fallback = null;
        View view = strip;
        while (view.getParent() instanceof ViewGroup) {
            ViewGroup parent = (ViewGroup) view.getParent();
            if (parent.getHeight() > KeyboardHost.dp(strip, 130)
                    || parent.getClass().getSimpleName().endsWith("Holder")) {
                break;
            }
            if (parent instanceof FrameLayout && !(parent instanceof HorizontalScrollView)) {
                return parent;
            }
            if (fallback == null && !(parent instanceof LinearLayout) && !isScroller(parent)) {
                fallback = parent;
            }
            view = parent;
        }
        return fallback;
    }

    // Following

    /** Before each frame: the bar moves and hides when the search field opens. */
    static void onFrame() {
        for (Map.Entry<View, Bar> entry : BARS.entrySet()) sync(entry.getKey(), entry.getValue());
    }

    private static void sync(View strip, Bar bar) {
        if (!strip.isAttachedToWindow() || !bar.button.isAttachedToWindow()) return;
        if (strip.isShown() && bar.host.getWidth() > 0 && bar.width != bar.host.getWidth()) {
            bar.button.setVisibility(View.INVISIBLE);
            if (bar.leaving) return;
            bar.leaving = true;
            KeyboardHost.MAIN.post(() -> KeyboardHost.attempt("emoji bar", () -> {
                if (BARS.get(strip) != bar) return;
                remove(strip, bar);
                BARS.remove(strip);
                View keys = KeyboardHost.anchor();
                if (keys == null) return;
                // After the bar has been laid out without the button.
                int current = ++session;
                KeyboardHost.MAIN.postDelayed(() -> look(keys, current, LOOKS - 4), LOOK_MS);
            }));
            return;
        }
        boolean shown = strip.isShown() && strip.getWidth() > bar.size * 2;
        if (shown && !bar.space.keep() && !bar.repairing) {
            bar.repairing = true;
            KeyboardHost.MAIN.post(() -> KeyboardHost.attempt("emoji bar", () -> {
                if (BARS.get(strip) != bar) return;
                bar.space.repair();
                settle(strip, bar);
            }));
        }
        boolean visible = shown && !bar.repairing;
        int wanted = visible ? View.VISIBLE : View.INVISIBLE;
        if (bar.button.getVisibility() != wanted) bar.button.setVisibility(wanted);
        if (!visible) return;
        strip.getLocationInWindow(A);
        bar.host.getLocationInWindow(B);
        float x = bar.space.buttonLeft() - B[0];
        float y = A[1] - B[1] + (strip.getHeight() - bar.size) / 2f;
        if (bar.button.getX() != x) bar.button.setX(x);
        if (bar.button.getY() != y) bar.button.setY(y);
        if (bar.button.getAlpha() != strip.getAlpha()) bar.button.setAlpha(strip.getAlpha());
    }

    /** Gboard handles all touches on its toolbar itself, so take ours first. True if it was. */
    static boolean onTouch(View view, MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            pressed = null;
            for (Bar bar : BARS.values()) if (isOn(bar.button, view, event)) pressed = bar.button;
            if (pressed == null) {
                lookAgain(view);
                return false;
            }
            pressed.setPressed(true);
            return true;
        }
        if (pressed == null) return false;
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            ImageView button = pressed;
            pressed = null;
            button.setPressed(false);
            if (action == MotionEvent.ACTION_UP && isOn(button, view, event)) button.performClick();
        }
        return true;
    }

    private static boolean isOn(View button, View view, MotionEvent event) {
        if (!button.isShown() || button.getRootView() != view.getRootView()) return false;
        view.getLocationInWindow(A);
        button.getLocationInWindow(B);
        float x = A[0] + event.getX() - B[0];
        float y = A[1] + event.getY() - B[1];
        return x >= 0 && y >= 0 && x < button.getWidth() && y < button.getHeight();
    }
}
