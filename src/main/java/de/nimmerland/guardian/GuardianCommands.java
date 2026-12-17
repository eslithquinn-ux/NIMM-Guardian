package de.nimmerland.guardian;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import de.nimmerland.guardian.core.InterventionController;
import de.nimmerland.guardian.mc.ChunkKey;
import de.nimmerland.guardian.mc.Snapshot;
import de.nimmerland.guardian.mc.TickMonitor;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.fml.ModList;

public final class GuardianCommands {
    private GuardianCommands() {}

    public static void register(CommandDispatcher<CommandSourceStack> d) {
        d.register(Commands.literal("guardian").requires(s -> s.hasPermission(3))
                .executes(c -> openOrStatus(c))
                .then(Commands.literal("gui").executes(c -> openOrStatus(c)))
                .then(Commands.literal("tp").then(Commands.argument("dim", StringArgumentType.string()).then(Commands.argument("chunk", com.mojang.brigadier.arguments.LongArgumentType.longArg())
                        .executes(c -> tp(c, StringArgumentType.getString(c, "dim"), com.mojang.brigadier.arguments.LongArgumentType.getLong(c, "chunk"))))))
                .then(Commands.literal("profile").executes(c -> profile(c, 10))
                        .then(Commands.argument("seconds", com.mojang.brigadier.arguments.IntegerArgumentType.integer(6, 60)).executes(c -> profile(c, com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "seconds")))))
                .then(Commands.literal("tools").executes(c -> run(c, g -> tools(g, null)))
                        .then(Commands.argument("player", StringArgumentType.word()).executes(c -> run(c, g -> tools(g, StringArgumentType.getString(c, "player"))))))
                .then(Commands.literal("notices").executes(c -> run(c, GuardianCommands::notices)))
                .then(Commands.literal("status").executes(c -> run(c, GuardianCommands::status)))
                .then(Commands.literal("report").executes(c -> run(c, GuardianCommands::report)))
                .then(Commands.literal("hotspots").executes(c -> run(c, GuardianCommands::hotspots)))
                .then(Commands.literal("entities").executes(c -> run(c, GuardianCommands::entities)))
                .then(Commands.literal("pastures").executes(c -> run(c, GuardianCommands::pastures)))
                .then(Commands.literal("history").executes(c -> run(c, g -> g.recentHistory(15))))
                .then(Commands.literal("player").then(Commands.argument("name", StringArgumentType.word())
                        .executes(c -> run(c, g -> player(g, StringArgumentType.getString(c, "name"))))))
                .then(Commands.literal("stabilize").executes(c -> run(c, g -> { g.stabilize(); return List.of("Stabilize step queued" + (g.dryRun() ? " (dry-run: actions are only logged)." : ".")); })))
                .then(Commands.literal("dryrun").executes(c -> run(c, g -> List.of("Dry-run is " + (g.dryRun() ? "ON" : "OFF"))))
                        .then(Commands.argument("enabled", BoolArgumentType.bool())
                                .executes(c -> run(c, g -> { g.setDryRun(BoolArgumentType.getBool(c, "enabled")); return List.of("Dry-run is now " + (g.dryRun() ? "ON" : "OFF") + " until restart."); }))))
                .then(Commands.literal("reload").executes(c -> run(c, g -> { g.reload(); return List.of("Reloaded."); })))
                .then(Commands.literal("pause").executes(c -> run(c, g -> { g.pause(); return List.of("Guardian paused; active interventions restored."); })))
                .then(Commands.literal("resume").executes(c -> run(c, g -> { g.resume(); return List.of("Guardian resumed."); }))));
    }

    private static int profile(CommandContext<CommandSourceStack> c, int seconds) {
        Guardian g = Guardian.get();
        if (g == null) return 0;
        CommandSourceStack src = c.getSource();
        boolean ok = g.profileNow(seconds, r -> { for (String l : profileLines(r)) { Component comp = render(l); src.sendSuccess(() -> comp, false); } });
        src.sendSuccess(() -> Component.literal(ok ? "Timing block entities for " + Math.max(6, seconds) + "s..." : "A profile is already running, try again in a few seconds."), false);
        return ok ? 1 : 0;
    }

    static List<String> profileLines(de.nimmerland.guardian.mc.BeProfiler.Result r) {
        List<String> l = new ArrayList<>();
        l.add("§6Costliest block entities§r (" + r.seconds() + "s sample, µs per tick; 50,000 µs = whole tick):");
        r.entries().stream().limit(10).forEach(e -> l.add(tpLine(e.chunk(), String.format(Locale.ROOT, " %6.0f µs  %s at %d %d %d (%s)",
                e.microsPerTick(), e.blockId(), e.pos().getX(), e.pos().getY(), e.pos().getZ(), e.level().location()))));
        if (r.entries().isEmpty()) l.add(" nothing above 20 µs/tick");
        return l;
    }

    private static List<String> notices(Guardian g) {
        List<String> l = new ArrayList<>();
        var ns = g.notices().notices();
        l.add("Open lag notices: " + ns.size());
        for (var n : ns) l.add(tpLine(de.nimmerland.guardian.mc.LagNotices.chunkOf(n), " " + de.nimmerland.guardian.mc.LagNotices.describe(n)));
        if (g.cobblemon() != null) l.add("Sent-out Pokémon left far from owners: " + g.cobblemon().leftOutCount());
        return l;
    }

    private static int openOrStatus(CommandContext<CommandSourceStack> c) {
        if (c.getSource().getEntity() instanceof net.minecraft.server.level.ServerPlayer p && Guardian.active()) { GuardianMenu.open(p); return 1; }
        return run(c, GuardianCommands::status);
    }

    private static int tp(CommandContext<CommandSourceStack> c, String dim, long chunk) {
        if (!(c.getSource().getEntity() instanceof net.minecraft.server.level.ServerPlayer p) || !Guardian.active()) return 0;
        var key = net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION, net.minecraft.resources.ResourceLocation.parse(dim));
        GuardianMenu.teleport(p, new ChunkKey(key, chunk));
        return 1;
    }

    /** Lines starting with "@tp dim chunk|text" get a clickable [TP] button; "@buttons" adds the action bar. */
    static void send(net.minecraft.server.level.ServerPlayer p, List<String> lines) {
        for (String line : lines) p.sendSystemMessage(render(line));
    }

    private static Component render(String line) {
        if (line.startsWith("@buttons")) {
            var m = Component.empty();
            m.append(button("[Open GUI]", "/guardian gui", net.minecraft.ChatFormatting.AQUA)).append(" ");
            m.append(button("[Report]", "/guardian report", net.minecraft.ChatFormatting.WHITE)).append(" ");
            m.append(button("[Hotspots]", "/guardian hotspots", net.minecraft.ChatFormatting.GOLD)).append(" ");
            m.append(button("[History]", "/guardian history", net.minecraft.ChatFormatting.GRAY)).append(" ");
            m.append(button("[Stabilize]", "/guardian stabilize", net.minecraft.ChatFormatting.GREEN));
            return m;
        }
        if (line.startsWith("@xyz ")) {
            int bar = line.indexOf('|');
            String[] parts = line.substring(5, bar).split(" ");
            return Component.literal(line.substring(bar + 1) + " ").append(button("[TP]", "/execute in " + parts[0] + " run tp @s " + parts[1] + " " + (Integer.parseInt(parts[2]) + 1) + " " + parts[3], net.minecraft.ChatFormatting.AQUA));
        }
        if (line.startsWith("@tp ")) {
            int bar = line.indexOf('|');
            String[] parts = line.substring(4, bar).split(" ");
            return Component.literal(line.substring(bar + 1) + " ").append(button("[TP]", "/guardian tp \"" + parts[0] + "\" " + parts[1], net.minecraft.ChatFormatting.AQUA));
        }
        return Component.literal(line);
    }

    private static Component button(String text, String cmd, net.minecraft.ChatFormatting color) {
        return Component.literal(text).withStyle(s -> s.withColor(color).withUnderlined(true)
                .withClickEvent(new net.minecraft.network.chat.ClickEvent(net.minecraft.network.chat.ClickEvent.Action.RUN_COMMAND, cmd))
                .withHoverEvent(new net.minecraft.network.chat.HoverEvent(net.minecraft.network.chat.HoverEvent.Action.SHOW_TEXT, Component.literal(cmd))));
    }

    private static String tpLine(ChunkKey k, String text) { return "@tp " + k.level().location() + " " + k.pos() + "|" + text; }

    static List<String> reportLines(Guardian g) { return report(g); }

    private static int run(CommandContext<CommandSourceStack> c, Function<Guardian, List<String>> f) {
        Guardian g = Guardian.get();
        if (g == null) { c.getSource().sendFailure(Component.literal("Guardian is not running.")); return 0; }
        for (String line : f.apply(g)) { Component comp = render(line); c.getSource().sendSuccess(() -> comp, false); }
        return 1;
    }

    private static List<String> status(Guardian g) {
        TickMonitor m = g.monitor();
        List<String> l = new ArrayList<>();
        l.add(String.format(Locale.ROOT, "§6Guardian§r %s | %s%s", g.health(), g.dryRun() ? "§edry-run§r" : "§alive§r", g.paused() ? " | §cpaused§r" : ""));
        l.add(String.format(Locale.ROOT, "TPS %.1f | MSPT %.1f (p95 %.1f, 1m %.1f)", m.tps(), m.mspt(), m.msptP95(), m.msptMinuteAvg()));
        l.add("Memory " + TickMonitor.memory() + " | GC " + m.gcCountPerMin() + "/min, " + m.gcTimePerMin() + " ms/min");
        l.add("New chunks " + g.newChunksPerMin() + "/min | redstone updates " + g.redstonePerSec() + "/s");
        List<InterventionController.Active> a = g.controller().active();
        l.add("Interventions: " + (a.isEmpty() ? "none" : String.join(", ", a.stream().map(x -> x.intervention().id() + (x.simulated() ? " (sim)" : "")).toList())));
        Snapshot s = g.lastSnapshot();
        if (s != null) l.add("Last scan " + ((System.currentTimeMillis() - s.takenAtMs) / 1000) + "s ago");
        l.add("@buttons");
        return l;
    }

    private static List<String> report(Guardian g) {
        List<String> l = new ArrayList<>(status(g));
        Snapshot s = g.lastSnapshot();
        if (s == null) { l.add("No scan yet."); return l; }
        s.levels.forEach((name, ls) -> l.add(String.format(Locale.ROOT, "%s: %d entities, %d ticking BEs (%d hoppers), %d loaded / %d force-loaded chunks, %d pastures",
                name, ls.entities, ls.tickers, ls.hoppers, ls.loadedChunks, ls.forcedChunks, ls.pastures)));
        for (int i = 0; i < s.piles.size(); i++) l.add(tpLine(s.pileKeys.get(i), "§cItem pile§r " + s.piles.get(i)));
        l.add("Cleanup-eligible in hotspots: " + s.cleanupEligible + (s.truncated ? " (scan truncated at entity cap)" : ""));
        l.addAll(s.notes);
        if (g.health().atLeast(de.nimmerland.guardian.core.HealthState.STRESSED) && ModList.get().isLoaded("spark"))
            l.add("Tip: for method-level detail run /spark profiler start --timeout 60");
        return l;
    }

    private static List<String> hotspots(Guardian g) {
        Snapshot s = g.lastSnapshot();
        if (s == null) return List.of("No scan yet.");
        List<String> l = new ArrayList<>();
        for (int i = 0; i < s.piles.size(); i++) l.add(tpLine(s.pileKeys.get(i), "§cItem pile§r " + s.piles.get(i)));
        l.add("Top chunks (entities / ticking BEs / hoppers):");
        for (Map.Entry<ChunkKey, Snapshot.ChunkStat> e : s.topChunks(10))
            l.add(tpLine(e.getKey(), " " + e.getKey().describe() + ": " + e.getValue().entities + " / " + e.getValue().tickers + " / " + e.getValue().hoppers));
        Map<ChunkKey, Integer> deaths = g.farmWatch().lastWindow();
        deaths.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(3)
                .forEach(e -> l.add(" mob deaths " + e.getValue() + " at " + e.getKey().describe()));
        return l;
    }

    private static List<String> entities(Guardian g) {
        Snapshot s = g.lastSnapshot();
        if (s == null) return List.of("No scan yet.");
        List<String> l = new ArrayList<>();
        l.add("Top entity types:");
        for (Map.Entry<String, Integer> e : s.topTypes(12)) l.add(" " + e.getValue() + "  " + e.getKey());
        return l;
    }

    private static List<String> pastures(Guardian g) {
        if (g.cobblemon() == null) return List.of("Cobblemon not loaded.");
        Map<UUID, Integer> c = g.cobblemon().pasturedCounts();
        List<String> l = new ArrayList<>();
        l.add("Pastured Pokémon in loaded chunks (limit " + GuardianConfig.PASTURE_MAX_PER_PLAYER.get() + ", recall "
                + (GuardianConfig.PASTURE_RECALL_ENABLED.get() ? "on" : "warn-only") + "):");
        c.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(10).forEach(e -> {
            long w = g.state().pastureWarnedAt(e.getKey());
            l.add(" " + g.nameOf(e.getKey()) + ": " + e.getValue()
                    + (g.cobblemon().virtualCounts().getOrDefault(e.getKey(), 0) > 0 ? " (+" + g.cobblemon().virtualCounts().get(e.getKey()) + " virtual)" : "")
                    + (w > 0 ? " (warned " + ((System.currentTimeMillis() - w) / 3_600_000) + "h ago)" : ""));
        });
        if (c.isEmpty()) l.add(" none");
        var farming = g.cobblemon().pastures().stream().filter(p -> !p.virtual() && p.use() == de.nimmerland.guardian.core.PastureClassifier.Use.FARMING).toList();
        l.add("Regular pastures used for farming: " + farming.size() + (GuardianConfig.PASTURE_BREEDING_ONLY.get() ? "" : " (breedingOnly off)"));
        farming.stream().limit(10).forEach(p -> l.add(tpLine(new ChunkKey(p.level(), net.minecraft.world.level.ChunkPos.asLong(p.pos().getX() >> 4, p.pos().getZ() >> 4)),
                " " + p.ownerName() + ": " + p.mons().size() + " mons at " + p.coords() + " (" + String.join(", ", p.mons().stream().limit(4).toList()) + (p.mons().size() > 4 ? ", …" : "") + ")")));
        return l;
    }

    private static List<String> player(Guardian g, String name) {
        List<String> l = new ArrayList<>();
        UUID id = null;
        var online = g.server().getPlayerList().getPlayerByName(name);
        if (online != null) id = online.getUUID();
        if (id == null) id = g.state().idByName(name);
        if (id == null && g.cobblemon() != null)
            for (var e : g.cobblemon().ownerNames().entrySet()) if (e.getValue().equalsIgnoreCase(name)) id = e.getKey();
        if (id == null) return List.of("Unknown player (must be online or own a pasture in loaded chunks).");
        l.add(g.nameOf(id) + " (" + id + ")" + (online != null ? " online" : "") + (g.isExempt(id, name) ? " [exempt]" : ""));
        if (g.cobblemon() != null) {
            l.add(" pastured: " + g.cobblemon().pasturedCounts().getOrDefault(id, 0));
            long w = g.state().pastureWarnedAt(id);
            if (w > 0) l.add(" pasture warning " + ((System.currentTimeMillis() - w) / 3_600_000) + "h ago");
        }
        String suffix = "|" + id;
        g.state().farmWarningsView().forEach((k, v) -> { if (k.endsWith(suffix)) l.add(" farm warnings at " + k.substring(0, k.length() - suffix.length()) + ": " + v); });
        return l;
    }

    private static List<String> tools(Guardian g, String name) {
        var tw = g.tools();
        List<String> l = new ArrayList<>();
        if (!tw.enabled()) return List.of("Tool tracker is off (toolTracker.enabled).");
        if (name == null) {
            var hs = tw.holders();
            l.add("§dPlayers with tracked tools§r (" + hs.size() + "):");
            hs.stream().limit(15).forEach(e -> l.add(" " + e.getValue().name + ": " + (e.getValue().items.isEmpty() ? "none now" : e.getValue().items.entrySet().stream()
                    .map(x -> x.getValue() + "x " + x.getKey()).reduce((a, b) -> a + ", " + b).orElse("")) + " (checked " + de.nimmerland.guardian.mc.ToolWatch.ago(e.getValue().lastSeen) + ")"));
            l.add("§dLatest actions:");
            tw.recent(10).forEach(a -> l.add(toolLine(a, true)));
            l.add("Per player: /guardian tools <name>   Full log: logs/guardian-tools.log");
            return l;
        }
        var online = g.server().getPlayerList().getPlayerByName(name);
        UUID id = online != null ? online.getUUID() : g.state().idByName(name);
        if (id == null) for (var e : tw.holders()) if (e.getValue().name != null && e.getValue().name.equalsIgnoreCase(name)) id = UUID.fromString(e.getKey());
        if (id == null) return List.of("No tool data for " + name + ".");
        var acts = tw.recentOf(id.toString(), 15);
        l.add("§dTool actions of " + g.nameOf(id) + "§r (" + acts.size() + " most recent):");
        acts.forEach(a -> l.add(toolLine(a, false)));
        if (acts.isEmpty()) l.add(" none recorded");
        return l;
    }

    private static String toolLine(de.nimmerland.guardian.mc.ToolWatch.Action a, boolean withName) {
        return "@xyz " + a.dim + " " + a.x + " " + a.y + " " + a.z + "| " + de.nimmerland.guardian.mc.ToolWatch.ago(a.time) + ": " + (withName ? a.player + " " : "") + a.text + " [" + a.tool + "] at " + de.nimmerland.guardian.mc.ToolWatch.where(a);
    }
}
