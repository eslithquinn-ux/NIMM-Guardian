package de.nimmerland.guardian;

import de.nimmerland.guardian.core.HealthEvaluator;
import de.nimmerland.guardian.core.HealthState;
import de.nimmerland.guardian.core.InterventionController;
import de.nimmerland.guardian.core.ProtectionRules;
import de.nimmerland.guardian.integration.ClaimLookup;
import de.nimmerland.guardian.integration.DiscordWebhook;
import de.nimmerland.guardian.mc.CobblemonHook;
import de.nimmerland.guardian.mc.EntityCleanupIntervention;
import de.nimmerland.guardian.mc.FarmWatch;
import de.nimmerland.guardian.mc.Messenger;
import de.nimmerland.guardian.mc.SimulationDistanceIntervention;
import de.nimmerland.guardian.mc.Snapshot;
import de.nimmerland.guardian.mc.StateStore;
import de.nimmerland.guardian.mc.TickMonitor;
import de.nimmerland.guardian.mc.WorldScanner;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.server.MinecraftServer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Runtime state for one server session. All methods run on the server thread unless noted. */
public final class Guardian {
    public static final Logger LOG = LoggerFactory.getLogger("NimmerlandGuardian");
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss");
    private static Guardian instance;

    private final MinecraftServer server;
    private final TickMonitor monitor = new TickMonitor();
    private final Deque<String> history = new ArrayDeque<>();
    private final Path historyFile;
    private final StateStore state;
    private final Messenger messenger;
    private final DiscordWebhook discord;
    private final WorldScanner scanner;
    private final FarmWatch farmWatch;
    private final CobblemonHook cobblemon;
    private final de.nimmerland.guardian.mc.BeProfiler profiler = new de.nimmerland.guardian.mc.BeProfiler();
    private final de.nimmerland.guardian.mc.LagNotices notices;
    private final de.nimmerland.guardian.mc.ToolWatch tools;
    private HealthEvaluator health;
    private InterventionController controller;
    private ProtectionRules rules;
    private Snapshot lastSnapshot;
    private Boolean dryRunOverride;
    private boolean paused, forceStabilize;
    private int tickCounter;
    private long lastScanMs, lastSaveMs;
    private final AtomicInteger newChunks = new AtomicInteger();
    private int newChunksPerMin, newChunksAcc;
    private long chunkWindowStart = System.currentTimeMillis();
    private final AtomicInteger redstoneUpdates = new AtomicInteger();
    private int redstonePerSec;

    private Guardian(MinecraftServer server) {
        this.server = server;
        Path dir = FMLPaths.CONFIGDIR.get().resolve("nimmerland-guardian");
        this.historyFile = server.getServerDirectory().resolve("logs").resolve("guardian-history.log");
        this.state = new StateStore(dir.resolve("state.json"));
        this.notices = new de.nimmerland.guardian.mc.LagNotices(dir.resolve("lag-notices.json"));
        this.tools = new de.nimmerland.guardian.mc.ToolWatch(dir.resolve("tools.json"), server.getServerDirectory().resolve("logs").resolve("guardian-tools.log"));
        this.messenger = new Messenger(this);
        this.discord = new DiscordWebhook(GuardianConfig.DISCORD_WEBHOOK::get);
        this.scanner = new WorldScanner(server);
        this.farmWatch = new FarmWatch(ClaimLookup.NONE);
        this.cobblemon = ModList.get().isLoaded("cobblemon") ? CobblemonLoader.create() : null;
        rebuild();
        state.load();
        notices.load();
        tools.load();
    }

    /** Separate holder so the Cobblemon classes are only loaded when Cobblemon is present. */
    private static final class CobblemonLoader {
        static CobblemonHook create() {
            try { return new de.nimmerland.guardian.cobblemon.CobblemonHookImpl(); }
            catch (Throwable t) { LOG.warn("[Guardian] Cobblemon integration disabled: {}", t.toString()); return null; }
        }
    }

    public static void start(MinecraftServer server) { instance = new Guardian(server); instance.history("Guardian started (dry-run " + instance.dryRun() + ")"); }
    public static void stop() {
        if (instance == null) return;
        instance.controller.restoreAll("server stopping");
        instance.state.saveIfDirty();
        instance.notices.clearBars();
        instance.notices.saveIfDirty();
        try { instance.tools.flushNow(); instance.tools.saveIfDirty(); } catch (RuntimeException ignored) {}
        instance = null;
    }
    public static Guardian get() { return instance; }
    public static boolean active() { return instance != null; }

