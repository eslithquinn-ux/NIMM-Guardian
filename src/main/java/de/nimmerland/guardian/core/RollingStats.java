package de.nimmerland.guardian.core;

import java.util.Arrays;

/** Fixed-size ring buffer of samples. Not thread-safe; used from the server thread only. */
public final class RollingStats {
    private final double[] values;
    private int size;
    private int next;

    public RollingStats(int capacity) {
        if (capacity <= 0) throw new IllegalArgumentException("capacity");
        this.values = new double[capacity];
    }

    public void add(double v) {
        values[next] = v;
        next = (next + 1) % values.length;
        if (size < values.length) size++;
    }

    public int size() { return size; }

    public double mean() {
        if (size == 0) return 0;
        double s = 0;
        for (int i = 0; i < size; i++) s += values[i];
        return s / size;
    }

    public double max() {
        double m = 0;
        for (int i = 0; i < size; i++) m = Math.max(m, values[i]);
        return m;
    }

    /** p in [0,1]. Copies the window; call rarely (commands, sampling), not per tick. */
    public double percentile(double p) {
        if (size == 0) return 0;
        double[] copy = Arrays.copyOf(values, size);
        Arrays.sort(copy);
        int idx = (int) Math.ceil(p * size) - 1;
        return copy[Math.max(0, Math.min(size - 1, idx))];
    }

    public void clear() { size = 0; next = 0; }
}
