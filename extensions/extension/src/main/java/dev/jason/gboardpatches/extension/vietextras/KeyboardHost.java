package dev.jason.gboardpatches.extension.vietextras;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.inputmethodservice.InputMethodService;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.TextView;
import android.widget.Toast;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntConsumer;

import dev.jason.gboardpatches.extension.settings.GboardPatchesFeatureAvailability;
import dev.jason.gboardpatches.extension.settings.GboardPatchesSettings;

/** Tracks the visible key area and provides popup helpers. Main thread only. */
final class KeyboardHost {
    static final String TAG = "GboardVietExtras";
    static final int STRIP_DP = 44;
    static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static WeakReference<View> anchorRef = new WeakReference<>(null);
    private static WeakReference<InputMethodService> serviceRef = new WeakReference<>(null);
    private static final int SAMPLE_MS = 350;
    private static final int SAMPLE_TRIES = 8;
    private static final String KEY_LETTERS = "letters_";

    private static Frame letters;
    /** From an earlier run, so good enough until the letters have been seen again. */
    private static boolean lettersFromDisk;
    /** Size and place of the keys that {@link #letters} was measured with. */
    private static int seenHeight;
    private static int seenY;
    /** What Gboard calculated as the height of the letter keys. */
    private static int lettersTarget;
    private static int sampleTries;
    private static Watcher watcher;
    /** Until when a feature counts as missing; MAX_VALUE for one that is there. */
    private static final Map<String, Long> FEATURES = new ConcurrentHashMap<>();
    private static final Map<Class<?>, Boolean> KEYBOARD_CLASSES = new HashMap<>();
    /** Nothing here can work before the first unlock after a restart: no settings, no stickers. */
    private static boolean unlocked;
    private static final List<View> FOUND = new ArrayList<>();
    private static final Set<View> SHOWN_BEFORE =
            Collections.newSetFromMap(new WeakHashMap<>());
    private static WeakReference<View> picked = new WeakReference<>(null);
    /** When to look at a view again; MAX_VALUE once it was found to have letters. */
    private static final Map<View, Long> LETTERS = new WeakHashMap<>();
    private static final Runnable SAMPLE = KeyboardHost::sampleTheme;
    private static EditorInfo shownFor;
    private static boolean updateQueued;
    private static PopupWindow chips;
    private static final Runnable HIDE_CHIPS = KeyboardHost::hideChips;

    /** Where the keyboard is in its window: toolbar from top to keysTop, keys down to bottom. */
    static final class Frame {
        final int x;
        final int width;
        final int top;
        final int keysTop;
        final int bottom;
        /** Height of the window all of this was measured in. */
        final int window;

        Frame(int x, int width, int top, int keysTop, int bottom, int window) {
            this.x = x;
            this.width = width;
            this.top = top;
            this.keysTop = keysTop;
            this.bottom = bottom;
            this.window = window;
        }

        /** The keyboard stays at the bottom, also when its window grows or shrinks. */
        Frame inWindowOf(View view) {
            int now = view.getRootView().getHeight();
            int by = now - window;
            return now <= 0 || by == 0 ? this
                    : new Frame(x, width, top + by, keysTop + by, bottom + by, now);
        }

        int height() {
            return bottom - top;
        }
    }

    private KeyboardHost() {
    }

    static View anchor() {
        return anchorRef.get();
    }

    /** The letter keyboard as last seen, also while a menu or another panel covers it. */
    static Frame frame() {
        View anchor = anchor();
        if (anchor != null && isKeyArea(anchor)) {
            if (isLetters(anchor)) seeLetters(anchor);
            else if (letterFrame(anchor) == null) return measure(anchor);
        }
        return letters == null || anchor == null ? letters : letters.inWindowOf(anchor);
    }

    /** The letter keyboard in the window of this view, or null if it has never been seen. */
    static Frame letterFrame(View view) {
        if (letters == null || letters.width != view.getWidth()) {
            Frame saved = loadLetters(view);
            if (saved == null) return null;
            letters = saved;
            lettersFromDisk = true;
        }
        return letters.inWindowOf(view);
    }