    public void rebuild() {
        int esc = GuardianConfig.ESCALATE_SECONDS.get(), rec = GuardianConfig.RECOVER_SECONDS.get();
        health = new HealthEvaluator(GuardianConfig.ELEVATED_MSPT.get(), GuardianConfig.STRESSED_MSPT.get(), GuardianConfig.CRITICAL_MSPT.get(), esc, rec);
        if (controller != null) controller.restoreAll("config reload");
        controller = new InterventionController(List.of(
                new EntityCleanupIntervention(),
                new SimulationDistanceIntervention(server, false),
                new SimulationDistanceIntervention(server, true)),
                GuardianConfig.VERIFY_DELAY_S.get() * 1000L, GuardianConfig.RESTORE_AFTER_HEALTHY_S.get() * 1000L, this::history);
        rules = WorldScanner.buildRules();
        farmWatch.reload();
        if (tools != null) tools.reloadConfig();
    }

    public void reload() { rebuild(); state.load(); notices.load(); history("config and state reloaded"); }

    // --- tick ---
    public void tickPre() { monitor.pre(); }

    private int tickErrors;

    /** Guardian must never crash the server: any error is logged, and after 20 errors Guardian pauses itself. */
    public void tickPost() {
        try { tickPostUnsafe(); }
        catch (Throwable t) {
            if (t instanceof VirtualMachineError) throw (VirtualMachineError) t;
            tickErrors++;
            LOG.error("[Guardian] Error in tick ({} so far): ", tickErrors, t);
            if (tickErrors >= 20 && !paused) { paused = true; history("ERROR: Guardian paused itself after 20 errors. Check the log and run /guardian resume."); }
        }
    }

    private void tickPostUnsafe() {
        monitor.post();
        if (paused) return;
        profiler.tick();
        if (scanner.running()) scanner.step();
        if (++tickCounter % 20 != 0) return;

        long now = System.currentTimeMillis();
        double mspt = monitor.secondSample();
        HealthState hs = health.sample(mspt);
        redstonePerSec = redstoneUpdates.getAndSet(0);
        newChunksAcc += newChunks.getAndSet(0);
        if (now - chunkWindowStart >= 60_000) { newChunksPerMin = newChunksAcc; newChunksAcc = 0; chunkWindowStart = now; }

        if (GuardianConfig.INTERVENTIONS_ENABLED.get() || forceStabilize) {
            controller.update(hs, mspt, now, dryRun(), forceStabilize);
        }
        forceStabilize = false;

        long interval = (hs.atLeast(HealthState.ELEVATED) ? GuardianConfig.SCAN_INTERVAL_STRESSED_S.get() : GuardianConfig.SCAN_INTERVAL_HEALTHY_S.get()) * 1000L;
        if (!scanner.running() && now - lastScanMs >= interval) { lastScanMs = now; scanner.start(); }
        GuardianMenu.refreshOpen(server);
        try { notices.secondTick(profiler); } catch (RuntimeException e) { LOG.warn("[Guardian] notices: {}", e.toString()); }
        try { tools.secondTick(server); } catch (RuntimeException e) { LOG.warn("[Guardian] tool tracker: {}", e.toString()); }
        if (now - lastSaveMs >= 300_000) { lastSaveMs = now; state.saveIfDirty(); notices.saveIfDirty(); tools.saveIfDirty(); }
    }

    public void onScanComplete(Snapshot s, boolean cleanup) {
        s.notes.add(String.format(Locale.ROOT, "scan took %.1f ms total CPU (spread over ticks)", s.scanNanos / 1e6));
        if (cleanup) history((dryRun() ? "[dry-run] cleanup: " + s.cleanupEligible + " eligible entities would be removed"
                : "cleanup removed " + s.cleanupRemoved + " of " + s.cleanupEligible + " eligible entities"));
        for (String p : s.piles) history((dryRun() ? "[dry-run] " : "") + "item pile at " + p
                + (dryRun() ? " -> would trim " + s.pileEligible : " -> trimmed " + s.pileRemoved));
        if (!s.piles.isEmpty()) {
            var prev = lastSnapshot;
            if (prev == null || prev.piles.isEmpty()) messenger.staff(s.piles.size() + " item pile(s) found, first: " + s.piles.get(0));
        }
        lastSnapshot = s;
        if (cobblemon != null) {
            try { if (GuardianConfig.PASTURE_ENABLED.get()) cobblemon.finishPastureRound(System.currentTimeMillis()); cobblemon.finishLeftOutRound(System.currentTimeMillis()); }
            catch (RuntimeException e) { LOG.warn("[Guardian] Pasture round failed: {}", e.toString()); }
        }
    }

