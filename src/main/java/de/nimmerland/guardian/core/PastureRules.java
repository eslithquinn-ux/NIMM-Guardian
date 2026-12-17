package de.nimmerland.guardian.core;

import java.util.UUID;

/**
 * Decides what to do about one pastured Pokémon. A recall is only allowed when every identity
 * check agrees; anything unresolved is skipped.
 */
public final class PastureRules {
    public enum Action { OK, WARN, RECALL, SKIP }
    public record Decision(Action action, String reason) {}

    /**
     * @param tetherOwner     player id stored on the pasture tether
     * @param tetherPokemonId Pokémon id stored on the tether
     * @param tetherId        tether id
     * @param pokemonId       id of the resolved Pokémon object (null if unresolved)
     * @param pokemonOwner    owner of the resolved Pokémon (null if unknown)
     * @param pokemonTetherId tether id stored on the Pokémon (null if none)
     * @param inOwnerPc       the Pokémon's store is the owner's PC
     */
    public record Facts(UUID tetherOwner, UUID tetherPokemonId, UUID tetherId,
                        UUID pokemonId, UUID pokemonOwner, UUID pokemonTetherId, boolean inOwnerPc,
                        boolean busy, boolean ridden,
                        boolean violation, long warnedAtMs, long nowMs, long graceMs) {}

    public static Decision decide(Facts f) {
        if (!f.violation()) return new Decision(Action.OK, "within rules");
        if (f.pokemonId() == null) return new Decision(Action.SKIP, "Pokémon not resolved");
        if (!f.pokemonId().equals(f.tetherPokemonId())) return new Decision(Action.SKIP, "Pokémon id mismatch");
        if (f.tetherOwner() == null || !f.tetherOwner().equals(f.pokemonOwner())) return new Decision(Action.SKIP, "owner mismatch");
        if (f.tetherId() == null || !f.tetherId().equals(f.pokemonTetherId())) return new Decision(Action.SKIP, "tether id mismatch");
        if (!f.inOwnerPc()) return new Decision(Action.SKIP, "not stored in owner's PC");
        if (f.busy() || f.ridden()) return new Decision(Action.SKIP, "Pokémon busy or ridden");
        if (f.warnedAtMs() <= 0) return new Decision(Action.WARN, "first warning");
        if (f.nowMs() - f.warnedAtMs() < f.graceMs()) return new Decision(Action.WARN, "grace period running");
        return new Decision(Action.RECALL, "grace period expired");
    }

    private PastureRules() {}
}
