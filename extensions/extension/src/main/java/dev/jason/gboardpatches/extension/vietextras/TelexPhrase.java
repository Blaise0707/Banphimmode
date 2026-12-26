package dev.jason.gboardpatches.extension.vietextras;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Several words in one swipe, with the finger touching the space bar between them.
 *
 * <p>A finger that aims for the bottom row of letters can get onto the space bar as well. So going
 * there only may be the end of a word, and what the words cost decides. Pure Java, so it can be
 * tested off the device.
 */
final class TelexPhrase {
    /** Measured in rows below the bottom row of letters; the middle of the space bar is at 1. */
    private static final float ENTER = 0.42f;
    private static final float LEAVE = 0.3f;
    /** A finger down here did not aim for a letter. */
    private static final float SURELY_SPACE = 0.8f;
    /** This close to the lowest point, the finger is still on its way along the space bar. */
    private static final float FLAT = 0.2f;
    /** Two words cost more than one already. Measured with sentences from chats. */
    private static final float SPLIT_COST = -3f;
    /** For a piece that no word fits. */
    private static final float JUNK_COST = 12f;
    private static final int BEAM = 4;
    private static final int CANDIDATES = 40;

    /** Where the finger was on the space bar. */
    private static final class Cut {
        int in;
        int out;
        float depth;
    }

    /** Words up to a cut, linked backwards. */
    private static final class Path {
        final Path before;
        /** Null for the start and for a piece that is no word. */
        final TelexDecoder.Candidate word;
        final int context;
        final float cost;

        Path(Path before, TelexDecoder.Candidate word, int context, float cost) {
            this.before = before;
            this.word = word;
            this.context = context;
            this.cost = cost;
        }
    }

    private final TelexDecoder.Layout layout;
    private final float zero;
    private final float row;
    private final List<Cut> cuts = new ArrayList<>();
    /** For the start and then for each cut. */
    private final List<List<Path>> paths = new ArrayList<>();
    /** Being on the space bar now. */
    private Cut open;

    TelexPhrase(TelexDecoder.Layout layout) {
        this.layout = layout;
        zero = layout.y['z' - 'a'];
        row = layout.rows();
    }

    /** True if the finger has just come back from the space bar. */
    boolean add(float[] ys, int position) {
        float depth = (ys[position] - zero) / row;
        if (open == null) {
            if (depth < ENTER) return false;
            open = new Cut();
        }
        if (depth > open.depth) open.depth = depth;
        if (depth >= LEAVE) return false;
        close(ys, position);
        cuts.add(open);
        open = null;
        return true;
    }

    private void close(float[] ys, int end) {
        int i = end;
        while ((ys[i] - zero) / row < open.depth - FLAT) i--;
        open.out = i;
        int first = cuts.isEmpty() ? 0 : cuts.get(cuts.size() - 1).out;
        // It can have been a little higher in between.
        for (int j = i; j > first && (ys[j] - zero) / row >= LEAVE; j--) {
            if ((ys[j] - zero) / row >= open.depth - FLAT) i = j;
        }
        open.in = i;
    }

    /** False for a swipe that has stayed on the letters: that is a single word. */
    boolean hasCuts() {
        return !cuts.isEmpty() || open != null;
    }

    /** The words until the last time on the space bar. */
    List<String> soFar(TelexDecoder decoder, float[] xs, float[] ys, String previous) {
        advance(decoder, xs, ys, previous);
        return words(paths.get(cuts.size()).get(0));
    }

