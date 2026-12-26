package dev.jason.gboardpatches.extension.vietextras;

import android.content.Context;
import android.inputmethodservice.InputMethodService;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.TextView;

import java.util.Collections;
import java.util.List;

/**
 * Offers the result of a sum, or the stickers of a word, in place of the third suggestion. The
 * text is only read once the typing pauses, since that means waiting for the app.
 */
final class TypingHints {
    private static final long PAUSE_MS = 160;
    /** What is offered may be wrong with the next letter already. */
    private static final long RECHECK_MS = 60;
    private static final long SHOW_MS = 8000;
    private static final int LOOK_BACK = 64;
    private static final int MOST_STICKERS = 3;
    /** Width of the buttons at both ends of the suggestions. */
    private static final int END_DP = 48;

    private static final Runnable CHECK = () -> KeyboardHost.attempt("hints", TypingHints::check);
    private static final Runnable HIDE = TypingHints::hide;
    private static PopupWindow popup;
    /** What it was opened for. */
    private static String shown;
    /** Taken or timed out, so not to be offered again until the text changes. */
    private static String over;

    private static int sums;
    private static int stickers;
    private static int taken;

    private TypingHints() {
    }

    static String status(Context context) {
        return "sums " + sums + ", stickers " + stickers + ", taken " + taken + ", words "
                + StickerWords.count(context);
    }

    static void onSelectionUpdated(InputMethodService service, int newStart, int newEnd) {
        KeyboardHost.MAIN.removeCallbacks(CHECK);
        if (newStart != newEnd) {
            hide();
            return;
        }
        // Digits and signs are no letters, so without stickers to offer most typing ends here.
        boolean sum = TelexSwipe.mayHaveEndedWord() && ExtrasSettings.calculator(service);
        if (!sum && !offersStickers(service)) {
            hide();
            return;
        }
        KeyboardHost.MAIN.postDelayed(CHECK, shown == null ? PAUSE_MS : RECHECK_MS);
    }

    private static boolean offersStickers(Context context) {
        return ExtrasSettings.stickerHints(context) && StickerWords.count(context) > 0;
    }

    private static void check() {
        InputMethodService service = KeyboardHost.lastService();
        View keys = KeyboardHost.anchor();
        EditorInfo info = service == null ? null : service.getCurrentInputEditorInfo();
        InputConnection connection = service == null ? null : service.getCurrentInputConnection();
        if (keys == null || connection == null || !KeyboardHost.isPlainText(info)
                || !KeyboardHost.isKeyArea(keys) || !KeyboardHost.isLetters(keys)
                || StickerPanel.isOpen() || KeyboardHost.hasPopup()) {
            hide();
            return;
        }
        CharSequence before = connection.getTextBeforeCursor(LOOK_BACK, 0);
        String text = before == null ? "" : before.toString();
        if (text.equals(over) || text.equals(shown)) return;
        over = null;
        CalcSuggestion.Candidate sum = ExtrasSettings.calculator(service)
                ? CalcSuggestion.fromTextBeforeCursor(text) : null;
        if (sum != null) {
            sums++;
            showSum(service, keys, text, sum);
            return;
        }
        String word = !offersStickers(service) || !StickerStore.acceptsImages(info.contentMimeTypes)
                ? null : StickerWords.find(service, text);
        if (word == null) {
            hide();
            return;
        }
        stickers++;
        showStickers(service, keys, text, word);
    }

    private static void showSum(
            InputMethodService service, View keys, String text, CalcSuggestion.Candidate sum) {
        KeyboardTheme theme = KeyboardTheme.current(keys.getContext());
        TextView result = new TextView(keys.getContext());
        result.setText("= " + sum.getResult());
        result.setTextSize(16);
        result.setSingleLine(true);
        result.setGravity(Gravity.CENTER);
        result.setTextColor(theme.text);
        result.setOnClickListener(v -> {
            done(text);
            if (!endsWith(service, text)) return;
            InputConnection connection = service.getCurrentInputConnection();
            connection.beginBatchEdit();
            try {
                connection.finishComposingText();
                connection.deleteSurroundingText(sum.getDeleteBeforeCursorCount(), 0);
                connection.commitText(sum.getResult(), 1);
            } finally {
                connection.endBatchEdit();
            }
        });
        LinearLayout row = open(keys, text, 1);
        if (row != null) chip(row, result, keys, theme, 1);
    }

