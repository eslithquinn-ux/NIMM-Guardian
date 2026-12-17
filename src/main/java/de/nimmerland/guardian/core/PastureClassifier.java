package de.nimmerland.guardian.core;

import java.util.List;
import java.util.Set;

/**
 * Breeding vs. farming for a regular pasture. Breeding = small pasture (<= maxBreeding mons) that holds a
 * real breeding pair: Ditto + a breedable mon, or a male and a female sharing an egg group.
 * Everything else with Pokémon in it counts as farming.
 */
public final class PastureClassifier {
    public enum Use { EMPTY, BREEDING, FARMING, UNKNOWN }
    public record Mon(String gender, Set<String> eggGroups) {
        boolean ditto() { return eggGroups.contains("DITTO"); }
        boolean breedable() { return !eggGroups.isEmpty() && !eggGroups.contains("UNDISCOVERED"); }
    }

    /** Gender value for a Pokémon whose data could not be loaded (e.g. owner offline). Any such mon -> UNKNOWN, never warned. */
    public static final String UNRESOLVED = "UNRESOLVED";

    public static Use classify(List<Mon> mons, int maxBreeding) { return classify(mons, maxBreeding, false); }

    public static Use classify(List<Mon> mons, int maxBreeding, boolean dittoPairBreeds) {
        if (mons.isEmpty()) return Use.EMPTY;
        if (mons.stream().anyMatch(m -> UNRESOLVED.equals(m.gender()))) return Use.UNKNOWN;
        if (mons.size() > maxBreeding) return Use.FARMING;
        if (dittoPairBreeds && mons.stream().filter(Mon::ditto).count() >= 2) return Use.BREEDING;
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
