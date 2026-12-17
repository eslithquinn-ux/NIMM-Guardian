package de.nimmerland.guardian.mc;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import de.nimmerland.guardian.Guardian;
import de.nimmerland.guardian.GuardianConfig;
import de.nimmerland.guardian.core.ToolActions;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/**
 * Tracks who holds items of watched mods (default: Create Aeronautics Toolgun) and what they do with them.
 * <p>Cost model, so it can never lag the server:
 * <ul>
 * <li>A read-only network tap per player only looks at the payload id; for watched, non-ignored actions it
 * puts one small record in a bounded queue. It never blocks, never changes or drops packets.</li>
 * <li>The server thread drains at most 100 queued actions per second.</li>
 * <li>Inventories are checked for at most 2 online players per second (about 70 slots each).</li>
 * <li>Log file writes and Discord posts are batched; Discord is sent asynchronously.</li>
 * </ul>
 */
public final class ToolWatch {
    private static final String TAP = "nimmerland_guardian_tooltap";
    private static final int INBOX_MAX = 2000, RECENT_MAX = 300, DRAIN_PER_SECOND = 100, PLAYERS_PER_SECOND = 2;
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss");
    private static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm");

    /** Raw action from the network thread. */
    private record Raw(long time, UUID player, String action, String details) {}

    /** One logged action (also persisted). */
    public static final class Action {
        public long time;
        public String player, uuid, tool, action, text, dim, details;
        public int x, y, z;
    }

    /** What one player holds. Counts are from the last inventory check. */
    public static final class Holder {
        public String name;
        public Map<String, Integer> items = new TreeMap<>();
        public long firstSeen, lastSeen, lastActionAt;
        public String lastAction;
    }

    private static final class Data {
        Map<String, Holder> holders = new TreeMap<>();
        List<Action> recent = new ArrayList<>();
    }

    private final Path file, logFile;
    private final ConcurrentLinkedQueue<Raw> inbox = new ConcurrentLinkedQueue<>();
    private final AtomicInteger inboxSize = new AtomicInteger();
    private final ArrayDeque<Action> recent = new ArrayDeque<>();
    private final Map<String, Holder> holders = new TreeMap<>();
    private final List<String> logBuffer = new ArrayList<>(), discordBuffer = new ArrayList<>();
    private final Map<String, Long> useCooldown = new HashMap<>();
    private volatile List<String> namespaces = List.of(), ignored = List.of();
    private volatile boolean enabled;
    private int scanCursor;
    private long lastDiscordMs;
    private boolean dirty;
    private final AtomicInteger dropped = new AtomicInteger();

    public ToolWatch(Path file, Path logFile) { this.file = file; this.logFile = logFile; reloadConfig(); }

    public void reloadConfig() {
        enabled = GuardianConfig.TOOLS_ENABLED.get();
        namespaces = List.copyOf(GuardianConfig.TOOLS_NAMESPACES.get());
        ignored = List.copyOf(GuardianConfig.TOOLS_IGNORED_ACTIONS.get());
    }

    public boolean enabled() { return enabled && !namespaces.isEmpty(); }

    // ---------- network tap (Netty thread) ----------

    /** Adds the read-only tap to a player's connection. Safe to call twice; skipped for in-memory connections. */
    public void install(ServerPlayer p) {
        if (!enabled()) return;
        try {
            Channel ch = p.connection.getConnection().channel();
            if (ch == null || ch.pipeline().get("packet_handler") == null) return;
            if (ch.pipeline().get(TAP) != null) ch.pipeline().remove(TAP);
            ch.pipeline().addBefore("packet_handler", TAP, new Tap(p.getUUID()));
        } catch (Throwable t) {
            Guardian.LOG.warn("[Guardian] Tool tracker could not watch {}: {}", p.getGameProfile().getName(), t.toString());
        }
    }

    private final class Tap extends ChannelInboundHandlerAdapter {
        private final UUID player;
        Tap(UUID player) { this.player = player; }

        @Override
        public void channelRead(ChannelHandlerContext ctx, Object msg) {
            try {
                if (enabled && msg instanceof ServerboundCustomPayloadPacket pk) {
                    ResourceLocation id = pk.payload().type().id();
                    if (namespaces.contains(id.getNamespace()) && !ToolActions.matches(ignored, id.getPath())) {
                        if (inboxSize.incrementAndGet() > INBOX_MAX) { inboxSize.decrementAndGet(); dropped.incrementAndGet(); }
                        else {
                            String d = String.valueOf(pk.payload());
                            inbox.add(new Raw(System.currentTimeMillis(), player, id.getPath(), d.length() > 300 ? d.substring(0, 300) : d));
                        }
                    }
                }
            } catch (Throwable ignoredError) {
                // never interfere with the connection
            }
            ctx.fireChannelRead(msg);
        }
    }

    // ---------- server thread ----------