    private static void showStickers(
            InputMethodService service, View keys, String text, String word) {
        List<String> ids = StickerWords.stickers(service, word);
        ids = ids.subList(0, Math.min(ids.size(), MOST_STICKERS));
        KeyboardTheme theme = KeyboardTheme.current(keys.getContext());
        LinearLayout row = ids.isEmpty() ? null : open(keys, text, ids.size());
        if (row == null) return;
        for (String id : ids) {
            ImageView picture = new ImageView(keys.getContext());
            int inset = KeyboardHost.dp(keys, 2);
            picture.setPadding(inset, inset, inset, inset);
            picture.setContentDescription("Sticker " + word);
            StickerGrid.show(keys.getContext(), id, picture);
            picture.setOnClickListener(v -> {
                done(text);
                // The sticker says it now.
                StickerPanel.send(id, () -> {
                    if (endsWith(service, text)) {
                        InputConnection connection = service.getCurrentInputConnection();
                        connection.finishComposingText();
                        connection.deleteSurroundingText(StickerWords.length(text, word), 0);
                    }
                });
            });
            chip(row, picture, keys, theme, ids.size());
        }
    }

    private static void done(String text) {
        taken++;
        hide();
        over = text;
    }

    private static boolean endsWith(InputMethodService service, String text) {
        InputConnection connection = service.getCurrentInputConnection();
        CharSequence now = connection == null ? null
                : connection.getTextBeforeCursor(LOOK_BACK, 0);
        return now != null && text.contentEquals(now);
    }

    /** Where the third suggestion is. */
    private static LinearLayout open(View keys, String text, int count) {
        hide();
        KeyboardHost.Frame frame = KeyboardHost.frame();
        if (frame == null) return null;
        int height = frame.keysTop - frame.top;
        int end = KeyboardHost.dp(keys, END_DP);
        int third = (frame.width - 2 * end) / 3;
        int width = Math.min(frame.width - 2 * end, Math.max(third, count * height));
        LinearLayout row = new LinearLayout(keys.getContext());
        row.setGravity(Gravity.CENTER);
        row.setBackgroundColor(KeyboardTheme.current(keys.getContext()).background);
        PopupWindow window = KeyboardHost.popup(row, width, height);
        window.showAtLocation(keys, Gravity.TOP | Gravity.LEFT,
                frame.x + frame.width - end - width, frame.top);
        popup = window;
        shown = text;
        KeyboardHost.MAIN.postDelayed(HIDE, SHOW_MS);
        return row;
    }

    private static void chip(LinearLayout row, View content, View keys, KeyboardTheme theme,
            int count) {
        int height = Math.min(popup.getHeight() - KeyboardHost.dp(keys, 4),
                KeyboardHost.dp(keys, 40));
        float round = height / 2f;
        if (count == 1 && content instanceof TextView) {
            content.setBackground(KeyboardHost.rounded(theme.key, round));
        }
        content.setForeground(PanelIcons.ripple(KeyboardTheme.withAlpha(theme.text, 40), round));
        LinearLayout.LayoutParams place = new LinearLayout.LayoutParams(
                content instanceof TextView ? ViewGroup.LayoutParams.MATCH_PARENT : height, height);
        place.setMargins(KeyboardHost.dp(keys, 2), 0, KeyboardHost.dp(keys, 2), 0);
        row.addView(content, place);
    }

    static void hide() {
        KeyboardHost.MAIN.removeCallbacks(HIDE);
        if (popup != null) KeyboardHost.dismiss(popup);
        popup = null;
        shown = null;
    }

    /** Another field, or no keyboard. */
    static void stop() {
        KeyboardHost.MAIN.removeCallbacks(CHECK);
        over = null;
        hide();
    }
}
