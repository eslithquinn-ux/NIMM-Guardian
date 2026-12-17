package de.nimmerland.guardian.core;

/** Minecraft-independent snapshot of what matters for deciding whether an entity may be removed. */
public record EntityFacts(
        Kind kind,
        String typeId,
        int ageTicks,
        boolean customNamed,
        boolean owned,
        boolean leashed,
        boolean persistenceRequired,
        boolean hasPassengersOrVehicle,
        boolean isPokemon,
        boolean pokemonOwned,
        boolean pokemonRare,
        boolean pokemonBusy,
        boolean nearPlayer) {

    public enum Kind { ITEM, XP_ORB, MOB, POKEMON, OTHER }
}
