package de.nimmerland.guardian.mc;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Result of one budgeted world scan. Immutable once published. */
public final class Snapshot {
    public static final class LevelStats {
        public int entities, tickers, hoppers, forcedChunks, loadedChunks, pastures;
    }
    public static final class ChunkStat {
        public int entities, tickers, hoppers, items;
        public int score() { return entities + tickers * 2 + hoppers; }
    }

    public final long takenAtMs = System.currentTimeMillis();
    public final Map<String, LevelStats> levels = new LinkedHashMap<>();
    public final Map<String, Integer> entityTypes = new LinkedHashMap<>();
    public final Map<ChunkKey, ChunkStat> chunks = new LinkedHashMap<>();
    public final List<String> notes = new ArrayList<>();
    public int cleanupEligible, cleanupRemoved, pileEligible, pileRemoved;
    public final List<String> piles = new ArrayList<>();
    public final List<ChunkKey> pileKeys = new ArrayList<>();
    public boolean truncated;
    public long scanNanos;

    public List<Map.Entry<ChunkKey, ChunkStat>> topChunks(int n) {
        List<Map.Entry<ChunkKey, ChunkStat>> l = new ArrayList<>(chunks.entrySet());
        l.sort((a, b) -> Integer.compare(b.getValue().score(), a.getValue().score()));
        return l.subList(0, Math.min(n, l.size()));
    }

    public List<Map.Entry<String, Integer>> topTypes(int n) {
        List<Map.Entry<String, Integer>> l = new ArrayList<>(entityTypes.entrySet());
        l.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
        return l.subList(0, Math.min(n, l.size()));
    }
}
