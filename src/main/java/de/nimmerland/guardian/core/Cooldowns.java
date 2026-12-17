package de.nimmerland.guardian.core;

import java.util.HashMap;
import java.util.Map;

public final class Cooldowns {
    private final Map<String, Long> until = new HashMap<>();

    /** True (and starts the cooldown) if the key is not on cooldown. */
    public boolean tryAcquire(String key, long nowMs, long cooldownMs) {
        Long u = until.get(key);
        if (u != null && u > nowMs) return false;
        until.put(key, nowMs + cooldownMs);
        if (until.size() > 4096) until.values().removeIf(v -> v <= nowMs);
        return true;
    }
}
