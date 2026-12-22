package dev.jason.gboardpatches.extension.vietextras;

import android.content.Context;
import android.graphics.Color;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;

/**
 * Sticker button at the start of the emoji panel's category bar, before the recent emoji.
 *
 * <p>The bar gets some padding and the button is put there. Everything is found by size and place,
 * since Gboard's names for it change. If it is not found, the panel stays as it is.
 */
final class EmojiBar {
    private static final int LOOK_MS = 90;
    private static final int LOOKS = 22;

    private static final class Bar {
        ImageView button;
        ViewGroup host;
        int size;
        int padding;
        boolean clip;
        int repairs;
    }

    private static final Map<View, Bar> BARS = new HashMap<>();
    private static final int[] A = new int[2];
    private static final int[] B = new int[2];
    /** Changes with every panel, so that a search for an earlier one ends. */
    private static int session;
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
        try {
            if (isEmoji(keys)) {
                View strip = findStrip(keys);
                if (strip != null) {
                    if (!BARS.containsKey(strip)) add(strip);
                    return;
                }
                status = "emoji, but no bar";
            } else {
                status = "no emoji panel";
            }
        } catch (RuntimeException e) {
            Diagnostics.error("emoji bar", e);
            return;
        }
        if (looks < LOOKS) {
            KeyboardHost.MAIN.postDelayed(() -> look(keys, current, looks + 1), LOOK_MS);
        }
    }

    // Finding

    private static boolean isEmoji(View keys) {
        return hasEmojiClass(keys, new int[]{500}) || countCells(keys, keys.getWidth(), 0) >= 18;
    }

    private static boolean hasEmojiClass(View view, int[] left) {
        if (view.getVisibility() != View.VISIBLE || left[0]-- <= 0) return false;
        String name = view.getClass().getName().toLowerCase(Locale.ROOT);
        if (name.contains("emoji") && !name.contains("kitchen")) return true;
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
        int top = KeyboardHost.keyboardTop(keys);
        if (top < 0) {
            keys.getLocationInWindow(A);
            top = A[1] - KeyboardHost.dp(keys, 56);
        }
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
        bar.padding = strip.getPaddingLeft();
        bar.clip = ((ViewGroup) strip).getClipToPadding();
        bar.button = PanelIcons.button(context, PanelIcons.glyph(PanelIcons.STICKER_FILLED,
                        KeyboardTheme.withAlpha(theme.text, 120), KeyboardHost.dp(strip, 17)),
                Color.TRANSPARENT, KeyboardTheme.withAlpha(theme.text, 40), "Sticker",
                v -> StickerPanel.openSoon());
        // Constraint layouts insist on ids.
        bar.button.setId(View.generateViewId());
        bar.host.addView(bar.button, new ViewGroup.LayoutParams(bar.size, bar.size));
        BARS.put(strip, bar);
        makeRoom(strip, bar);
        status = "added to " + strip.getClass().getName() + " in " + bar.host.getClass().getName()
                + ", size " + bar.size;
        sync(strip, bar);
    }

    private static void makeRoom(View strip, Bar bar) {
        boolean atStart = !strip.canScrollHorizontally(-1);
        ((ViewGroup) strip).setClipToPadding(true);
        strip.setPadding(bar.padding + bar.size, strip.getPaddingTop(), strip.getPaddingRight(),
                strip.getPaddingBottom());
        // A list keeps its first item where it was, which is now below the button.
        if (atStart) strip.post(() -> strip.scrollBy(-bar.size, 0));
    }

    private static void remove(View strip, Bar bar) {
        bar.host.removeView(bar.button);
        if (strip.getPaddingLeft() == bar.padding + bar.size) {
            strip.setPadding(bar.padding, strip.getPaddingTop(), strip.getPaddingRight(),
                    strip.getPaddingBottom());
        }
        ((ViewGroup) strip).setClipToPadding(bar.clip);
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
        boolean visible = strip.isShown() && strip.getWidth() > bar.size * 2;
        int wanted = visible ? View.VISIBLE : View.INVISIBLE;
        if (bar.button.getVisibility() != wanted) bar.button.setVisibility(wanted);
        if (!visible) return;
        strip.getLocationInWindow(A);
        bar.host.getLocationInWindow(B);
        float x = A[0] - B[0] + bar.padding;
        float y = A[1] - B[1] + (strip.getHeight() - bar.size) / 2f;
        if (bar.button.getX() != x) bar.button.setX(x);
        if (bar.button.getY() != y) bar.button.setY(y);
        if (bar.button.getAlpha() != strip.getAlpha()) bar.button.setAlpha(strip.getAlpha());
        if (strip.getPaddingLeft() != bar.padding + bar.size && bar.repairs < 5) {
            bar.repairs++;
            KeyboardHost.MAIN.post(() -> {
                if (BARS.get(strip) != bar) return;
                bar.padding = strip.getPaddingLeft();
                makeRoom(strip, bar);
            });
        }
    }

    /** Gboard handles all touches on its toolbar itself, so take ours first. True if it was. */
    static boolean onTouch(View view, MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            pressed = null;
            for (Bar bar : BARS.values()) if (isOn(bar.button, view, event)) pressed = bar.button;
            if (pressed == null) return false;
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