    /** Right-click with a watched item (covers containers, which use no custom packets). Rate-limited per player+item. */
    public void onUse(ServerPlayer p, ItemStack stack, net.minecraft.core.BlockPos pos, boolean onBlock) {
        if (!enabled() || stack.isEmpty()) return;
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (!namespaces.contains(id.getNamespace())) return;
        String key = p.getUUID() + "|" + id;
        long now = System.currentTimeMillis();
        Long last = useCooldown.get(key);
        if (last != null && now - last < 10_000) return;
        useCooldown.put(key, now);
        String text = "used " + label(stack) + (onBlock ? " on a block" : "");
        add(p, label(stack), "use_item", text, pos != null ? pos.getX() : p.getBlockX(), pos != null ? pos.getY() : p.getBlockY(), pos != null ? pos.getZ() : p.getBlockZ(), "", now);
    }

    /** Called once per second. */
    public void secondTick(MinecraftServer server) {
        if (!enabled()) return;
        long now = System.currentTimeMillis();
        for (int i = 0; i < DRAIN_PER_SECOND; i++) {
            Raw r = inbox.poll();
            if (r == null) break;
            inboxSize.decrementAndGet();
            ServerPlayer p = server.getPlayerList().getPlayer(r.player());
            if (p == null) continue;
            int[] c = ToolActions.coords(r.details());
            if (c == null || (c[0] == 0 && c[1] == 0 && c[2] == 0)) c = new int[]{p.getBlockX(), p.getBlockY(), p.getBlockZ()};
            add(p, heldTool(p), r.action(), ToolActions.describe(r.action(), r.details()), c[0], c[1], c[2], r.details(), r.time());
        }
        int d = dropped.getAndSet(0);
        if (d > 0) Guardian.LOG.warn("[Guardian] Tool tracker skipped {} actions (queue full)", d);
        List<ServerPlayer> online = server.getPlayerList().getPlayers();
        for (int i = 0; i < Math.min(PLAYERS_PER_SECOND, online.size()); i++) {
            scanCursor = (scanCursor + 1) % online.size();
            scanInventory(online.get(scanCursor), now);
        }
        flush(now);
    }

