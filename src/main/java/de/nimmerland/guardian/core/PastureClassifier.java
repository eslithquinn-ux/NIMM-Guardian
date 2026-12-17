package de.nimmerland.guardian.core;

import java.util.List;
import java.util.Set;

/**
 * Breeding vs. farming for a regular pasture. Breeding = small pasture (<= maxBreeding mons) that holds a
 * real breeding pair: Ditto + a breedable mon, or a male and a female sharing an egg group.
 * Everything else with Pokémon in it counts as farming.
 */
public final class PastureClassifier {
    public enum Use { EMPTY, BREEDING, FARMING }
    public record Mon(String gender, Set<String> eggGroups) {
        boolean ditto() { return eggGroups.contains("DITTO"); }
        boolean breedable() { return !eggGroups.isEmpty() && !eggGroups.contains("UNDISCOVERED"); }
    }

    public static Use classify(List<Mon> mons, int maxBreeding) {
        if (mons.isEmpty()) return Use.EMPTY;
        if (mons.size() > maxBreeding) return Use.FARMING;
        for (int i = 0; i < mons.size(); i++)
            for (int j = i + 1; j < mons.size(); j++)
                if (pair(mons.get(i), mons.get(j))) return Use.BREEDING;
        return Use.FARMING;
    }

    static boolean pair(Mon a, Mon b) {
        if (!a.breedable() || !b.breedable()) return false;
        if (a.ditto() && b.ditto()) return false;
        if (a.ditto() || b.ditto()) return true;
        boolean mf = ("MALE".equals(a.gender()) && "FEMALE".equals(b.gender())) || ("FEMALE".equals(a.gender()) && "MALE".equals(b.gender()));
        if (!mf) return false;
        for (String g : a.eggGroups()) if (b.eggGroups().contains(g)) return true;
        return false;
    }

    private PastureClassifier() {}
}
