package de.nimmerland.guardian;

import de.nimmerland.guardian.core.HealthState;
import de.nimmerland.guardian.core.InterventionController;
import de.nimmerland.guardian.mc.ChunkKey;
import de.nimmerland.guardian.mc.Snapshot;
import de.nimmerland.guardian.mc.TickMonitor;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Server-side clickable dashboard: a 6-row chest that vanilla clients can open. Items are buttons;
 * nothing can be taken out. Refreshed once per second while open.
 */
public final class GuardianMenu extends ChestMenu {
    private static final int HEALTH = 4, DRYRUN = 19, PAUSE = 21, STABILIZE = 23, RELOAD = 25;
    private static final int HOT_START = 27, TYPES_START = 36, HISTORY = 46, PROFILE = 47, REPORT = 48, NOTICES = 49, REFRESH = 50, CLOSE = 52;

    private final SimpleContainer box;
    private final ServerPlayer viewer;
    private final ChunkKey[] targets = new ChunkKey[54];
    private static final int PASTURES = 45;
    private boolean pastureMode, toolMode;
    private static final int TOOLS = 51;
    private final de.nimmerland.guardian.mc.ToolWatch.Action[] toolTargets = new de.nimmerland.guardian.mc.ToolWatch.Action[54];
    private int page;
    private final de.nimmerland.guardian.mc.PastureInfo[] pastureTargets = new de.nimmerland.guardian.mc.PastureInfo[54];

    private GuardianMenu(int id, Inventory inv, SimpleContainer box, ServerPlayer viewer) {
        super(MenuType.GENERIC_9x6, id, inv, box, 6);
        this.box = box;
        this.viewer = viewer;
        render();
    }

    public static void open(ServerPlayer p) {
        p.openMenu(new SimpleMenuProvider((id, inv, pl) -> new GuardianMenu(id, inv, new SimpleContainer(54), p),
                Component.literal("Nimmerland Guardian")));
    }

    public static void refreshOpen(MinecraftServer server) {
        for (ServerPlayer p : server.getPlayerList().getPlayers())
            if (p.containerMenu instanceof GuardianMenu m) { m.render(); m.broadcastChanges(); }
    }