    // --- event counters (cheap, may be called often) ---
    public void countNewChunk() { newChunks.incrementAndGet(); }
    public void countRedstone() { redstoneUpdates.incrementAndGet(); }

    // --- history ---
    public void history(String msg) {
        String line = LocalDateTime.now().format(TS) + " " + msg;
        history.addLast(line);
        while (history.size() > 200) history.removeFirst();
        LOG.info("[Guardian] {}", msg);
        try {
            Files.createDirectories(historyFile.getParent());
            Files.writeString(historyFile, line + System.lineSeparator(), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ignored) {}
    }
    public void debug(String msg) { LOG.debug("[Guardian] {}", msg); }
    public List<String> recentHistory(int n) {
        List<String> l = new ArrayList<>(history);
        return l.subList(Math.max(0, l.size() - n), l.size());
    }

    // --- controls ---
    public boolean dryRun() { return dryRunOverride != null ? dryRunOverride : GuardianConfig.DRY_RUN.get(); }
    public void setDryRun(boolean v) { dryRunOverride = v; history("dry-run set to " + v + " (until restart; set dryRun in config to persist)"); }
    public void pause() { paused = true; controller.restoreAll("paused"); history("paused"); }
    public void resume() { paused = false; history("resumed"); }
    public boolean paused() { return paused; }
    public void rescanNow() { lastScanMs = 0; }

    public void onPasturePlaced(net.minecraft.server.level.ServerPlayer p, net.minecraft.world.level.Level level, net.minecraft.core.BlockPos pos, boolean virtual) {
        state.rememberName(p.getUUID(), p.getGameProfile().getName());
        String msg = p.getGameProfile().getName() + " placed a " + (virtual ? "Virtual Pasture" : "regular pasture") + " at "
                + level.dimension().location() + " " + pos.getX() + " " + pos.getY() + " " + pos.getZ();
        history(msg);
        discord.post("🐾 " + msg);
    }
    public void stabilize() { forceStabilize = true; lastScanMs = 0; history("manual stabilize requested"); }

    /** Best known player name: online, Guardian's state, server profile cache, else the UUID. Caches what it finds. */
    public String nameOf(UUID id) {
        if (id == null) return "unknown";
        var p = server.getPlayerList().getPlayer(id);
        if (p != null) { state.rememberName(id, p.getGameProfile().getName()); return p.getGameProfile().getName(); }
        String n = state.knownName(id);
        if (n != null) return n;
        var cache = server.getProfileCache();
        if (cache != null) {
            var gp = cache.get(id);
            if (gp.isPresent()) { state.rememberName(id, gp.get().getName()); return gp.get().getName(); }
        }
        return id.toString();
    }

    /** "Name (uuid)" for logs and reports. */
    public String who(UUID id) { String n = nameOf(id); return n.equals(String.valueOf(id)) ? n : n + " (" + id + ")"; }

    public boolean isExempt(UUID id, String name) {
        for (String s : GuardianConfig.EXEMPT_PLAYERS.get())
            if (s.equalsIgnoreCase(id.toString()) || (name != null && s.equalsIgnoreCase(name))) return true;
        return false;
    }

    // --- accessors ---
    public MinecraftServer server() { return server; }
    public TickMonitor monitor() { return monitor; }
    public HealthState health() { return health.state(); }
    public InterventionController controller() { return controller; }
    public ProtectionRules protectionRules() { return rules; }
    public Snapshot lastSnapshot() { return lastSnapshot; }
    public WorldScanner scanner() { return scanner; }
    public StateStore state() { return state; }
    public Messenger messenger() { return messenger; }
    public DiscordWebhook discord() { return discord; }
    public FarmWatch farmWatch() { return farmWatch; }
    public CobblemonHook cobblemon() { return cobblemon; }
    public de.nimmerland.guardian.mc.BeProfiler profiler() { return profiler; }
    public de.nimmerland.guardian.mc.LagNotices notices() { return notices; }
    public de.nimmerland.guardian.mc.ToolWatch tools() { return tools; }
    /** Manual profile; results go to the notice system and the callback. */
    public boolean profileNow(int seconds, java.util.function.Consumer<de.nimmerland.guardian.mc.BeProfiler.Result> then) {
        return profiler.start(seconds, false, r -> { notices.onProfile(r); then.accept(r); });
    }
    public int newChunksPerMin() { return newChunksPerMin; }
    public int redstonePerSec() { return redstonePerSec; }
}
