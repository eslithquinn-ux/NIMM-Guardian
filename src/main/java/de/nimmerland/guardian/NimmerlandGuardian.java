package de.nimmerland.guardian;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.minecraft.server.level.ServerPlayer;

@Mod(NimmerlandGuardian.MOD_ID)
public final class NimmerlandGuardian {
    /** Run an event handler; Guardian errors are logged, never thrown into the game. */
    static void safe(String what, Runnable r) {
        try { r.run(); }
        catch (RuntimeException e) { Guardian.LOG.error("[Guardian] Error in {} handler: ", what, e); }
    }

    public static final String MOD_ID = "nimmerland_guardian";

    public NimmerlandGuardian(IEventBus modBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.SERVER, GuardianConfig.SPEC);
        IEventBus bus = NeoForge.EVENT_BUS;
        bus.addListener((RegisterCommandsEvent e) -> safe("commands", () -> GuardianCommands.register(e.getDispatcher())));
        bus.addListener((ServerStartedEvent e) -> safe("start", () -> Guardian.start(e.getServer())));
        bus.addListener((ServerStoppingEvent e) -> safe("stop", Guardian::stop));
        bus.addListener(EventPriority.HIGHEST, (ServerTickEvent.Pre e) -> { if (Guardian.active()) Guardian.get().tickPre(); });
        bus.addListener(EventPriority.LOWEST, (ServerTickEvent.Post e) -> { if (Guardian.active()) Guardian.get().tickPost(); });
        bus.addListener((ChunkEvent.Load e) -> safe("chunk", () -> { if (e.isNewChunk() && Guardian.active()) Guardian.get().countNewChunk(); }));
        bus.addListener(EventPriority.LOWEST, (BlockEvent.NeighborNotifyEvent e) -> safe("redstone", () -> {
            if (!Guardian.active() || e.isCanceled()) return;
            BlockState s = e.getState();
            if (s != null && (s.isSignalSource() || s.is(Blocks.REDSTONE_WIRE))) Guardian.get().countRedstone();
        }));
        bus.addListener(EventPriority.LOWEST, (LivingDeathEvent e) -> safe("death", () -> {
            if (Guardian.active() && !e.isCanceled() && GuardianConfig.FARM_ENABLED.get() && !Guardian.get().paused())
                Guardian.get().farmWatch().onDeath(e.getEntity());
        }));
        bus.addListener((PlayerEvent.PlayerLoggedInEvent e) -> safe("login", () -> {
            if (Guardian.active() && e.getEntity() instanceof ServerPlayer p) {
                Guardian.get().state().seen(p.getUUID(), System.currentTimeMillis());
                Guardian.get().state().rememberName(p.getUUID(), p.getGameProfile().getName());
                Guardian.get().messenger().deliverQueued(p);
                Guardian.get().notices().onLogin(p);
                Guardian.get().tools().install(p);
            }
        }));
        bus.addListener(EventPriority.LOWEST, (BlockEvent.EntityPlaceEvent e) -> safe("place", () -> {
            if (!Guardian.active() || e.isCanceled() || !(e.getEntity() instanceof ServerPlayer p) || !(e.getLevel() instanceof net.minecraft.world.level.Level lvl)) return;
            String blockId = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(e.getPlacedBlock().getBlock()).toString();
            Guardian.get().notices().onPlace(lvl, e.getPos(), blockId, p.getUUID());
            if (GuardianConfig.PASTURE_LOG_PLACEMENTS.get() && (blockId.equals("cobblemon:pasture") || blockId.equals("virtualloot:virtual_pasture")))
                Guardian.get().onPasturePlaced(p, lvl, e.getPos(), blockId.startsWith("virtualloot"));
        }));
        bus.addListener(EventPriority.LOWEST, (BlockEvent.BreakEvent e) -> safe("break", () -> {
            if (Guardian.active() && !e.isCanceled() && e.getLevel() instanceof net.minecraft.world.level.Level lvl) Guardian.get().notices().onBreak(lvl, e.getPos());
        }));
        bus.addListener(EventPriority.LOWEST, (net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.RightClickItem e) -> safe("tooluse", () -> {
            if (Guardian.active() && !e.isCanceled() && e.getEntity() instanceof ServerPlayer p) Guardian.get().tools().onUse(p, e.getItemStack(), null, false);
        }));
        bus.addListener(EventPriority.LOWEST, (net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.RightClickBlock e) -> safe("tooluse", () -> {
            if (Guardian.active() && !e.isCanceled() && e.getEntity() instanceof ServerPlayer p) Guardian.get().tools().onUse(p, e.getItemStack(), e.getPos(), true);
        }));
        bus.addListener((PlayerEvent.PlayerLoggedOutEvent e) -> safe("logout", () -> {
            if (Guardian.active()) Guardian.get().state().seen(e.getEntity().getUUID(), System.currentTimeMillis());
        }));
    }
}
