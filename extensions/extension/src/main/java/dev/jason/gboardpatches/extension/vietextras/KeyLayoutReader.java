package dev.jason.gboardpatches.extension.vietextras;

import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/**
 * Finds where the letters a-z are on Gboard's key area. How a key's letter is found follows
 * GinType's MultiGlide (github.com/srwi/GinType, GPLv3).
 */
final class KeyLayoutReader {
    private static Field keyDefinition;
    private static List<Field> labelLists;

    private KeyLayoutReader() {
    }

    /** Ordinary keys to type on, whatever is printed on them, and not a list of things to pick. */
    static boolean hasTypingKeys(View keyboard) {
        return countKeys(keyboard) >= 26;
    }

    /** A list to scroll through, as in the emoji, GIF, sticker and clipboard panels. */
    static boolean hasList(View keyboard) {
        return countKeys(keyboard) < 0;
    }

    /** Far below zero if there is a list. */
    private static int countKeys(View view) {
        if (view.getVisibility() != View.VISIBLE) return 0;
        for (Class<?> c = view.getClass(); c != null && c != View.class; c = c.getSuperclass()) {
            String name = c.getSimpleName();
            if (name.equals("RecyclerView") || name.equals("ViewPager")
                    || name.equals("ViewPager2")) {
                return -1000;
            }
            if (name.equals("SoftKeyView")) return view.getWidth() > 0 ? 1 : 0;
        }
        int count = 0;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) count += countKeys(group.getChildAt(i));
        }
        return count;
    }

    /** Null unless all 26 letters are on the keyboard. */
    static TelexDecoder.Layout read(View keyboard) {
        if (!(keyboard instanceof ViewGroup)) return null;
        TelexDecoder.Layout layout = new TelexDecoder.Layout();
        boolean[] seen = new boolean[26];
        collect((ViewGroup) keyboard, 0, 0, layout, seen);
        int count = 0;
        for (boolean letter : seen) if (letter) count++;
        if (count < 26) return null;
        layout.keyWidth /= count;
        layout.keyHeight /= count;
        return layout;
    }

    private static void collect(ViewGroup group, float left, float top,
            TelexDecoder.Layout layout, boolean[] seen) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE) continue;
            float x = left + child.getX() - group.getScrollX();
            float y = top + child.getY() - group.getScrollY();
            if (child.getClass().getName().endsWith("SoftKeyView")) {
                if (!layout.vietnamese) layout.vietnamese = saysVietnamese(child);
                int letter = letter(child) - 'a';
                if (letter < 0 || letter > 25 || seen[letter] || child.getWidth() <= 0) continue;
                seen[letter] = true;
                layout.x[letter] = x + child.getWidth() / 2f;
                layout.y[letter] = y + child.getHeight() / 2f;
                layout.keyWidth += child.getWidth();
                layout.keyHeight += child.getHeight();
            } else if (child instanceof ViewGroup) {
                collect((ViewGroup) child, x, y, layout, seen);
            }
        }
    }

    /** "Tiếng Việt" on the space bar. */
    private static boolean saysVietnamese(View key) {
        if (key.getWidth() < key.getHeight() * 1.5f || !(key instanceof ViewGroup)) return false;
        ViewGroup group = (ViewGroup) key;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child instanceof TextView && child.getVisibility() == View.VISIBLE
                    && String.valueOf(((TextView) child).getText()).contains("Việt")) {
                return true;
            }
        }
        return false;
    }

    private static char letter(View key) {
        try {
            char found = fromDefinition(key);
            if (found != 0) return found;
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // Fall through to what is on screen.
        }
        if (key instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) key;
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (child instanceof TextView && child.getVisibility() == View.VISIBLE) {
                    char found = single(((TextView) child).getText());
                    if (found != 0) return found;
                }
            }
        }
        return single(key.getContentDescription());
    }

    private static char fromDefinition(View key) throws ReflectiveOperationException {
        if (keyDefinition == null) {
            for (Class<?> c = key.getClass(); c != View.class && keyDefinition == null;
                    c = c.getSuperclass()) {
                for (Field field : c.getDeclaredFields()) {
                    if (field.getType().getName().endsWith("SoftKeyDef")) {
                        field.setAccessible(true);
                        keyDefinition = field;
                        break;
                    }
                }
            }
            if (keyDefinition == null) return 0;
        }
        Object definition = keyDefinition.get(key);
        if (definition == null) return 0;
        if (labelLists == null) {
            List<Field> lists = new ArrayList<>();
            for (Field field : definition.getClass().getDeclaredFields()) {
                if (!List.class.isAssignableFrom(field.getType())) continue;
                field.setAccessible(true);
                // "i" holds the main labels in the supported versions.
                lists.add("i".equals(field.getName()) ? 0 : lists.size(), field);
            }
            labelLists = lists;
        }
        for (Field field : labelLists) {
            Object value = field.get(definition);
            if (!(value instanceof List)) continue;
            for (Object label : (List<?>) value) {
                char found = label instanceof CharSequence ? single((CharSequence) label) : 0;
                if (found != 0) return found;
            }
        }
        return 0;
    }

    private static char single(CharSequence text) {
        if (text == null || text.length() != 1) return 0;
        char c = Character.toLowerCase(text.charAt(0));
        return c >= 'a' && c <= 'z' ? c : 0;
    }
}
