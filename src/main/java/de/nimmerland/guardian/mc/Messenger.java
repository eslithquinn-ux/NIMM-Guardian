package de.nimmerland.guardian.mc;

import de.nimmerland.guardian.Guardian;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/** Private messages to players; queued until login if they are offline. Staff alerts go to ops + Discord. */
public final class Messenger {
    private final Guardian g;
    public Messenger(Guardian g) { this.g = g; }

    public void tell(UUID player, String msg) {
        ServerPlayer p = g.server().getPlayerList().getPlayer(player);
        if (p != null) send(p, msg);
        else g.state().queueMessage(player, msg);
    }

    public void deliverQueued(ServerPlayer p) {
        for (String m : g.state().drainMessages(p.getUUID())) send(p, m);
    }

    private static void send(ServerPlayer p, String msg) {
        p.sendSystemMessage(Component.literal("[Guardian] ").withStyle(ChatFormatting.GOLD).append(Component.literal(msg).withStyle(ChatFormatting.YELLOW)));
    }

    public void staff(String msg) {
        g.history("REPORT " + msg);
        for (ServerPlayer p : g.server().getPlayerList().getPlayers()) {
            if (g.server().getPlayerList().isOp(p.getGameProfile()))
                p.sendSystemMessage(Component.literal("[Guardian report] ").withStyle(ChatFormatting.RED).append(Component.literal(msg)));
        }
        g.discord().post("Guardian report: " + msg);
    }
}