    // ---- rendering ----
    private void render() {
        if (pastureMode) { renderPastures(); return; }
        if (toolMode) { renderTools(); return; }
        Guardian g = Guardian.get();
        Arrays.fill(targets, null);
        Arrays.fill(pastureTargets, null);
        for (int i = 0; i < 54; i++) box.setItem(i, filler());
        if (g == null) { box.setItem(HEALTH, item(Items.BARRIER, "Guardian is not running", ChatFormatting.RED)); return; }
        TickMonitor m = g.monitor();
        HealthState hs = g.health();
        Item healthItem = switch (hs) {
            case HEALTHY -> Items.LIME_CONCRETE; case ELEVATED -> Items.YELLOW_CONCRETE;
            case STRESSED -> Items.ORANGE_CONCRETE; case CRITICAL -> Items.RED_CONCRETE;
        };
        List<String> lore = new ArrayList<>(List.of(
                String.format(Locale.ROOT, "TPS %.1f   MSPT %.1f (p95 %.1f)", m.tps(), m.mspt(), m.msptP95()),
                "Memory " + TickMonitor.memory(),
                "GC " + m.gcCountPerMin() + "/min, " + m.gcTimePerMin() + " ms/min",
                "New chunks " + g.newChunksPerMin() + "/min, redstone " + g.redstonePerSec() + "/s"));
        List<InterventionController.Active> act = g.controller().active();
        lore.add("Interventions: " + (act.isEmpty() ? "none" : String.join(", ", act.stream().map(a -> a.intervention().id() + (a.simulated() ? " (sim)" : "")).toList())));
        box.setItem(HEALTH, item(healthItem, "Server " + hs, color(hs), lore));

        box.setItem(DRYRUN, g.dryRun()
                ? item(Items.YELLOW_DYE, "Dry-run: ON", ChatFormatting.YELLOW, List.of("Only logging, nothing is changed.", "Click to go LIVE (until restart)."))
                : item(Items.LIME_DYE, "Dry-run: OFF (live)", ChatFormatting.GREEN, List.of("Guardian acts for real.", "Click to switch back to dry-run.")));
        box.setItem(PAUSE, g.paused()
                ? item(Items.REDSTONE_TORCH, "Paused", ChatFormatting.RED, List.of("Click to resume."))
                : item(Items.CLOCK, "Running", ChatFormatting.GREEN, List.of("Click to pause (restores interventions).")));
        box.setItem(STABILIZE, item(Items.BEACON, "Stabilize now", ChatFormatting.AQUA, List.of("Apply the next intervention step", "and start a fresh scan.")));
        box.setItem(RELOAD, item(Items.BOOK, "Reload config", ChatFormatting.WHITE, List.of("Re-read config and state file.")));

        Snapshot s = g.lastSnapshot();
        int slot = HOT_START;
        if (s != null) {
            for (int i = 0; i < s.pileKeys.size() && slot < HOT_START + 9; i++, slot++) {
                targets[slot] = s.pileKeys.get(i);
                box.setItem(slot, item(Items.CHEST, "Item pile", ChatFormatting.RED, List.of(s.piles.get(i), "Click to teleport.")));
            }
            for (Map.Entry<ChunkKey, Snapshot.ChunkStat> e : s.topChunks(9)) {
                if (slot >= HOT_START + 9) break;
                if (targets[slot - 1] != null && e.getKey().equals(targets[slot - 1])) continue;
                Snapshot.ChunkStat c = e.getValue();
                targets[slot] = e.getKey();
                box.setItem(slot++, item(c.hoppers > c.entities ? Items.HOPPER : Items.SPAWNER, "Hotspot", ChatFormatting.GOLD,
                        List.of(e.getKey().describe(), c.entities + " entities (" + c.items + " items), " + c.tickers + " ticking BEs, " + c.hoppers + " hoppers", "Click to teleport.")));
            }
            int t = TYPES_START;
            for (Map.Entry<String, Integer> e : s.topTypes(5))
                box.setItem(t++, item(Items.PAPER, e.getValue() + "x " + e.getKey(), ChatFormatting.WHITE, List.of("Loaded entities of this type")));
        } else {
            box.setItem(HOT_START, item(Items.COMPASS, "No scan yet", ChatFormatting.GRAY, List.of("First scan runs shortly after start.")));
        }
        if (g.cobblemon() != null) {
            int t = TYPES_START + 5;
            Item pasture = BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath("cobblemon", "pasture"));
            if (pasture == Items.AIR) pasture = Items.HAY_BLOCK;
            List<Map.Entry<UUID, Integer>> top = g.cobblemon().pasturedCounts().entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(4).toList();
            int limit = GuardianConfig.PASTURE_MAX_PER_PLAYER.get();
            for (Map.Entry<UUID, Integer> e : top) {
                String name = g.nameOf(e.getKey());
                long w = g.state().pastureWarnedAt(e.getKey());
                box.setItem(t++, item(pasture, name + ": " + e.getValue() + " pastured", e.getValue() > limit ? ChatFormatting.RED : ChatFormatting.GREEN,
                        List.of("UUID " + e.getKey(), "Limit " + limit, w > 0 ? "Warned " + ((System.currentTimeMillis() - w) / 3_600_000) + "h ago" : "No warning")));
            }
        }
        List<String> hist = g.recentHistory(6);
        box.setItem(HISTORY, item(Items.WRITABLE_BOOK, "History", ChatFormatting.WHITE, hist.isEmpty() ? List.of("empty") : hist));
        box.setItem(REPORT, item(Items.MAP, "Full report in chat", ChatFormatting.WHITE, List.of("Click to print /guardian report.")));
        var profLast = g.profiler().last();
        box.setItem(PROFILE, g.profiler().running() ? item(Items.RECOVERY_COMPASS, "Timing block entities...", ChatFormatting.AQUA, List.of("Results arrive in chat."))
                : item(Items.SPYGLASS, "Time block entities (10s)", ChatFormatting.AQUA, profLast == null ? List.of("Finds expensive funnels, hoppers, machines.")
                : profLast.entries().stream().limit(4).map(e -> String.format(Locale.ROOT, "%.0f µs %s %d %d %d", e.microsPerTick(), e.blockId(), e.pos().getX(), e.pos().getY(), e.pos().getZ())).toList()));
        var ns = g.notices().notices();
        box.setItem(NOTICES, item(ns.isEmpty() ? Items.BELL : Items.REDSTONE_BLOCK, "Lag notices: " + ns.size(), ns.isEmpty() ? ChatFormatting.GREEN : ChatFormatting.RED,
                ns.isEmpty() ? List.of("No open notices.") : ns.stream().limit(5).map(de.nimmerland.guardian.mc.LagNotices::describe).toList()));
        box.setItem(REFRESH, item(Items.SUNFLOWER, "Refresh / rescan", ChatFormatting.WHITE, List.of("Starts a new scan now.")));
        box.setItem(CLOSE, item(Items.BARRIER, "Close", ChatFormatting.RED, List.of()));
        if (g.tools().enabled()) {
            var hs2 = g.tools().holders();
            List<String> tl = new ArrayList<>();
            tl.add(hs2.size() + " players with tracked tools");
            g.tools().recent(4).forEach(a -> tl.add(a.player + ": " + a.text));
            tl.add("Click for holders and the action log.");
            box.setItem(TOOLS, item(toolIcon(null), "Tool tracker", ChatFormatting.LIGHT_PURPLE, tl));
        }
        if (g.cobblemon() != null) box.setItem(PASTURES, item(pastureItem(), "Pasture browser", ChatFormatting.AQUA,
                List.of("All loaded pastures: owner, contents,", "breeding or farming. Click one to teleport.")));
    }

    private static Item pastureItem() {
        Item pasture = BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath("cobblemon", "pasture"));
        return pasture == Items.AIR ? Items.HAY_BLOCK : pasture;
    }

    private void renderPastures() {
        Guardian g = Guardian.get();
        Arrays.fill(targets, null);
        Arrays.fill(pastureTargets, null);
        for (int i = 0; i < 54; i++) box.setItem(i, filler());
        if (g == null || g.cobblemon() == null) { pastureMode = false; return; }
        List<de.nimmerland.guardian.mc.PastureInfo> all = new ArrayList<>(g.cobblemon().pastures());
        all.sort((a, b) -> Integer.compare(rank(a), rank(b)));
        int pages = Math.max(1, (all.size() + 44) / 45);
        page = Math.max(0, Math.min(page, pages - 1));
        Item virtualItem = BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath("virtualloot", "virtual_pasture"));
        if (virtualItem == Items.AIR) virtualItem = Items.MOSS_BLOCK;
        for (int i = 0; i < 45 && page * 45 + i < all.size(); i++) {
            var p = all.get(page * 45 + i);
            pastureTargets[i] = p;
            String kind = p.virtual() ? "Virtual" : switch (p.use()) { case BREEDING -> "Breeding"; case FARMING -> "FARMING"; case UNKNOWN -> "Not loaded"; default -> "Empty"; };
            ChatFormatting c = p.virtual() ? ChatFormatting.AQUA : p.use() == de.nimmerland.guardian.core.PastureClassifier.Use.FARMING ? ChatFormatting.RED : ChatFormatting.GREEN;
            List<String> lore = new ArrayList<>();
            lore.add(p.level().location() + "  " + p.coords());
            p.mons().stream().limit(12).forEach(m -> lore.add(" • " + m));
            if (p.mons().size() > 12) lore.add(" … +" + (p.mons().size() - 12) + " more");
            lore.add("Click to teleport.");
            box.setItem(i, item(p.virtual() ? virtualItem : pastureItem(), p.ownerName() + " – " + p.mons().size() + " – " + kind, c, lore));
        }
        if (all.isEmpty()) box.setItem(22, item(Items.COMPASS, "No pastures in loaded chunks", ChatFormatting.GRAY, List.of("Next scan updates this list.")));
        long farming = all.stream().filter(p -> !p.virtual() && p.use() == de.nimmerland.guardian.core.PastureClassifier.Use.FARMING).count();
        box.setItem(45, item(Items.ARROW, "Back", ChatFormatting.WHITE, List.of()));
        if (page > 0) box.setItem(48, item(Items.SPECTRAL_ARROW, "Previous page", ChatFormatting.WHITE, List.of()));
        box.setItem(49, item(Items.BOOK, "Page " + (page + 1) + "/" + pages, ChatFormatting.WHITE,
                List.of(all.size() + " pastures loaded", farming + " regular pastures used for farming")));
        if (page < pages - 1) box.setItem(50, item(Items.SPECTRAL_ARROW, "Next page", ChatFormatting.WHITE, List.of()));
        box.setItem(53, item(Items.BARRIER, "Close", ChatFormatting.RED, List.of()));
    }

    private static Item toolIcon(String label) {
        String path = label == null ? "structure_tool" : label.startsWith("Survival Tool Gun") ? "survival_structure_tool" : label.startsWith("Tool Gun") ? "structure_tool"
                : label.startsWith("Creative Magnetic") ? "creative_magnetic_gun" : label.startsWith("Magnetic") ? "magnetic_gun"
                : label.startsWith("Portable Structure") ? "portable_structure_container" : label.startsWith("Disposable") ? "disposable_vehicle_container" : "structure_tool";
        Item it = BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath("create_aeronautics_toolgun", path));
        return it == Items.AIR ? Items.BLAZE_ROD : it;
    }

    /** Rows 1-2: players holding tracked items. Rows 3-5: latest actions. Click = teleport to that spot. */
    private void renderTools() {
        Guardian g = Guardian.get();
        Arrays.fill(targets, null);
        Arrays.fill(pastureTargets, null);
        Arrays.fill(toolTargets, null);
        for (int i = 0; i < 54; i++) box.setItem(i, filler());
        if (g == null) { toolMode = false; return; }
        var tw = g.tools();
        var holders = tw.holders();
        for (int i = 0; i < 18 && i < holders.size(); i++) {
            var e = holders.get(i);
            var h = e.getValue();
            boolean online = g.server().getPlayerList().getPlayer(UUID.fromString(e.getKey())) != null;
            List<String> lore = new ArrayList<>();
            lore.add((online ? "Online" : "Offline") + "  ·  UUID " + e.getKey());
            if (h.items.isEmpty()) lore.add("Holds no tracked items now");
            h.items.forEach((k, v) -> lore.add(" • " + v + "x " + k));
            lore.add("First seen with tools: " + de.nimmerland.guardian.mc.ToolWatch.time(h.firstSeen));
            lore.add("Last checked: " + de.nimmerland.guardian.mc.ToolWatch.ago(h.lastSeen));
            if (h.lastAction != null) { lore.add("Last action " + de.nimmerland.guardian.mc.ToolWatch.ago(h.lastActionAt) + ":"); lore.add(" " + h.lastAction); }
            var last = tw.recentOf(e.getKey(), 1);
            if (!last.isEmpty()) { toolTargets[i] = last.get(0); lore.add("Click to teleport to the last action."); }
            String first = h.items.isEmpty() ? null : h.items.keySet().iterator().next();
            box.setItem(i, item(toolIcon(first), h.name + " – " + h.items.values().stream().mapToInt(Integer::intValue).sum() + " items", online ? ChatFormatting.GREEN : ChatFormatting.GRAY, lore));
        }
        if (holders.isEmpty()) box.setItem(4, item(Items.COMPASS, "Nobody holds a tracked tool yet", ChatFormatting.GRAY, List.of("Inventories are checked a few players per second.")));
        var actions = tw.recent(27);
        for (int i = 0; i < actions.size(); i++) {
            var a = actions.get(i);
            toolTargets[18 + i] = a;
            boolean bad = a.text.contains("DELETED") || a.text.contains("LAUNCHED");
            box.setItem(18 + i, item(toolIcon(a.tool), a.player + ": " + a.text, bad ? ChatFormatting.RED : ChatFormatting.WHITE,
                    List.of(de.nimmerland.guardian.mc.ToolWatch.time(a.time) + " (" + de.nimmerland.guardian.mc.ToolWatch.ago(a.time) + ")",
                            "With " + a.tool, "At " + de.nimmerland.guardian.mc.ToolWatch.where(a), "Click to teleport.")));
        }
        box.setItem(45, item(Items.ARROW, "Back", ChatFormatting.WHITE, List.of()));
        box.setItem(49, item(Items.BOOK, "Tool tracker", ChatFormatting.LIGHT_PURPLE, List.of("Top: players with tracked items", "Below: newest actions first",
                "Full log: logs/guardian-tools.log", "Chat: /guardian tools [player]")));
        box.setItem(53, item(Items.BARRIER, "Close", ChatFormatting.RED, List.of()));
    }

    static void teleportTo(ServerPlayer p, de.nimmerland.guardian.mc.ToolWatch.Action a) {
        ServerLevel level = p.server.getLevel(net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION, ResourceLocation.parse(a.dim)));
        if (level == null) return;
        p.closeContainer();
        p.teleportTo(level, a.x + 0.5, a.y + 1, a.z + 0.5, p.getYRot(), p.getXRot());
        Guardian.get().history(p.getGameProfile().getName() + " teleported to " + a.player + "'s tool action at " + de.nimmerland.guardian.mc.ToolWatch.where(a) + " via GUI");
    }

    private static int rank(de.nimmerland.guardian.mc.PastureInfo p) {
        if (p.virtual()) return 3;
        return switch (p.use()) { case FARMING -> 0; case BREEDING -> 1; default -> 2; };
    }

    private static ChatFormatting color(HealthState s) {
        return switch (s) { case HEALTHY -> ChatFormatting.GREEN; case ELEVATED -> ChatFormatting.YELLOW; case STRESSED -> ChatFormatting.GOLD; case CRITICAL -> ChatFormatting.RED; };
    }

    private static ItemStack filler() { return item(Items.GRAY_STAINED_GLASS_PANE, " ", ChatFormatting.DARK_GRAY, List.of()); }

    private static ItemStack item(Item it, String name, ChatFormatting c, List<String> lore) {
        ItemStack st = new ItemStack(it);
        st.set(DataComponents.CUSTOM_NAME, Component.literal(name).withStyle(s -> s.withItalic(false).withColor(c)));
        if (!lore.isEmpty())
            st.set(DataComponents.LORE, new ItemLore(lore.stream().map(l -> (Component) Component.literal(l).withStyle(s -> s.withItalic(false).withColor(ChatFormatting.GRAY))).toList()));
        return st;
    }

    private static ItemStack item(Item it, String name, ChatFormatting c) { return item(it, name, c, List.of()); }

    // ---- clicks: every click is consumed, nothing moves ----
    @Override
    public void clicked(int slot, int button, ClickType type, Player player) {
        Guardian g = Guardian.get();
        if (g != null && pastureMode && player == viewer && type == ClickType.PICKUP && slot >= 0 && slot < 54 && viewer.hasPermissions(3)) {
            if (slot < 45 && pastureTargets[slot] != null) { teleportTo(viewer, pastureTargets[slot]); return; }
            switch (slot) {
                case 45 -> { pastureMode = false; }
                case 48 -> page--;
                case 50 -> page++;
                case 53 -> { viewer.closeContainer(); return; }
                default -> {}
            }
            render();
            sendAllDataToRemote();
            return;
        }
        if (g != null && toolMode && player == viewer && type == ClickType.PICKUP && slot >= 0 && slot < 54 && viewer.hasPermissions(3)) {
            if (slot < 45 && toolTargets[slot] != null) { teleportTo(viewer, toolTargets[slot]); return; }
            if (slot == 45) toolMode = false;
            if (slot == 53) { viewer.closeContainer(); return; }
            render();
            sendAllDataToRemote();
            return;
        }
        if (g != null && player == viewer && type == ClickType.PICKUP && slot >= 0 && slot < 54 && viewer.hasPermissions(3)) {
            switch (slot) {
                case TOOLS -> { if (g.tools().enabled()) toolMode = true; }
                case PASTURES -> { if (g.cobblemon() != null) { pastureMode = true; page = 0; } }
                case DRYRUN -> g.setDryRun(!g.dryRun());
                case PAUSE -> { if (g.paused()) g.resume(); else g.pause(); }
                case STABILIZE -> g.stabilize();
                case RELOAD -> g.reload();
                case REFRESH -> g.rescanNow();
                case PROFILE -> g.profileNow(10, r -> GuardianCommands.send(viewer, GuardianCommands.profileLines(r)));
                case NOTICES -> { viewer.closeContainer(); viewer.server.getCommands().performPrefixedCommand(viewer.createCommandSourceStack(), "guardian notices"); return; }
                case HISTORY -> { viewer.closeContainer(); GuardianCommands.send(viewer, g.recentHistory(15)); return; }
                case REPORT -> { viewer.closeContainer(); GuardianCommands.send(viewer, GuardianCommands.reportLines(g)); return; }
                case CLOSE -> { viewer.closeContainer(); return; }
                default -> { if (targets[slot] != null) { teleport(viewer, targets[slot]); return; } }
            }
            render();
        }
        sendAllDataToRemote();
    }

    static void teleport(ServerPlayer p, ChunkKey key) {
        ServerLevel level = p.server.getLevel(key.level());
        if (level == null) return;
        p.closeContainer();
        ChunkPos cp = new ChunkPos(key.pos());
        int x = cp.getMiddleBlockX(), z = cp.getMiddleBlockZ();
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
        if (y <= level.getMinBuildHeight()) y = 100; // void/unknown: hover
        p.teleportTo(level, x + 0.5, y + 1, z + 0.5, p.getYRot(), p.getXRot());
        Guardian.get().history(p.getGameProfile().getName() + " teleported to " + key.describe() + " via GUI");
    }

    static void teleportTo(ServerPlayer p, de.nimmerland.guardian.mc.PastureInfo info) {
        ServerLevel level = p.server.getLevel(info.level());
        if (level == null) return;
        p.closeContainer();
        p.teleportTo(level, info.pos().getX() + 0.5, info.pos().getY() + 1, info.pos().getZ() + 0.5, p.getYRot(), p.getXRot());
        Guardian.get().history(p.getGameProfile().getName() + " teleported to " + info.ownerName() + "'s pasture at " + info.coords() + " via GUI");
    }

    @Override public ItemStack quickMoveStack(Player player, int index) { return ItemStack.EMPTY; }
    @Override public boolean stillValid(Player player) { return Guardian.active(); }
}
