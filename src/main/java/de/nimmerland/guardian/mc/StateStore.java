package de.nimmerland.guardian.mc;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Small JSON state file (no database): last-seen times, warnings, queued private messages. */
public final class StateStore {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static final class Data {
        /** uuid -> last known player name, so the file is readable. */
        Map<String, String> names = new java.util.TreeMap<>();
        Map<String, Long> lastSeen = new HashMap<>();
        Map<String, Long> firstObserved = new HashMap<>();
        Map<String, Long> pastureWarnedAt = new HashMap<>();
        Map<String, Integer> farmWarnings = new HashMap<>();
        Map<String, List<String>> pendingMessages = new HashMap<>();
    }

    private final Path file;
    private Data data = new Data();
    private boolean dirty;

    public StateStore(Path file) { this.file = file; }

    public synchronized void load() {
        if (!Files.exists(file)) { data = new Data(); return; }
        try (Reader r = Files.newBufferedReader(file)) {
            Data d = GSON.fromJson(r, Data.class);
            data = d == null ? new Data() : d;
            if (data.names == null) data.names = new java.util.TreeMap<>(); else data.names = new java.util.TreeMap<>(data.names);
            if (data.lastSeen == null) data.lastSeen = new HashMap<>();
            if (data.firstObserved == null) data.firstObserved = new HashMap<>();
            if (data.pastureWarnedAt == null) data.pastureWarnedAt = new HashMap<>();
            if (data.farmWarnings == null) data.farmWarnings = new HashMap<>();
            if (data.pendingMessages == null) data.pendingMessages = new HashMap<>();
        } catch (IOException | RuntimeException e) {
            de.nimmerland.guardian.Guardian.LOG.warn("[Guardian] Could not read {}: {}. Starting with empty state.", file, e.toString());
            data = new Data();
        }
    }

    public synchronized void saveIfDirty() {
        if (!dirty) return;
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            try (Writer w = Files.newBufferedWriter(tmp)) { GSON.toJson(data, w); }
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            dirty = false;
        } catch (IOException e) {
            de.nimmerland.guardian.Guardian.LOG.warn("[Guardian] Could not save {}: {}", file, e.toString());
        }
    }

    public synchronized void seen(UUID id, long now) { data.lastSeen.put(id.toString(), now); dirty = true; }

    public synchronized void rememberName(UUID id, String name) {
        if (id == null || name == null || name.isBlank()) return;
        if (!name.equals(data.names.put(id.toString(), name))) dirty = true;
    }

    public synchronized String knownName(UUID id) { return data.names.get(id.toString()); }

    public synchronized UUID idByName(String name) {
        for (Map.Entry<String, String> e : data.names.entrySet()) if (e.getValue().equalsIgnoreCase(name)) return UUID.fromString(e.getKey());
        return null;
    }

    /** Last time seen online. Unknown players count from when Guardian first observed them (conservative). */
    public synchronized long lastSeen(UUID id, long now) {
        Long v = data.lastSeen.get(id.toString());
        if (v != null) return v;
        Long first = data.firstObserved.get(id.toString());
        if (first == null) { data.firstObserved.put(id.toString(), now); dirty = true; return now; }
        return first;
    }

    public synchronized long pastureWarnedAt(UUID id) { return data.pastureWarnedAt.getOrDefault(id.toString(), 0L); }
    public synchronized void setPastureWarnedAt(UUID id, long t) { data.pastureWarnedAt.put(id.toString(), t); dirty = true; }
    public synchronized void clearPastureWarning(UUID id) { if (data.pastureWarnedAt.remove(id.toString()) != null) dirty = true; }

    public synchronized int incFarmWarnings(String area) { dirty = true; return data.farmWarnings.merge(area, 1, Integer::sum); }
    public synchronized int farmWarnings(String area) { return data.farmWarnings.getOrDefault(area, 0); }
    public synchronized Map<String, Integer> farmWarningsView() { return Map.copyOf(data.farmWarnings); }

    public synchronized void queueMessage(UUID id, String msg) {
        List<String> l = data.pendingMessages.computeIfAbsent(id.toString(), k -> new ArrayList<>());
        if (l.size() < 10 && !l.contains(msg)) { l.add(msg); dirty = true; }
    }

    public synchronized List<String> drainMessages(UUID id) {
        List<String> l = data.pendingMessages.remove(id.toString());
        if (l != null) dirty = true;
        return l == null ? List.of() : l;
    }
}
