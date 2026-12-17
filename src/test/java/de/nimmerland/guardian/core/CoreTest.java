package de.nimmerland.guardian.core;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CoreTest {
    @Test void rollingStats() {
        RollingStats r = new RollingStats(4);
        for (int i = 1; i <= 6; i++) r.add(i);
        assertEquals(4, r.size());
        assertEquals(4.5, r.mean(), 1e-9);
        assertEquals(6, r.max());
        assertEquals(6, r.percentile(0.95));
    }

    @Test void healthHysteresis() {
        HealthEvaluator h = new HealthEvaluator(40, 50, 80, 3, 5);
        assertEquals(HealthState.HEALTHY, h.sample(60));
        assertEquals(HealthState.HEALTHY, h.sample(60));
        assertEquals(HealthState.STRESSED, h.sample(60));
        for (int i = 0; i < 4; i++) assertEquals(HealthState.STRESSED, h.sample(20));
        assertEquals(HealthState.HEALTHY, h.sample(20));
        // a single spike does not escalate
        assertEquals(HealthState.HEALTHY, h.sample(100));
        assertEquals(HealthState.HEALTHY, h.sample(10));
    }

    static final class Fake implements Intervention {
        final String id; int applied, restored; boolean canApply = true;
        Fake(String id) { this.id = id; }
        public String id() { return id; }
        public String describe() { return id; }
        public boolean apply() { if (canApply) applied++; return canApply; }
        public void restore() { restored++; }
    }

    @Test void controllerAppliesStepwiseAndRestores() {
        Fake a = new Fake("a"), b = new Fake("b");
        List<String> log = new ArrayList<>();
        InterventionController c = new InterventionController(List.of(a, b), 60_000, 300_000, log::add);
        c.update(HealthState.STRESSED, 60, 0, false, false);
        assertEquals(1, a.applied); assertEquals(0, b.applied);
        c.update(HealthState.STRESSED, 60, 30_000, false, false); // verify delay not over
        assertEquals(0, b.applied);
        c.update(HealthState.STRESSED, 55, 61_000, false, false);
        assertEquals(1, b.applied);
        assertTrue(log.stream().anyMatch(s -> s.startsWith("verify a")));
        c.update(HealthState.HEALTHY, 20, 100_000, false, false);
        c.update(HealthState.HEALTHY, 20, 399_000, false, false);
        assertEquals(0, a.restored);
        c.update(HealthState.HEALTHY, 20, 400_000, false, false);
        assertEquals(1, a.restored); assertEquals(1, b.restored);
        assertTrue(c.active().isEmpty());
    }

    @Test void controllerDryRunNeverTouches() {
        Fake a = new Fake("a");
        InterventionController c = new InterventionController(List.of(a), 1000, 1000, s -> {});
        c.update(HealthState.CRITICAL, 90, 0, true, false);
        assertEquals(0, a.applied);
        assertEquals(1, c.active().size());
        c.restoreAll("test");
        assertEquals(0, a.restored);
    }

    @Test void controllerSkipsUnappliable() {
        Fake a = new Fake("a"); a.canApply = false;
        Fake b = new Fake("b");
        InterventionController c = new InterventionController(List.of(a, b), 1000, 1000, s -> {});
        c.update(HealthState.STRESSED, 60, 0, false, false);
        assertEquals(1, b.applied);
    }

    private static EntityFacts f(EntityFacts.Kind k, String type, int age, boolean named, boolean owned, boolean pokemon, boolean pOwned, boolean rare, boolean busy, boolean near) {
        return new EntityFacts(k, type, age, named, owned, false, false, false, pokemon, pOwned, rare, busy, near);
    }

    @Test void protection() {
        ProtectionRules r = new ProtectionRules(Set.of("minecraft:villager"), Set.of("minecraft:zombie"), 2400, true, false);
        assertTrue(r.removable(f(EntityFacts.Kind.ITEM, "minecraft:item", 3000, false, false, false, false, false, false, false)));
        assertFalse(r.removable(f(EntityFacts.Kind.ITEM, "minecraft:item", 100, false, false, false, false, false, false, false)));
        assertTrue(r.removable(f(EntityFacts.Kind.MOB, "minecraft:zombie", 0, false, false, false, false, false, false, false)));
        assertFalse(r.removable(f(EntityFacts.Kind.MOB, "minecraft:zombie", 0, true, false, false, false, false, false, false)), "named");
        assertFalse(r.removable(f(EntityFacts.Kind.MOB, "minecraft:zombie", 0, false, false, false, false, false, false, true)), "near player");
        assertFalse(r.removable(f(EntityFacts.Kind.MOB, "minecraft:cow", 0, false, false, false, false, false, false, false)));
        assertFalse(r.removable(f(EntityFacts.Kind.MOB, "minecraft:villager", 0, false, false, false, false, false, false, false)));
        assertFalse(r.removable(f(EntityFacts.Kind.MOB, "minecraft:wolf", 0, false, true, false, false, false, false, false)), "tamed");
        // Pokémon: never with cleanup disabled; owned/rare/busy always protected
        assertFalse(r.removable(f(EntityFacts.Kind.POKEMON, "cobblemon:pokemon", 0, false, false, true, false, false, false, false)));
        ProtectionRules wild = new ProtectionRules(Set.of(), Set.of(), 0, true, true);
        assertTrue(wild.removable(f(EntityFacts.Kind.POKEMON, "cobblemon:pokemon", 0, false, false, true, false, false, false, false)));
        assertFalse(wild.removable(f(EntityFacts.Kind.POKEMON, "cobblemon:pokemon", 0, false, false, true, true, false, false, false)));
        assertFalse(wild.removable(f(EntityFacts.Kind.POKEMON, "cobblemon:pokemon", 0, false, false, true, false, true, false, false)));
        assertFalse(wild.removable(f(EntityFacts.Kind.POKEMON, "cobblemon:pokemon", 0, false, false, true, false, false, true, false)));
    }

    @Test void pastureRules() {
        UUID owner = UUID.randomUUID(), poke = UUID.randomUUID(), tether = UUID.randomUUID();
        long grace = 1000;
        PastureRules.Facts ok = new PastureRules.Facts(owner, poke, tether, poke, owner, tether, true, false, false, true, 0, 5000, grace);
        assertEquals(PastureRules.Action.WARN, PastureRules.decide(ok).action());
        assertEquals(PastureRules.Action.WARN, PastureRules.decide(with(ok, 4500)).action());
        assertEquals(PastureRules.Action.RECALL, PastureRules.decide(with(ok, 1000)).action());
        // any identity mismatch => SKIP
        assertEquals(PastureRules.Action.SKIP, PastureRules.decide(new PastureRules.Facts(owner, poke, tether, null, owner, tether, true, false, false, true, 1, 5000, grace)).action());
        assertEquals(PastureRules.Action.SKIP, PastureRules.decide(new PastureRules.Facts(owner, poke, tether, UUID.randomUUID(), owner, tether, true, false, false, true, 1, 5000, grace)).action());
        assertEquals(PastureRules.Action.SKIP, PastureRules.decide(new PastureRules.Facts(owner, poke, tether, poke, UUID.randomUUID(), tether, true, false, false, true, 1, 5000, grace)).action());
        assertEquals(PastureRules.Action.SKIP, PastureRules.decide(new PastureRules.Facts(owner, poke, tether, poke, owner, UUID.randomUUID(), true, false, false, true, 1, 5000, grace)).action());
        assertEquals(PastureRules.Action.SKIP, PastureRules.decide(new PastureRules.Facts(owner, poke, tether, poke, owner, tether, false, false, false, true, 1, 5000, grace)).action());
        assertEquals(PastureRules.Action.SKIP, PastureRules.decide(new PastureRules.Facts(owner, poke, tether, poke, owner, tether, true, true, false, true, 1, 5000, grace)).action());
        assertEquals(PastureRules.Action.SKIP, PastureRules.decide(new PastureRules.Facts(owner, poke, tether, poke, owner, tether, true, false, true, true, 1, 5000, grace)).action());
        assertEquals(PastureRules.Action.OK, PastureRules.decide(new PastureRules.Facts(owner, poke, tether, poke, owner, tether, true, false, false, false, 1, 5000, grace)).action());
    }

    private static PastureRules.Facts with(PastureRules.Facts f, long warnedAt) {
        return new PastureRules.Facts(f.tetherOwner(), f.tetherPokemonId(), f.tetherId(), f.pokemonId(), f.pokemonOwner(), f.pokemonTetherId(),
                f.inOwnerPc(), f.busy(), f.ridden(), f.violation(), warnedAt, f.nowMs(), f.graceMs());
    }

    @Test void windowCounterAndCooldowns() {
        WindowCounter<String> w = new WindowCounter<>(1000, 2);
        w.add("a", 0); w.add("a", 10); w.add("b", 20); w.add("c", 30); // c dropped: key cap
        assertEquals(2, w.count("a", 500));
        assertEquals(0, w.count("c", 500));
        assertEquals(2, w.count("a", 1500), "previous window still visible");
        assertEquals(0, w.count("a", 5000), "stale windows dropped");
        Cooldowns c = new Cooldowns();
        assertTrue(c.tryAcquire("x", 0, 100));
        assertFalse(c.tryAcquire("x", 50, 100));
        assertTrue(c.tryAcquire("x", 100, 100));
    }
}