    private void scanInventory(ServerPlayer p, long now) {
        Map<String, Integer> found = new TreeMap<>();
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) count(found, inv.getItem(i));
        var ender = p.getEnderChestInventory();
        for (int i = 0; i < ender.getContainerSize(); i++) { ItemStack s = ender.getItem(i); if (watched(s)) found.merge(label(s) + " (ender chest)", s.getCount(), Integer::sum); }
        String uuid = p.getUUID().toString();
        Holder h = holders.get(uuid);
        if (found.isEmpty()) {
            if (h != null && !h.items.isEmpty()) {
                logLine(p.getGameProfile().getName() + " no longer has any tracked tool items");
                h.items = new TreeMap<>(); h.lastSeen = now; dirty = true;
            }
            return;
        }
        if (h == null) { h = new Holder(); h.firstSeen = now; holders.put(uuid, h); }
        h.name = p.getGameProfile().getName();
        for (Map.Entry<String, Integer> e : found.entrySet()) {
            if (!h.items.containsKey(e.getKey()) && !e.getKey().endsWith("(ender chest)")) {
                String msg = h.name + " now has " + e.getKey() + (e.getValue() > 1 ? " x" + e.getValue() : "");
                logLine(msg);
                if (GuardianConfig.TOOLS_DISCORD.get() && ToolActions.matches(GuardianConfig.TOOLS_DISCORD_ACTIONS.get(), "item_gained"))
                    discordBuffer.add("🆕 `" + LocalDateTime.now().format(HM) + "` **" + h.name + "** " + msg.substring(h.name.length() + 1));
            }
        }
        if (!found.equals(h.items)) dirty = true;
        h.items = found;
        h.lastSeen = now;
    }

    private void count(Map<String, Integer> found, ItemStack s) { if (watched(s)) found.merge(label(s), s.getCount(), Integer::sum); }

    private boolean watched(ItemStack s) { return !s.isEmpty() && namespaces.contains(BuiltInRegistries.ITEM.getKey(s.getItem()).getNamespace()); }

    private String heldTool(ServerPlayer p) {
        if (watched(p.getMainHandItem())) return label(p.getMainHandItem());
        if (watched(p.getOffhandItem())) return label(p.getOffhandItem());
        return "tool";
    }

    /** Readable item name from its id, e.g. "Magnetic Gun"; marks filled containers. */
    static String label(ItemStack s) {
        String path = BuiltInRegistries.ITEM.getKey(s.getItem()).getPath();
        String n = switch (path) {
            case "structure_tool" -> "Tool Gun";
            case "survival_structure_tool" -> "Survival Tool Gun";
            case "creative_magnetic_gun" -> "Creative Magnetic Gun";
            default -> pretty(path);
        };
        if (path.contains("container") && !s.getComponentsPatch().isEmpty()) n += " (filled)";
        return n;
    }

    private static String pretty(String path) {
        StringBuilder b = new StringBuilder();
        for (String w : path.split("_")) if (!w.isEmpty()) b.append(b.length() > 0 ? " " : "").append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        return b.toString();
    }

    private void add(ServerPlayer p, String tool, String action, String text, int x, int y, int z, String details, long time) {
        Action a = new Action();
        a.time = time; a.player = p.getGameProfile().getName(); a.uuid = p.getUUID().toString();
        a.tool = tool; a.action = action; a.text = text; a.details = details;
        a.dim = p.level().dimension().location().toString(); a.x = x; a.y = y; a.z = z;
        recent.addLast(a);
        while (recent.size() > RECENT_MAX) recent.removeFirst();
        Holder h = holders.computeIfAbsent(a.uuid, k -> { Holder n = new Holder(); n.firstSeen = time; return n; });
        h.name = a.player; h.lastAction = text + " (" + tool + ") at " + where(a); h.lastActionAt = time; h.lastSeen = Math.max(h.lastSeen, time);
        dirty = true;
        logLine(a.player + " [" + tool + "] " + text + " at " + where(a) + (details.isEmpty() ? "" : "  " + details));
        if (GuardianConfig.TOOLS_DISCORD.get() && ToolActions.matches(GuardianConfig.TOOLS_DISCORD_ACTIONS.get(), action))
            discordBuffer.add((text.contains("DELETED") || text.contains("LAUNCHED") ? "⚠️" : "🛠️") + " `" + LocalDateTime.now().format(HM) + "` **"
                    + a.player + "** " + text + " with " + tool + " at " + where(a));
    }

    public static String where(Action a) { return a.dim.replace("minecraft:", "") + " " + a.x + " " + a.y + " " + a.z; }

    private void logLine(String s) { logBuffer.add(LocalDateTime.now().format(TS) + " " + s); }

    private void flush(long now) {
        if (!logBuffer.isEmpty()) {
            String text = String.join(System.lineSeparator(), logBuffer) + System.lineSeparator();
            logBuffer.clear();
            try {
                Files.createDirectories(logFile.getParent());
                Files.writeString(logFile, text, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (IOException ignoredError) {}
        }
        if (!discordBuffer.isEmpty() && now - lastDiscordMs >= GuardianConfig.TOOLS_DISCORD_BATCH_S.get() * 1000L) {
            lastDiscordMs = now;
            StringBuilder b = new StringBuilder();
            int used = 0;
            for (String line : discordBuffer) {
                if (b.length() + line.length() + 1 > 1800) break;
                b.append(line).append('\n');
                used++;
            }
            discordBuffer.subList(0, used).clear();
            if (discordBuffer.size() > 200) discordBuffer.subList(0, discordBuffer.size() - 200).clear();
            Guardian.get().discord().post(b.toString().trim());
        }
        if (useCooldown.size() > 500) useCooldown.values().removeIf(t -> now - t > 60_000);
    }

    // ---------- views ----------

    public List<Action> recent(int n) {
        List<Action> l = new ArrayList<>(recent);
        java.util.Collections.reverse(l);
        return l.subList(0, Math.min(n, l.size()));
    }

    public List<Action> recentOf(String uuid, int n) {
        return recent(RECENT_MAX).stream().filter(a -> a.uuid.equals(uuid)).limit(n).toList();
    }

    /** Holders with at least one item or action, most recent first. */
    public List<Map.Entry<String, Holder>> holders() {
        List<Map.Entry<String, Holder>> l = new ArrayList<>(holders.entrySet());
        l.removeIf(e -> e.getValue().items.isEmpty() && e.getValue().lastAction == null);
        l.sort((a, b) -> Long.compare(Math.max(b.getValue().lastSeen, b.getValue().lastActionAt), Math.max(a.getValue().lastSeen, a.getValue().lastActionAt)));
        return l;
    }

    public static String ago(long t) {
        long s = Math.max(0, (System.currentTimeMillis() - t) / 1000);
        if (s < 60) return s + "s ago";
        if (s < 3600) return s / 60 + " min ago";
        if (s < 86400) return s / 3600 + "h ago";
        return s / 86400 + "d ago";
    }

    public static String time(long t) {
        return LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(t), java.time.ZoneId.systemDefault()).format(TS);
    }

    // ---------- persistence ----------

    public synchronized void load() {
        holders.clear(); recent.clear();
        if (!Files.exists(file)) return;
        try {
            Data d = GSON.fromJson(Files.readString(file), Data.class);
            if (d == null) return;
            if (d.holders != null) holders.putAll(d.holders);
            if (d.recent != null) recent.addAll(d.recent);
        } catch (Exception e) { Guardian.LOG.warn("[Guardian] Could not read {}: {}", file, e.toString()); }
    }

    public synchronized void saveIfDirty() {
        if (!dirty) return;
        Data d = new Data();
        d.holders.putAll(holders);
        d.recent.addAll(recent);
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, GSON.toJson(d));
            Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            dirty = false;
        } catch (IOException e) { Guardian.LOG.warn("[Guardian] Could not save {}: {}", file, e.toString()); }
    }

    public void flushNow() { flush(Long.MAX_VALUE / 2); }
}
