package dev.jason.gboardpatches.extension.vietextras;

import android.content.Context;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Keeps Gboard's emoji, GIF and sticker panels as high as the letter keyboard.
 *
 * <p>Works on view sizes alone, since Gboard has no switch for this. If a panel does not follow,
 * its sizes are put back and it is left alone from then on.
 */
final class PanelHeight {
    private static final int MAX_ATTEMPTS = 3;

    private static final class Change {
        final WeakReference<View> view;
        final int height;
        final int minimum;

        Change(View view) {
            this.view = new WeakReference<>(view);
            height = view.getLayoutParams().height;
            minimum = view.getMinimumHeight();
        }
    }

    private static final class Panel {
        final List<Change> changes = new ArrayList<>();
        int attempts;
        boolean hopeless;
        /** Size and place at which nothing had to change. */
        int fineHeight = -1;
        int fineY;
        int fineLetters;
    }

    private static final Map<View, Panel> PANELS = new WeakHashMap<>();
    private static final int[] PLACE = new int[2];

    /** Heights as Gboard calculated them, before {@link #limit}. */
    private static final Map<View, Integer> TARGETS = new WeakHashMap<>();

    private PanelHeight() {
    }

    static Integer target(View view) {
        return TARGETS.get(view);
    }

    /** Where Gboard calculates how high a key area should be: no higher than the letters. */
    static int limit(View view, int height) {
        if (Looper.myLooper() != Looper.getMainLooper() || !KeyboardHost.isUnlocked()) return height;
        if (height < KeyboardHost.dp(view, 130)) return height;
        TARGETS.put(view, height);
        Context context = view.getContext();
        if (!KeyLayoutReader.hasList(view) || !ExtrasSettings.equalPanels(context)
                || !KeyboardHost.has(context, ExtrasSettings.FEATURE_STICKERS)) {
            return height;
        }
        int letters = KeyboardHost.lettersTarget(context);
        return letters < KeyboardHost.dp(view, 130) ? height : Math.min(height, letters);
    }

    /** Before a frame is drawn. True if sizes changed, so this frame should be skipped. */
    static boolean onPreDraw(View view) {
        KeyboardHost.Frame letters = KeyboardHost.letterFrame(view);
        if (letters == null || letters.width != view.getWidth()
                || !ExtrasSettings.equalPanels(view.getContext())) {
            return false;
        }
        Panel panel = PANELS.get(view);
        if (panel != null && panel.hopeless) return false;
        view.getLocationInWindow(PLACE);
        int y = view.getRootView().getHeight() - PLACE[1];
        if (panel != null && panel.fineHeight == view.getHeight() && panel.fineY == y
                && panel.fineLetters == letters.height()) {
            return false;
        }
        int top = KeyboardHost.keyboardTop(view);
        if (top < 0) return false;
        int excess = letters.top - top;
        if (panel != null && !panel.changes.isEmpty() && panel.fineLetters != letters.height()
                && panel.attempts == 0 && excess < -KeyboardHost.dp(view, 12)) {
            // The letters have become higher, so start again from Gboard's own sizes.
            restore(panel);
            panel.fineLetters = letters.height();
            return true;
        }
        if (excess <= KeyboardHost.dp(view, 6)) {
            if (panel == null) PANELS.put(view, panel = new Panel());
            if (panel.attempts > 0) Diagnostics.panel(view, "fits after " + panel.attempts);
            panel.attempts = 0;
            panel.fineHeight = view.getHeight();
            panel.fineY = y;
            panel.fineLetters = letters.height();
            return false;
        }
        if (panel == null) PANELS.put(view, panel = new Panel());
        if (panel.attempts >= MAX_ATTEMPTS || view.getHeight() - excess < letters.height() / 3) {
            Log.i(KeyboardHost.TAG, "Panel keeps its height: " + view.getClass().getName());
            Diagnostics.panel(view, "refused, still " + excess + " too high");
            restore(panel);
            panel.hopeless = true;
            return true;
        }
        if (panel.attempts++ == 0) Diagnostics.panel(view, excess + " too high");
        int screen = view.getResources().getDisplayMetrics().heightPixels;
        shrinkInside(view, view.getHeight() / 2, excess, panel);
        setHeight(view, view.getHeight() - excess, panel);
        for (View parent = parent(view); parent != null; parent = parent(parent)) {
            if (parent.getLayoutParams() == null
                    || parent.getHeight() >= screen * 0.95f) {
                break;
            }
            int height = parent.getLayoutParams().height;
            if (height > 0 || parent.getMinimumHeight() > parent.getHeight() - excess) {
                setHeight(parent, height > 0 ? height - excess : height, panel);
                if (parent.getMinimumHeight() > parent.getHeight() - excess) {
                    parent.setMinimumHeight(parent.getHeight() - excess);
                }
            }
        }
        return true;
    }

    /** Lists and wrappers with a height of their own would otherwise push the bottom row out. */
    private static void shrinkInside(View view, int atLeast, int excess, Panel panel) {
        if (!(view instanceof ViewGroup)) return;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child.getHeight() < atLeast || child.getLayoutParams() == null) continue;
            int height = child.getLayoutParams().height;
            if (height > 0) setHeight(child, Math.max(1, height - excess), panel);
            // The rows of a list are not ours to resize.
            if (!child.canScrollVertically(1) && !child.canScrollVertically(-1)) {
                shrinkInside(child, atLeast, excess, panel);
            }
        }
    }

    private static void setHeight(View view, int height, Panel panel) {
        boolean known = false;
        for (Change change : panel.changes) known |= change.view.get() == view;
        if (!known) panel.changes.add(new Change(view));
        view.getLayoutParams().height = height;
        if (height > 0 && view.getMinimumHeight() > height) view.setMinimumHeight(height);
        view.requestLayout();
    }

    private static void restore(Panel panel) {
        for (Change change : panel.changes) {
            View view = change.view.get();
            if (view == null || view.getLayoutParams() == null) continue;
            view.getLayoutParams().height = change.height;
            view.setMinimumHeight(change.minimum);
            view.requestLayout();
        }
        panel.changes.clear();
        panel.attempts = 0;
        panel.fineHeight = -1;
    }

    private static View parent(View view) {
        return view.getParent() instanceof View ? (View) view.getParent() : null;
    }
}
