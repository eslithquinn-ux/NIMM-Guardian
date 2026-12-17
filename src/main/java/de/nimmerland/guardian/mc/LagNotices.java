package de.nimmerland.guardian.mc;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import de.nimmerland.guardian.Guardian;
import de.nimmerland.guardian.GuardianConfig;
import de.nimmerland.guardian.core.Cooldowns;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.BossEvent;
import net.minecraft.world.level.Level;

/**
 * Lag notices for player builds (Create funnels, chutes, hoppers, ...). Records who placed tracked
 * blocks, and when a timed profile shows one is too expensive, shows its placer a boss bar that stays
 * until the block is fixed (re-measured cheap) or removed, plus a chat message with clickable
 * coordinates. Never changes the world.
 */
public final class LagNotices {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public static final class Notice {
        public String dim; public long pos; public String blockId; public String owner; public String ownerName;
        public double micros; public long createdAt; public long lastMeasured;
        BlockPos blockPos() { return BlockPos.of(pos); }
        String coords() { BlockPos p = blockPos(); return p.getX() + " " + p.getY() + " " + p.getZ(); }
    }
    private static final class Data {
        Map<String, String> placers = new HashMap<>();
        Map<String, Notice> notices = new LinkedHashMap<>();
    }

    private final Path file;
    private Data data = new Data();
    private boolean dirty;
    private final Map<UUID, ServerBossEvent> bars = new HashMap<>();
    private final Cooldowns chatCooldown = new Cooldowns();
    private List<Pattern> patterns = List.of();
    private long lastAutoProfile;

    public LagNotices(Path file) { this.file = file; }

    public void reload() {
        List<Pattern> ps = new ArrayList<>();
        for (String s : GuardianConfig.NOTICE_BLOCKS.get())
            ps.add(Pattern.compile(Pattern.quote(s).replace("*", "\\E.*\\Q")));
        patterns = ps;
    }

    public boolean tracked(String blockId) {
        for (Pattern p : patterns) if (p.matcher(blockId).matches()) return true;
        return false;
    }

    private static String key(String dim, long pos) { return dim + "|" + pos; }

    // ---- persistence ----
    public void load() {
        reload();
        if (!Files.exists(file)) return;
        try (Reader r = Files.newBufferedReader(file)) {
            Data d = GSON.fromJson(r, Data.class);
            if (d != null) { data = d; if (data.placers == null) data.placers = new HashMap<>(); if (data.notices == null) data.notices = new LinkedHashMap<>(); }
        } catch (IOException | RuntimeException e) { Guardian.LOG.warn("[Guardian] Could not read {}: {}", file, e.toString()); }
    }

