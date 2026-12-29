package caldoris.parlor;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public class ParlorMain implements ModInitializer {
    public static final String MOD_ID = "parlor";
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static List<String> serverDisabled = List.of();

    @Override
    public void onInitialize() {
        PayloadTypeRegistry.clientboundPlay().register(LockPayload.TYPE, LockPayload.CODEC);
        if (FabricLoader.getInstance().getEnvironmentType() == EnvType.SERVER) {
            serverDisabled = load();
            ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
                if (ServerPlayNetworking.canSend(handler.getPlayer(), LockPayload.TYPE)) {
                    ServerPlayNetworking.send(handler.getPlayer(), new LockPayload(serverDisabled));
                }
            });
        }
    }

    private static List<String> load() {
        Path file = FabricLoader.getInstance().getConfigDir().resolve("parlor-server.json");
        List<String> result = new ArrayList<>();
        try {
            if (!Files.exists(file)) {
                JsonObject def = new JsonObject();
                def.add("disabled", new JsonArray());
                JsonArray all = new JsonArray();
                for (String k : Locks.ALL_KEYS) all.add(k);
                def.add("_available_keys", all);
                Files.createDirectories(file.getParent());
                Files.writeString(file, GSON.toJson(def));
                return result;
            }
            JsonObject obj = GSON.fromJson(Files.readString(file), JsonObject.class);
            if (obj != null && obj.has("disabled")) {
                for (JsonElement e : obj.getAsJsonArray("disabled")) result.add(e.getAsString().toLowerCase());
            }
        } catch (Exception e) {
            System.err.println("[Parlor] Could not read parlor-server.json: " + e);
        }
        return result;
    }
}
