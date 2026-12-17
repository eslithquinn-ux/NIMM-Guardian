package de.nimmerland.guardian.core;

import java.util.Set;

/** Decides whether an entity is eligible for cleanup. Anything uncertain is protected. */
public final class ProtectionRules {
    private final Set<String> protectedTypes;
    private final Set<String> cleanableMobTypes;
    private final int minItemAgeTicks;
    private final boolean cleanXpOrbs;
    private final boolean cleanWildPokemon;

    public ProtectionRules(Set<String> protectedTypes, Set<String> cleanableMobTypes, int minItemAgeTicks, boolean cleanXpOrbs, boolean cleanWildPokemon) {
        this.protectedTypes = Set.copyOf(protectedTypes);
        this.cleanableMobTypes = Set.copyOf(cleanableMobTypes);
        this.minItemAgeTicks = minItemAgeTicks;
        this.cleanXpOrbs = cleanXpOrbs;
        this.cleanWildPokemon = cleanWildPokemon;
    }

    /** Returns null if removable, otherwise the reason it is protected. */
    public String protectionReason(EntityFacts f) {
        if (protectedTypes.contains(f.typeId())) return "protected type";
        if (f.customNamed()) return "named";
        if (f.owned()) return "owned/tamed";
        if (f.leashed()) return "leashed";
        if (f.hasPassengersOrVehicle()) return "mounted";
        if (f.isPokemon()) {
            if (f.pokemonOwned()) return "owned Pokémon";
            if (f.pokemonBusy()) return "Pokémon in battle/busy";
            if (f.pokemonRare()) return "rare Pokémon";
            if (f.nearPlayer()) return "player nearby";
            return cleanWildPokemon ? null : "wild Pokémon cleanup disabled";
        }
        return switch (f.kind()) {
            case ITEM -> f.ageTicks() >= minItemAgeTicks ? null : "item too young";
            case XP_ORB -> cleanXpOrbs ? null : "xp cleanup disabled";
            case MOB -> {
                if (f.persistenceRequired()) yield "persistent mob";
                if (f.nearPlayer()) yield "player nearby";
                yield cleanableMobTypes.contains(f.typeId()) ? null : "type not cleanable";
            }
            default -> "not a cleanable kind";
        };
    }

    public boolean removable(EntityFacts f) { return protectionReason(f) == null; }
}