    public void saveIfDirty() {
        if (!dirty) return;
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            try (Writer w = Files.newBufferedWriter(tmp)) { GSON.toJson(data, w); }
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            dirty = false;
        } catch (IOException e) { Guardian.LOG.warn("[Guardian] Could not save {}: {}", file, e.toString()); }
    }

    // ---- events ----
    public void onPlace(Level level, BlockPos pos, String blockId, UUID player) {
        if (!tracked(blockId)) return;
        if (data.placers.size() >= 200_000) return;
        data.placers.put(key(level.dimension().location().toString(), pos.asLong()), player.toString());
        dirty = true;
    }

    public void onBreak(Level level, BlockPos pos) {
        String k = key(level.dimension().location().toString(), pos.asLong());
        if (data.placers.remove(k) != null) dirty = true;
        Notice n = data.notices.get(k);
        if (n != null) resolve(k, n, "removed");
    }

    public void onLogin(ServerPlayer p) {
        syncBars();
        for (Notice n : data.notices.values()) if (p.getUUID().toString().equals(n.owner)) sendChat(p, n);
    }

    // ---- profiling results ----
    public void onProfile(BeProfiler.Result r) {
        Guardian g = Guardian.get();
        double threshold = GuardianConfig.NOTICE_MICROS.get();
        Set<String> measured = new HashSet<>();
        for (BeProfiler.Entry e : r.entries()) {
            String dim = e.level().location().toString();
            String k = key(dim, e.pos().asLong());
            measured.add(k);
            Notice n = data.notices.get(k);
            if (n != null) { n.micros = e.microsPerTick(); n.lastMeasured = r.takenAtMs(); dirty = true; }
            if (e.microsPerTick() < threshold || !tracked(e.blockId()) || n != null) continue;
            String placer = data.placers.get(k);
            n = new Notice();
            n.dim = dim; n.pos = e.pos().asLong(); n.blockId = e.blockId(); n.micros = e.microsPerTick();
            n.createdAt = n.lastMeasured = r.takenAtMs();
            n.owner = placer;
            n.ownerName = placer == null ? null : name(UUID.fromString(placer));
            data.notices.put(k, n);
            dirty = true;
            String where = pretty(n);
            if (placer == null) {
                g.messenger().staff("expensive " + n.blockId + " at " + where + " (" + ms(n.micros) + " ms/tick), placer unknown (placed before Guardian was installed)");
            } else {
                g.history("lag notice -> " + n.ownerName + ": " + n.blockId + " at " + where + " costs " + ms(n.micros) + " ms/tick");
                ServerPlayer p = g.server().getPlayerList().getPlayer(UUID.fromString(placer));
                if (p != null) sendChat(p, n);
            }
        }
        // Re-measured notices that are now cheap are resolved (hysteresis: below half the threshold).
        for (Map.Entry<String, Notice> e : new ArrayList<>(data.notices.entrySet())) {
            Notice n = e.getValue();
            if (n.lastMeasured == r.takenAtMs() && n.micros < threshold / 2) resolve(e.getKey(), n, "now " + ms(n.micros) + " ms/tick");
            else if (!measured.contains(e.getKey()) && blockGone(n)) resolve(e.getKey(), n, "block changed");
            else if (!measured.contains(e.getKey()) && chunkLoaded(n)) resolve(e.getKey(), n, "now negligible");
        }
        syncBars();
    }

    private boolean chunkLoaded(Notice n) {
        ServerLevel l = level(n);
        return l != null && l.isLoaded(n.blockPos());
    }

    private boolean blockGone(Notice n) {
        ServerLevel l = level(n);
        if (l == null || !l.isLoaded(n.blockPos())) return false;
        return !BuiltInRegistries.BLOCK.getKey(l.getBlockState(n.blockPos()).getBlock()).toString().equals(n.blockId);
    }

    private ServerLevel level(Notice n) {
        return Guardian.get().server().getLevel(ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(n.dim)));
    }

    private void resolve(String k, Notice n, String why) {
        data.notices.remove(k);
        dirty = true;
        Guardian g = Guardian.get();
        g.history("lag notice resolved: " + n.blockId + " at " + pretty(n) + " (" + why + ")");
        if (n.owner != null) g.messenger().tell(UUID.fromString(n.owner), "Thanks! Your " + label(n.blockId) + " at " + n.coords() + " is fixed. The notice is gone.");
        syncBars();
    }

    // ---- periodic ----
    public void secondTick(BeProfiler profiler) {
        long now = System.currentTimeMillis();
        if (!GuardianConfig.NOTICES_ENABLED.get()) { clearBars(); return; }
        long every = GuardianConfig.NOTICE_RECHECK_MIN.get() * 60_000L;
        if (!profiler.running() && now - lastAutoProfile >= every) {
            lastAutoProfile = now;
            profiler.start(8, true, this::onProfile);
        }
        long remind = GuardianConfig.NOTICE_REMIND_MIN.get() * 60_000L;
        for (Notice n : data.notices.values()) {
            if (n.owner == null) continue;
            ServerPlayer p = Guardian.get().server().getPlayerList().getPlayer(UUID.fromString(n.owner));
            if (p != null && chatCooldown.tryAcquire(n.owner + "|" + n.pos, now, remind)) sendChat(p, n);
        }
        if (now / 1000 % 5 == 0) syncBars();
    }

    private void syncBars() {
        Map<UUID, List<Notice>> byOwner = new HashMap<>();
        if (GuardianConfig.NOTICES_ENABLED.get())
            for (Notice n : data.notices.values()) if (n.owner != null) byOwner.computeIfAbsent(UUID.fromString(n.owner), k -> new ArrayList<>()).add(n);
        for (Map.Entry<UUID, ServerBossEvent> e : new ArrayList<>(bars.entrySet()))
            if (!byOwner.containsKey(e.getKey())) { e.getValue().removeAllPlayers(); bars.remove(e.getKey()); }
        for (Map.Entry<UUID, List<Notice>> e : byOwner.entrySet()) {
            Notice first = e.getValue().get(0);
            Component title = Component.literal("⚠ Lag notice: your " + label(first.blockId) + " at " + first.coords()
                    + (e.getValue().size() > 1 ? " (+" + (e.getValue().size() - 1) + " more)" : "") + " needs fixing - see chat").withStyle(ChatFormatting.YELLOW);
            ServerBossEvent bar = bars.computeIfAbsent(e.getKey(), k -> new ServerBossEvent(title, BossEvent.BossBarColor.RED, BossEvent.BossBarOverlay.PROGRESS));
            bar.setName(title);
            bar.setProgress(1f);
            ServerPlayer p = Guardian.get().server().getPlayerList().getPlayer(e.getKey());
            if (p != null && !bar.getPlayers().contains(p)) bar.addPlayer(p);
        }
    }

    public void clearBars() { for (ServerBossEvent b : bars.values()) b.removeAllPlayers(); bars.clear(); }

    private void sendChat(ServerPlayer p, Notice n) {
        MutableComponent coords = Component.literal("[" + n.coords() + "]").withStyle(s -> s.withColor(ChatFormatting.AQUA).withUnderlined(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, n.coords()))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal("Click to copy the coordinates"))));
        MutableComponent msg = Component.literal("[Guardian] ").withStyle(ChatFormatting.GOLD)
                .append(Component.literal("Your " + label(n.blockId) + " at ").withStyle(ChatFormatting.YELLOW))
                .append(coords)
                .append(Component.literal(" in " + n.dim.replace("minecraft:", "") + " uses " + ms(n.micros) + " ms every tick ("
                        + String.format(Locale.ROOT, "%.0f", n.micros / 500.0) + "% of the server's tick budget). "
                        + GuardianConfig.NOTICE_FIX_HINT.get() + " This notice stays until it's fixed.").withStyle(ChatFormatting.YELLOW));
        if (p.hasPermissions(2)) msg.append(Component.literal(" [TP]").withStyle(s -> s.withColor(ChatFormatting.AQUA).withUnderlined(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/execute in " + n.dim + " run tp @s " + n.coords()))));
        p.sendSystemMessage(msg);
    }

    private static String label(String blockId) {
        String path = blockId.substring(blockId.indexOf(':') + 1).replace('_', ' ');
        return blockId.startsWith("create:") ? "Create " + path : path;
    }

    private static String pretty(Notice n) { return n.dim + " " + n.coords(); }
    private static String ms(double micros) { return String.format(Locale.ROOT, "%.2f", micros / 1000.0); }

    private String name(UUID id) {
        ServerPlayer p = Guardian.get().server().getPlayerList().getPlayer(id);
        if (p != null) return p.getGameProfile().getName();
        var cache = Guardian.get().server().getProfileCache();
        return cache == null ? id.toString() : cache.get(id).map(gp -> gp.getName()).orElse(id.toString());
    }

    public List<Notice> notices() { return List.copyOf(data.notices.values()); }
    public static ChunkKey chunkOf(Notice n) {
        BlockPos p = n.blockPos();
        return new ChunkKey(ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(n.dim)), net.minecraft.world.level.ChunkPos.asLong(p.getX() >> 4, p.getZ() >> 4));
    }
    public static String describe(Notice n) {
        return label(n.blockId) + " at " + pretty(n) + ": " + ms(n.micros) + " ms/tick, owner " + (n.ownerName == null ? "unknown" : n.ownerName);
    }
}
