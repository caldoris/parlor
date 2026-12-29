package caldoris.parlor;

import com.mojang.brigadier.CommandDispatcher;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.gui.screens.Screen;

public class ParlorClient implements ClientModInitializer {
    public static volatile Screen pendingScreen = null;

    @Override
    public void onInitializeClient() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> register(dispatcher));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            Screen s = pendingScreen;
            if (s != null) {
                pendingScreen = null;
                ScreenOpener.open(client, s);
            }
        });
        ClientTickEvents.END_CLIENT_TICK.register(client -> GameCursor.tick());

        ClientPlayNetworking.registerGlobalReceiver(LockPayload.TYPE, (payload, context) -> Locks.set(payload.disabled()));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> Locks.clear());
    }

    private static void register(CommandDispatcher<FabricClientCommandSource> dispatcher) {
        dispatcher.register(GameCommand.build());
    }
}