    /** Height Gboard gives the letter keys on a screen this wide, or 0 if not known yet. */
    static int lettersTarget(Context context) {
        if (letters == null) {
            try {
                String[] saved = ExtrasSettings.prefs(context).getString(KEY_LETTERS
                        + context.getResources().getDisplayMetrics().widthPixels, "").split(",");
                return saved.length == 5 ? Integer.parseInt(saved[4]) : 0;
            } catch (RuntimeException e) {
                return 0;
            }
        }
        return letters.width == context.getResources().getDisplayMetrics().widthPixels
                ? lettersTarget : 0;
    }

    /** Cheap if nothing moved. True if there was something new. */
    private static boolean seeLetters(View keys) {
        int[] origin = new int[2];
        keys.getLocationInWindow(origin);
        int y = keys.getRootView().getHeight() - origin[1];
        if (letters != null && !lettersFromDisk && letters.width == keys.getWidth()
                && seenHeight == keys.getHeight() && seenY == y) {
            return false;
        }
        letters = measure(keys);
        lettersFromDisk = false;
        seenHeight = keys.getHeight();
        seenY = y;
        Integer target = PanelHeight.target(keys);
        lettersTarget = target == null ? letters.bottom - letters.keysTop : target;
        ExtrasSettings.prefs(keys.getContext()).edit().putString(KEY_LETTERS + letters.width,
                letters.x + "," + (letters.window - letters.top) + ","
                        + (letters.window - letters.keysTop) + ","
                        + (letters.window - letters.bottom) + "," + lettersTarget).apply();
        return true;
    }

    private static Frame loadLetters(View view) {
        try {
            String[] saved = ExtrasSettings.prefs(view.getContext())
                    .getString(KEY_LETTERS + view.getWidth(), "").split(",");
            if (saved.length != 5) return null;
            int window = view.getRootView().getHeight();
            lettersTarget = Integer.parseInt(saved[4]);
            return new Frame(Integer.parseInt(saved[0]), view.getWidth(),
                    window - Integer.parseInt(saved[1]), window - Integer.parseInt(saved[2]),
                    window - Integer.parseInt(saved[3]), window);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Emoji and sticker panels are key areas too, but have other sizes and colors. */
    static boolean isLetters(View view) {
        long now = SystemClock.uptimeMillis();
        Long checked = LETTERS.get(view);
        if (checked != null && (checked == Long.MAX_VALUE || now < checked)) {
            return checked == Long.MAX_VALUE;
        }
        boolean list = KeyLayoutReader.hasList(view);
        boolean result = !list
                && (KeyLayoutReader.read(view) != null || KeyLayoutReader.hasTypingKeys(view));
        // The keys get their letters a moment after the view shows up, so ask again soon. A panel
        // with a list stays one, and going through all its emoji would cost frames.
        LETTERS.put(view, result ? Long.MAX_VALUE : now + (list ? 5000 : 50));
        return result;
    }

    /** Top of the whole keyboard in its window, the number apps get too; -1 if unknown. */
    static int keyboardTop(View keys) {
        InputMethodService service = service(keys);
        if (service == null) service = lastService();
        if (service == null) return -1;
        InputMethodService.Insets insets = new InputMethodService.Insets();
        try {
            service.onComputeInsets(insets);
        } catch (RuntimeException e) {
            Log.w(TAG, "Keyboard height unknown", e);
            return -1;
        }
        int[] origin = new int[2];
        keys.getLocationInWindow(origin);
        int toolbar = origin[1] - insets.contentTopInsets;
        return toolbar >= 0 && toolbar <= dp(keys, 200) ? insets.contentTopInsets : -1;
    }

    static Frame measure(View keys) {
        int[] origin = new int[2];
        keys.getLocationInWindow(origin);
        int top = keyboardTop(keys);
        int toolbar = top < 0 ? 0 : origin[1] - top;
        if (toolbar < dp(keys, 24)) toolbar = dp(keys, STRIP_DP);
        // Search results can make the toolbar higher for a while.
        if (letters != null && !lettersFromDisk && letters.width == keys.getWidth()
                && seenHeight == keys.getHeight()) {
            toolbar = Math.min(toolbar, letters.keysTop - letters.top);
        }
        return new Frame(origin[0], keys.getWidth(), origin[1] - toolbar, origin[1],
                origin[1] + keys.getHeight(), keys.getRootView().getHeight());
    }

    private static void sampleTheme() {
        try {
            View anchor = anchor();
            InputMethodService service = lastService();
            if (anchor == null || service == null || !isKeyArea(anchor)) return;
            if (isLetters(anchor)) {
                KeyboardTheme.sample(anchor, service, frame());
            } else if (++sampleTries < SAMPLE_TRIES) {
                MAIN.postDelayed(SAMPLE, SAMPLE_MS);
            }
        } catch (Throwable t) {
            Diagnostics.error("sampleTheme", t);
        }
    }

    static boolean isUnlocked() {
        return unlocked;
    }

    static InputMethodService lastService() {
        return serviceRef.get();
    }

    /** Any view of the keyboard leads to its service, and from there to everything on screen. */
    static void watch(View view) {
        InputMethodService service = service(view);
        if (service != null) watch(service);
    }

    static void watch(InputMethodService service) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            MAIN.post(() -> watch(service));
            return;
        }
        if (!unlocked && !GboardPatchesSettings.isUserUnlocked(service)) return;
        unlocked = true;
        if (service.getWindow() == null || service.getWindow().getWindow() == null) return;
        View window = service.getWindow().getWindow().getDecorView();
        if (watcher != null && watcher.window == window) return;
        if (watcher != null) watcher.stop();
        serviceRef = new WeakReference<>(service);
        watcher = new Watcher(window);
    }

