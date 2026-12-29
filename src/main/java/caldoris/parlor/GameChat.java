package caldoris.parlor;

import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

public final class GameChat {
    private GameChat() {}

    public static MutableComponent white(String s) {
        return Component.literal(s).withStyle(ChatFormatting.WHITE);
    }

    public static MutableComponent gray(String s) {
        return Component.literal(s).withStyle(ChatFormatting.GRAY);
    }

    public static MutableComponent aqua(String s) {
        return Component.literal(s).withStyle(ChatFormatting.DARK_AQUA);
    }

    public static void send(FabricClientCommandSource source, Component message) {
        source.sendFeedback(message);
    }
}