    /**
     * All words before the last one, and at the end of the list the candidates for that. Null if
     * nothing fits.
     */
    List<List<String>> finish(TelexDecoder decoder, float[] xs, float[] ys, int count,
            String previous, int limit) {
        advance(decoder, xs, ys, previous);
        List<Path> ends = new ArrayList<>();
        int last = cuts.size();
        if (open != null) {
            // The finger was lifted there: after a space, or below a letter of the bottom row.
            close(ys, count - 1);
            extend(ends, decoder, xs, ys, last, open, count);
        }
        extend(ends, decoder, xs, ys, last, null, count);
        if (ends.isEmpty()) ends.addAll(paths.get(last));
        Collections.sort(ends, (a, b) -> Float.compare(a.cost, b.cost));
        Path best = null;
        for (Path end : ends) {
            Path path = end;
            while (path != null && path.word == null) path = path.before;
            if (path != null) {
                best = path;
                break;
            }
        }
        if (best == null) return null;
        List<List<String>> result = new ArrayList<>();
        List<String> earlier = words(best);
        result.add(new ArrayList<>(earlier.subList(0, earlier.size() - 1)));
        List<String> choices = new ArrayList<>();
        choices.add(best.word.word);
        for (Path end : ends) {
            if (end.before == best.before && end.word != null && choices.size() < limit
                    && !choices.contains(end.word.word)) {
                choices.add(end.word.word);
            }
        }
        result.add(choices);
        return result;
    }

    private static List<String> words(Path path) {
        List<String> result = new ArrayList<>();
        for (; path != null; path = path.before) {
            if (path.word != null) result.add(0, path.word.word);
        }
        return result;
    }

    private void advance(TelexDecoder decoder, float[] xs, float[] ys, String previous) {
        if (paths.isEmpty()) {
            paths.add(Collections.singletonList(
                    new Path(null, null, decoder.context(previous), 0)));
        }
        while (paths.size() <= cuts.size()) {
            int next = paths.size();
            List<Path> found = new ArrayList<>();
            extend(found, decoder, xs, ys, next - 1, cuts.get(next - 1), 0);
            if (found.isEmpty()) {
                // Only wandering about. The words before it stay.
                for (Path path : paths.get(next - 1)) {
                    found.add(new Path(path, null, path.context, path.cost + JUNK_COST));
                }
            }
            Collections.sort(found, (a, b) -> Float.compare(a.cost, b.cost));
            paths.add(best(found));
        }
    }

    /** The cheapest, each with another last word. */
    private static List<Path> best(List<Path> sorted) {
        List<Path> result = new ArrayList<>();
        Set<Integer> seen = new HashSet<>();
        for (Path path : sorted) {
            if (result.size() == BEAM) break;
            if (seen.add(path.word == null ? -1 : path.word.id)) result.add(path);
        }
        return result;
    }

    /**
     * Adds what ends at {@code to}, or at the end of the swipe if that is null, with a last word
     * that begins at cut number {@code last}, or at the one before if that may have been a letter.
     */
    private void extend(List<Path> found, TelexDecoder decoder, float[] xs, float[] ys, int last,
            Cut to, int count) {
        word(found, decoder, xs, ys, last, to, count);
        if (last > 0 && cuts.get(last - 1).depth < SURELY_SPACE) {
            word(found, decoder, xs, ys, last - 1, to, count);
        }
    }

    private void word(List<Path> found, TelexDecoder decoder, float[] xs, float[] ys, int from,
            Cut to, int count) {
        Cut start = from == 0 ? null : cuts.get(from - 1);
        int begin = start == null ? 0 : start.out;
        int end = to == null ? count : to.in + 1;
        if (end - begin < 2) return;
        float between = (start == null ? 0 : cost(start)) + (to == null ? 0 : cost(to));
        List<TelexDecoder.Candidate> candidates = decoder.decode(
                Arrays.copyOfRange(xs, begin, end), Arrays.copyOfRange(ys, begin, end),
                end - begin, layout, TelexDecoder.NO_CONTEXT, CANDIDATES, start != null,
                to != null);
        for (Path path : paths.get(from)) {
            for (TelexDecoder.Candidate word : candidates) {
                found.add(new Path(path, word, decoder.context(word.id), path.cost + between
                        + word.cost - decoder.gain(path.context, word.id)));
            }
        }
    }

    /** Half of what it costs that this was the space bar; the words on both sides pay. */
    private static float cost(Cut cut) {
        float miss = TelexDecoder.ROW * Math.max(0, 1 - cut.depth);
        return (SPLIT_COST + TelexDecoder.KEY_WEIGHT * miss * miss) / 2;
    }
}