    /**
     * Looks at the whole keyboard window before each frame. Waiting for single views to report
     * misses some: the letter keyboard does not always come through onFinishInflate.
     */
    private static final class Watcher
            implements View.OnAttachStateChangeListener, ViewTreeObserver.OnPreDrawListener {
        final View window;
        private ViewTreeObserver observer;
        private int emptyFrames;

        Watcher(View window) {
            this.window = window;
            window.addOnAttachStateChangeListener(this);
            if (window.isAttachedToWindow()) onViewAttachedToWindow(window);
        }

        void stop() {
            window.removeOnAttachStateChangeListener(this);
            stopObserving();
            hidden();
            EmojiBar.forget();
        }

        @Override
        public void onViewAttachedToWindow(View v) {
            stopObserving();
            observer = v.getViewTreeObserver();
            observer.addOnPreDrawListener(this);
        }

        @Override
        public void onViewDetachedFromWindow(View v) {
            stopObserving();
            hidden();
        }

        private void stopObserving() {
            if (observer != null && observer.isAlive()) observer.removeOnPreDrawListener(this);
            observer = null;
        }

        @Override
        public boolean onPreDraw() {
            try {
                View anchor = anchorRef.get();
                View view = keyArea(window);
                if (view == null) {
                    if (++emptyFrames == 20) Diagnostics.window(window, "no keys found");
                } else {
                    emptyFrames = 0;
                }
                if (view != null && !isLetters(view)
                        && has(view.getContext(), ExtrasSettings.FEATURE_STICKERS)
                        && PanelHeight.onPreDraw(view)) {
                    return false;
                }
                if (view != null && anchor == view && isLetters(view) && seeLetters(view)) {
                    sampleTries = 0;
                    MAIN.removeCallbacks(SAMPLE);
                    MAIN.postDelayed(SAMPLE, SAMPLE_MS);
                }
                EmojiBar.onFrame();
                boolean stale = anchor != view || view != null && shownFor != editorInfo(view);
                if (stale && !updateQueued) {
                    // Windows must not be added or removed in the middle of a traversal.
                    updateQueued = true;
                    MAIN.post(() -> {
                        updateQueued = false;
                        attempt("update", () -> {
                            View now = picked.get();
                            update(now != null && isKeyArea(now) ? now : null);
                        });
                    });
                }
            } catch (Throwable t) {
                Diagnostics.error("onPreDraw", t);
            }
            return true;
        }
    }

