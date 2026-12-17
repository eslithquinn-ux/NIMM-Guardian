package de.nimmerland.guardian.core;

import java.util.HashMap;
import java.util.Map;

/** Counts events per key in a tumbling time window. Bounded: drops the window if too many keys. */
public final class WindowCounter<K> {
    private final long windowMs;
    private final int maxKeys;
    private Map<K, Integer> current = new HashMap<>();
    private Map<K, Integer> previous = Map.of();
    private long windowStart;

    public WindowCounter(long windowMs, int maxKeys) { this.windowMs = windowMs; this.maxKeys = maxKeys; }

    public void add(K key, long nowMs) {
        roll(nowMs);
        if (current.size() >= maxKeys && !current.containsKey(key)) return;
        current.merge(key, 1, Integer::sum);
    }

    /** Count for the last complete window (or the running one if larger). */
    public int count(K key, long nowMs) {
        roll(nowMs);
        return Math.max(current.getOrDefault(key, 0), previous.getOrDefault(key, 0));
    }

    public Map<K, Integer> lastWindow(long nowMs) { roll(nowMs); return previous; }

    private void roll(long nowMs) {
        if (nowMs - windowStart < windowMs) return;
        previous = (nowMs - windowStart < 2 * windowMs) ? current : Map.of();
        current = new HashMap<>();
        windowStart = nowMs;
    }
}
