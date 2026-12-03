package com.axther.heros.core.client.flight;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToIntFunction;

/**
 * Where the first-flight coach's chips go: stacked one under another below the crosshair, each as wide as its key and
 * words (wrapped when the screen is narrow), never wider than the screen less a margin, and lifted clear of the action
 * bar. Pure layout (no rendering), so a test can check it against real key names at the smallest GUI width.
 */
public final class CoachLayout {
    private CoachLayout() {}

    /** Side margin, gap between key and words, chip padding, line height, gap between chips. */
    /** KEY_GAP: from the key's text to the action's (the key cap takes 2 of it, so 6 px of clear gap remain). */
    public static final int MARGIN = 8, KEY_GAP = 8, PAD = 4, LINE = 10, CHIP_GAP = 4;
    /** The action bar's top (vanilla draws it 68 above the bottom); the coach ends at least 4 above it. */
    public static final int ACTION_BAR = 72;

    /** One chip: its box and the lines of words beside the key. */
    public record Placed(int x, int y, int width, int height, String key, List<String> lines) {}

    /**
     * Lays out chips of {@code (key, words)} for a screen {@code w} by {@code h} (GUI pixels). {@code width} measures a
     * string in the HUD font; {@code wrap} splits words into lines no wider than the given width.
     */
    public static List<Placed> layout(List<String[]> chips, int w, int h, ToIntFunction<String> width, Wrapper wrap) {
        List<Placed> out = new ArrayList<>();
        int maxW = w - MARGIN * 2;
        int total = 0;
        List<int[]> sizes = new ArrayList<>();
        List<List<String>> wrapped = new ArrayList<>();
        for (String[] c : chips) {
            int keyW = width.applyAsInt(c[0]);
            int room = Math.max(24, maxW - PAD * 2 - keyW - KEY_GAP);
            List<String> lines = wrap.wrap(c[1], room);
            int textW = 0;
            for (String l : lines) textW = Math.max(textW, width.applyAsInt(l));
            int cw = Math.min(maxW, PAD * 2 + keyW + KEY_GAP + textW);
            // the key cap needs 2 px over and under the glyphs: one line is a 16 px chip
            int ch = PAD + lines.size() * LINE + 2;
            sizes.add(new int[]{cw, ch});
            wrapped.add(lines);
            total += ch + CHIP_GAP;
        }
        total -= CHIP_GAP;
        int y = Math.min(h / 2 + 34, h - ACTION_BAR - 4 - total);
        for (int i = 0; i < chips.size(); i++) {
            int[] s = sizes.get(i);
            out.add(new Placed((w - s[0]) / 2, y, s[0], s[1], chips.get(i)[0], wrapped.get(i)));
            y += s[1] + CHIP_GAP;
        }
        return out;
    }

    @FunctionalInterface
    public interface Wrapper {
        List<String> wrap(String text, int maxWidth);
    }

    /** A greedy word wrap by a width measure (the HUD uses the font's own splitter; tests use this). */
    public static List<String> greedy(String text, int maxWidth, ToIntFunction<String> width) {
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : text.split(" ")) {
            String next = line.isEmpty() ? word : line + " " + word;
            if (!line.isEmpty() && width.applyAsInt(next) > maxWidth) {
                lines.add(line.toString());
                line = new StringBuilder(word);
            } else {
                line = new StringBuilder(next);
            }
        }
        if (!line.isEmpty()) lines.add(line.toString());
        return lines;
    }
}