    /**
     * The visible key area: letters, emoji or another panel. While Gboard changes from one to the
     * other both can be there, then the one that came last wins.
     */
    private static View keyArea(View window) {
        FOUND.clear();
        collectKeyAreas(window, 0);
        View before = picked.get();
        if (FOUND.size() == 1 && FOUND.get(0) == before && SHOWN_BEFORE.size() == 1) {
            FOUND.clear();
            return before;
        }
        View result = null;
        for (View view : FOUND) {
            if (result == null || view == before) result = view;
        }
        for (View view : FOUND) {
            if (!SHOWN_BEFORE.contains(view)) result = view;
        }
        SHOWN_BEFORE.clear();
        SHOWN_BEFORE.addAll(FOUND);
        FOUND.clear();
        if (result != before) picked = new WeakReference<>(result);
        return result;
    }

    private static void collectKeyAreas(View view, int depth) {
        if (view.getVisibility() != View.VISIBLE || depth > 25) return;
        if (isSoftKeyboardView(view)) {
            if (isKeyArea(view) && view.getAlpha() > 0.01f) FOUND.add(view);
            return;
        }
        if (view.getHeight() < dp(view, 130) || !(view instanceof ViewGroup)) return;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            collectKeyAreas(group.getChildAt(i), depth + 1);
        }
    }

    private static boolean isSoftKeyboardView(View view) {
        Class<?> type = view.getClass();
        Boolean known = KEYBOARD_CLASSES.get(type);
        if (known == null) {
            known = false;
            for (Class<?> c = type; c != null && c != View.class; c = c.getSuperclass()) {
                if (c.getName().endsWith(".SoftKeyboardView")) known = true;
            }
            KEYBOARD_CLASSES.put(type, known);
        }
        return known;
    }

    /** Null when no keys are on screen. */
    private static void update(View view) {
        View anchor = anchorRef.get();
        if (view == null) {
            if (anchor != null) hidden();
            return;
        }
        EditorInfo info = editorInfo(view);
        if (anchor == view && sameField(shownFor, info)) {
            // Chat apps restart the field after every message and sticker.
            shownFor = info;
            return;
        }
        hidden();
        anchorRef = new WeakReference<>(view);
        shownFor = info;
        InputMethodService service = service(view);
        if (service != null) serviceRef = new WeakReference<>(service);
        // One of these failing must not take the others with it.
        attempt("frame", () -> {
            frame();
            Diagnostics.shown(view);
        });
        // Once the keys have been drawn and Gboard's own animation is over.
        sampleTries = 0;
        MAIN.removeCallbacks(SAMPLE);
        MAIN.postDelayed(SAMPLE, SAMPLE_MS);
        Context context = view.getContext();
        attempt("swipe", () -> {
            if (!has(context, ExtrasSettings.FEATURE_SWIPE)) return;
            if (ExtrasSettings.swipeMode(context) == ExtrasSettings.SWIPE_OFF) return;
            TelexSwipe.preload();
            if (isLetters(view)) TelexSwipe.onLettersShown(view);
        });
        attempt("stickers", () -> {
            if (!has(context, ExtrasSettings.FEATURE_STICKERS)) return;
            StickerAccessPoint.takeOverStickerButton(context);
            EmojiBar.show(view);
        });
        attempt("shake", () -> {
            if (has(context, ExtrasSettings.FEATURE_SHAKE)) ShakeToUndo.onKeyboardShown(view);
        });
    }

    /** A mistake in here must never take the keyboard down. */
    static void attempt(String what, Runnable action) {
        try {
            action.run();
        } catch (Throwable t) {
            Diagnostics.error(what, t);
        }
    }

    static boolean sameField(EditorInfo a, EditorInfo b) {
        return a != null && b != null && a.fieldId == b.fieldId && a.inputType == b.inputType
                && a.packageName != null && a.packageName.equals(b.packageName)
                && Arrays.equals(a.contentMimeTypes, b.contentMimeTypes);
    }

    /** The keyboard comes up for a field, rather than the app restarting the same one. */
    static void inputStarted(InputMethodService service, boolean restarting) {
        watch(service);
        if (restarting || Looper.myLooper() != Looper.getMainLooper()
                || sameField(shownFor, service.getCurrentInputEditorInfo())) {
            return;
        }
        hidden();
        TelexSwipe.forget();
    }

    /** Gboard's window is gone: no panel, and no sensor that drains the battery. */
    static void windowHidden() {
        hidden();
        MAIN.removeCallbacks(SAMPLE);
        TelexSwipe.forget();
    }

    static void hidden() {
        StickerPanel.onKeyboardHidden();
        ShakeToUndo.onKeyboardHidden();
        hideChips();
        shownFor = null;
        anchorRef = new WeakReference<>(null);
    }

    /** Asked for every frame and touch, while finding out is slow. */
    static boolean has(Context context, String feature) {
        Long known = FEATURES.get(feature);
        if (known != null && known == Long.MAX_VALUE) return true;
        long now = SystemClock.uptimeMillis();
        if (known != null && now < known) return false;
        boolean result = GboardPatchesFeatureAvailability.hasFeature(context, feature);
        // "No" is also the answer when the system was too busy, so do not believe it forever.
        FEATURES.put(feature, result ? Long.MAX_VALUE : now + 10_000);
        return result;
    }

    /** The suggestion strip and key popups are SoftKeyboardViews too; only the key area is this big. */
    static boolean isKeyArea(View view) {
        return view.isAttachedToWindow()
                && view.isShown()
                && view.getWindowVisibility() == View.VISIBLE
                && view.getHeight() >= dp(view, 130)
                && view.getWidth() >= view.getResources().getDisplayMetrics().widthPixels * 0.6f;
    }

    static InputMethodService service(View view) {
        for (View current = view; current != null; ) {
            Context context = current.getContext();
            while (context instanceof ContextWrapper) {
                if (context instanceof InputMethodService) return (InputMethodService) context;
                context = ((ContextWrapper) context).getBaseContext();
            }
            ViewParent parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
        return null;
    }

    /**
     * Gboard's own search box, as for emoji and translations, gets the typing now. Words of ours
     * would end up in the app behind it.
     */
    static boolean typesIntoGboard(View keys) {
        Frame normal = letterFrame(keys);
        View field = textField(keys.getRootView(), new int[]{400});
        if (field == null) return false;
        if (field.isFocused()) return true;
        int[] place = new int[2];
        field.getLocationInWindow(place);
        return normal != null && place[1] < normal.top - dp(keys, 8);
    }

    private static View textField(View view, int[] left) {
        if (view.getVisibility() != View.VISIBLE || left[0]-- <= 0) return null;
        if (view instanceof EditText) {
            // One that is there but cannot be seen must not switch swiping off.
            return view.getWidth() > dp(view, 60) && view.getHeight() > dp(view, 16)
                    && view.getAlpha() > 0.1f && view.getGlobalVisibleRect(new Rect()) ? view : null;
        }
        if (!(view instanceof ViewGroup) || isSoftKeyboardView(view) && isKeyArea(view)) return null;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            View found = textField(group.getChildAt(i), left);
            if (found != null) return found;
        }
        return null;
    }

    static EditorInfo editorInfo(View view) {
        InputMethodService service = service(view);
        if (service == null) service = lastService();
        return service == null ? null : service.getCurrentInputEditorInfo();
    }

    /** Ordinary text, so not a password, a number or a terminal. */
    static boolean isPlainText(EditorInfo info) {
        if (info == null) return false;
        if ((info.inputType & InputType.TYPE_MASK_CLASS) != InputType.TYPE_CLASS_TEXT) return false;
        int variation = info.inputType & InputType.TYPE_MASK_VARIATION;
        return variation != InputType.TYPE_TEXT_VARIATION_PASSWORD
                && variation != InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                && variation != InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD;
    }

    // Chips above the keys

    static void showChips(View anchor, List<String> labels, List<String> icons, long durationMs,
            IntConsumer onPick) {
        hideChips();
        Frame frame = frame();
        if (frame == null) return;
        Context context = anchor.getContext();
        KeyboardTheme theme = KeyboardTheme.current(context);
        int height = frame.keysTop - frame.top;
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackgroundColor(theme.background);
        row.setPadding(dp(anchor, 8), 0, dp(anchor, 8), 0);
        int inner = Math.min(height - dp(anchor, 6), dp(anchor, 40));
        for (int i = 0; i < labels.size(); i++) {
            int position = i;
            View.OnClickListener listener = v -> {
                hideChips();
                attempt("chip", () -> onPick.accept(position));
            };
            String icon = icons == null ? null : icons.get(i);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, inner, 1);
            params.setMargins(dp(anchor, 4), 0, dp(anchor, 4), 0);
            if (labels.get(i).isEmpty()) {
                params = new LinearLayout.LayoutParams(inner, inner);
                row.addView(PanelIcons.button(context,
                        PanelIcons.glyph(icon, theme.text, dp(anchor, 22)), theme.key,
                        KeyboardTheme.withAlpha(theme.text, 40), "Đóng", listener), params);
                continue;
            }
            TextView chip = new TextView(context);
            chip.setText(labels.get(i));
            chip.setTextSize(16);
            chip.setSingleLine(true);
            chip.setGravity(Gravity.CENTER);
            chip.setTextColor(theme.text);
            chip.setBackground(rounded(theme.key, inner / 2f));
            chip.setForeground(PanelIcons.ripple(
                    KeyboardTheme.withAlpha(theme.text, 40), inner / 2f));
            chip.setOnClickListener(listener);
            if (icon != null) {
                chip.setCompoundDrawablePadding(dp(anchor, 8));
                chip.setCompoundDrawablesWithIntrinsicBounds(
                        PanelIcons.glyph(icon, theme.text, dp(anchor, 20)), null, null, null);
                chip.setPadding(dp(anchor, 20), 0, dp(anchor, 20), 0);
            }
            row.addView(chip, params);
        }
        PopupWindow popup = popup(row, frame.width, height);
        popup.showAtLocation(anchor, Gravity.TOP | Gravity.LEFT, frame.x, frame.top);
        chips = popup;
        MAIN.postDelayed(HIDE_CHIPS, durationMs);
    }

    static void hideChips() {
        MAIN.removeCallbacks(HIDE_CHIPS);
        dismiss(chips);
        chips = null;
    }

    // Helpers

    static PopupWindow popup(View content, int width, int height) {
        PopupWindow popup = new PopupWindow(content, width, height, false);
        popup.setClippingEnabled(false);
        popup.setTouchable(true);
        popup.setOutsideTouchable(false);
        return popup;
    }

    static void dismiss(PopupWindow popup) {
        try {
            if (popup != null) popup.dismiss();
        } catch (RuntimeException e) {
            Log.w(TAG, "dismiss failed", e);
        }
    }

    static boolean isDark(Context context) {
        return (context.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    static GradientDrawable rounded(int color, float radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(radius);
        return drawable;
    }

    static void toast(Context context, String message) {
        Toast.makeText(context.getApplicationContext(), message, Toast.LENGTH_SHORT).show();
    }

    static int dp(View view, int value) {
        return Math.round(value * view.getResources().getDisplayMetrics().density);
    }
}
