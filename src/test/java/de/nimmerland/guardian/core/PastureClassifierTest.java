package de.nimmerland.guardian.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import de.nimmerland.guardian.core.PastureClassifier.Mon;
import de.nimmerland.guardian.core.PastureClassifier.Use;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PastureClassifierTest {
    static Mon m(String g, String... groups) { return new Mon(g, Set.of(groups)); }

    @Test void classify() {
        assertEquals(Use.EMPTY, PastureClassifier.classify(List.of(), 2));
        assertEquals(Use.BREEDING, PastureClassifier.classify(List.of(m("MALE", "FIELD"), m("FEMALE", "FIELD", "FAIRY")), 2));
        assertEquals(Use.BREEDING, PastureClassifier.classify(List.of(m("GENDERLESS", "DITTO"), m("GENDERLESS", "MINERAL")), 2));
        assertEquals(Use.FARMING, PastureClassifier.classify(List.of(m("MALE", "FIELD"), m("MALE", "FIELD")), 2), "same gender");
        assertEquals(Use.FARMING, PastureClassifier.classify(List.of(m("MALE", "FIELD"), m("FEMALE", "WATER_1")), 2), "no shared group");
        assertEquals(Use.FARMING, PastureClassifier.classify(List.of(m("GENDERLESS", "UNDISCOVERED"), m("GENDERLESS", "DITTO")), 2), "legendary + ditto");
        assertEquals(Use.FARMING, PastureClassifier.classify(List.of(m("MALE", "FIELD")), 2), "single mon");
        assertEquals(Use.FARMING, PastureClassifier.classify(List.of(m("MALE", "FIELD"), m("FEMALE", "FIELD"), m("MALE", "FIELD")), 2), "too many");
    }

    @org.junit.jupiter.api.Test
    void dittoPairAndUnresolved() {
        var d = new PastureClassifier.Mon("GENDERLESS", java.util.Set.of("DITTO"));
        org.junit.jupiter.api.Assertions.assertEquals(PastureClassifier.Use.FARMING, PastureClassifier.classify(java.util.List.of(d, d), 2, false));
        org.junit.jupiter.api.Assertions.assertEquals(PastureClassifier.Use.BREEDING, PastureClassifier.classify(java.util.List.of(d, d), 2, true));
        var u = new PastureClassifier.Mon(PastureClassifier.UNRESOLVED, java.util.Set.of());
        org.junit.jupiter.api.Assertions.assertEquals(PastureClassifier.Use.UNKNOWN, PastureClassifier.classify(java.util.List.of(d, u), 2, false));
    }
}
