package camsquirrel.motion;

import org.jspecify.annotations.Nullable;

import java.util.Arrays;
import java.util.List;

/**
 * Compares small grey pictures with a background that it learns all the time. It counts the largest group of connected
 * cells that changed, so that noise and the clock in the picture do not count as motion.
 */
final class MotionDetector {
    static final int WIDTH = 320;
    static final int HEIGHT = 176;
    private static final int CELL = 8;
    private static final int COLUMNS = WIDTH / CELL;
    private static final int ROWS = HEIGHT / CELL;

    private static final int PIXEL_CHANGE = 22;
    private static final int PIXELS_PER_CELL = CELL * CELL / 4;
    /** More than this is a change of the light or of the night mode, and not an object. */
    private static final int WHOLE_PICTURE = COLUMNS * ROWS * 7 / 10;
    private static final float LEARN_QUIET = 0.05f;
    private static final float LEARN_CHANGED = 0.01f;
    /** The background is reliable after 3 s at 5 pictures per second. */
    static final int WARM_UP = 15;
    /** A cell belongs to a zone if a quarter of its 4 x 4 points are inside. */
    private static final int SAMPLES = 4;

    private final int sensitivityCells;
    /** The cells that count, or null for all. */
    private boolean @Nullable [] mask;
    private int minimumCells;
    private final float[] background = new float[WIDTH * HEIGHT];
    private final boolean[] changed = new boolean[COLUMNS * ROWS];
    private final int[] stack = new int[COLUMNS * ROWS];
    private int frames;
    private int consecutive;

    MotionDetector(Sensitivity sensitivity) {
        this.sensitivityCells = this.minimumCells = sensitivity.cells;
    }

    /** Applies from the next picture. An empty list: the whole picture. */
    void setZones(List<Zone> zones) {
        mask = cells(zones);
        // Otherwise a zone that is smaller than the necessary group would never see anything.
        minimumCells = mask == null ? sensitivityCells : Math.min(sensitivityCells, Math.max(1, largestGroup(mask.clone()) / 2));
    }

    /** The cells inside the zones, or null if there are none. */
    static boolean @Nullable [] cells(List<Zone> zones) {
        int[] inside = new int[COLUMNS * ROWS];
        for (int y = 0; y < ROWS * SAMPLES; y++) {
            for (int x = 0; x < COLUMNS * SAMPLES; x++) {
                double px = (x + 0.5) / (COLUMNS * SAMPLES), py = (y + 0.5) / (ROWS * SAMPLES);
                if (zones.stream().anyMatch(z -> z.contains(px, py))) inside[y / SAMPLES * COLUMNS + x / SAMPLES]++;
            }
        }
        // A thin zone can cover less of each cell.
        int needed = Math.min(SAMPLES * SAMPLES / 4, Arrays.stream(inside).max().orElse(0));
        if (needed == 0) return null;
        boolean[] cells = new boolean[inside.length];
        for (int i = 0; i < cells.length; i++) cells[i] = inside[i] >= needed;
        return cells;
    }

    boolean ready() {
        return frames >= WARM_UP;
    }

    /** True if something moves: two pictures in a row must show it. */
    boolean accept(byte[] picture) {
        if (frames++ == 0) {
            reset(picture);
            return false;
        }
        int total = 0;
        for (int cy = 0; cy < ROWS; cy++) {
            for (int cx = 0; cx < COLUMNS; cx++) {
                int pixels = 0;
                for (int y = cy * CELL; y < (cy + 1) * CELL; y++) {
                    for (int i = y * WIDTH + cx * CELL, end = i + CELL; i < end; i++) {
                        float difference = (picture[i] & 0xFF) - background[i];
                        boolean moved = Math.abs(difference) > PIXEL_CHANGE;
                        if (moved) pixels++;
                        background[i] += difference * (moved && ready() ? LEARN_CHANGED : LEARN_QUIET);
                    }
                }
                changed[cy * COLUMNS + cx] = pixels >= PIXELS_PER_CELL;
                if (pixels >= PIXELS_PER_CELL) total++;
            }
        }
        if (total > WHOLE_PICTURE) {
            reset(picture);
            consecutive = 0;
            return false;
        }
        // After the check above: a change of the light must be visible in the whole picture.
        if (mask != null) for (int i = 0; i < changed.length; i++) changed[i] &= mask[i];
        consecutive = ready() && largestGroup(changed) >= minimumCells ? consecutive + 1 : 0;
        return consecutive >= 2;
    }

    private void reset(byte[] picture) {
        for (int i = 0; i < background.length; i++) background[i] = picture[i] & 0xFF;
    }

    /** Clears {@code changed}. */
    private int largestGroup(boolean[] changed) {
        int largest = 0;
        for (int start = 0; start < changed.length; start++) {
            if (!changed[start]) continue;
            int size = 0;
            int top = 0;
            stack[top++] = start;
            changed[start] = false;
            while (top > 0) {
                int cell = stack[--top];
                size++;
                int x = cell % COLUMNS;
                if (x > 0) top = push(changed, cell - 1, top);
                if (x < COLUMNS - 1) top = push(changed, cell + 1, top);
                if (cell >= COLUMNS) top = push(changed, cell - COLUMNS, top);
                if (cell < changed.length - COLUMNS) top = push(changed, cell + COLUMNS, top);
            }
            largest = Math.max(largest, size);
        }
        return largest;
    }

    private int push(boolean[] changed, int cell, int top) {
        if (!changed[cell]) return top;
        changed[cell] = false;
        stack[top] = cell;
        return top + 1;
    }
}
