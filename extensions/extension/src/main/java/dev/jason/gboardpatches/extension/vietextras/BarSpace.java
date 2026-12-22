package dev.jason.gboardpatches.extension.vietextras;

import android.view.View;
import android.view.ViewGroup;

/**
 * Frees some space in front of a bar whose layout belongs to Gboard. Gboard may ignore or undo any
 * change, so every way is measured, and the next one is tried if the bar has not moved. The last
 * one changes nothing: there is room at the end of the search field before the bar.
 */
final class BarSpace {
    private static final int MARGIN = 0;
    private static final int WIDTH = 1;
    private static final int BESIDE = 2;
    private static final int CHECKS = 4;
    private static final int REPAIRS = 4;

    private final View bar;
    private final int size;
    private final int gap;
    private final int left;
    private final int right;
    private final int width;
    private final int lpWidth;
    private final float translation;
    private final int[] place = new int[2];
    private int way = MARGIN;
    private int margin;
    private int checks;
    private int repairs;
    private boolean ready;

    /** Not while the bar is being laid out or drawn, like {@link #check} and {@link #undo}. */
    BarSpace(View bar, int size, int gap) {
        this.bar = bar;
        this.size = size;
        this.gap = gap;
        bar.getLocationInWindow(place);
        left = place[0];
        width = bar.getWidth();
        right = left + width;
        lpWidth = bar.getLayoutParams().width;
        translation = bar.getTranslationX();
        apply();
    }

    private void apply() {
        checks = 0;
        ready = false;
        ViewGroup.LayoutParams params = bar.getLayoutParams();
        if (way == MARGIN && !(params instanceof ViewGroup.MarginLayoutParams)) way = WIDTH;
        if (way == MARGIN) {
            ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) params;
            margin = margins.getMarginStart();
            margins.setMarginStart(margin + size);
            bar.setLayoutParams(margins);
        } else if (way == WIDTH) {
            params.width = width - size;
            bar.setLayoutParams(params);
        } else {
            ready = true;
        }
    }

    void undo() {
        ViewGroup.LayoutParams params = bar.getLayoutParams();
        if (way == MARGIN) {
            ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) params;
            // Gboard may have put its own back already.
            if (margins.getMarginStart() != margin + size) return;
            margins.setMarginStart(margin);
            bar.setLayoutParams(margins);
        } else if (way == WIDTH) {
            params.width = lpWidth;
            bar.setTranslationX(translation);
            bar.setLayoutParams(params);
        }
    }

    /** Some time after a change. True once there is room; until then ask again. */
    boolean check() {
        if (ready) return true;
        if (moved()) {
            ready = true;
        } else if (++checks >= CHECKS) {
            undo();
            way++;
            apply();
        }
        return ready;
    }

    /** Before each frame. False if Gboard has taken the space back. */
    boolean keep() {
        if (way == WIDTH && bar.getWidth() == width - size) {
            bar.getLocationInWindow(place);
            int off = left + size - place[0];
            if (off != 0) bar.setTranslationX(bar.getTranslationX() + off);
        }
        if (!ready || way == BESIDE || bar.getWidth() != width) return true;
        bar.getLocationInWindow(place);
        return Math.abs(place[0] - left) > 3;
    }

    /** After {@link #keep} was false. */
    void repair() {
        if (++repairs > REPAIRS) {
            undo();
            way = BESIDE;
        } else if (way == MARGIN) {
            undo();
            if (repairs > 1) way = WIDTH;
        }
        apply();
    }

    private boolean moved() {
        bar.getLocationInWindow(place);
        return Math.abs(place[0] - left - size) <= 3
                && Math.abs(place[0] + bar.getWidth() - right) <= 3;
    }

    /** Where the button goes, in the window. */
    int buttonLeft() {
        bar.getLocationInWindow(place);
        return place[0] - size - (way == BESIDE ? gap : 0);
    }

    String describe() {
        return (way == MARGIN ? "margin" : way == WIDTH ? "width" : "beside") + (ready ? "" : "?")
                + ", repairs " + repairs;
    }
}
