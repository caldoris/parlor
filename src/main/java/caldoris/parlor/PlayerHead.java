package caldoris.parlor;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.world.item.component.ResolvableProfile;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

final class PlayerHead {
    private static final String[] CLASSES = {
            "net.minecraft.client.gui.PlayerFaceExtractor",
            "net.minecraft.client.gui.PlayerFaceRenderer",
            "net.minecraft.client.gui.components.PlayerFaceExtractor",
            "net.minecraft.client.gui.components.PlayerFaceRenderer",
            "net.minecraft.client.renderer.PlayerFaceExtractor",
            "net.minecraft.client.renderer.PlayerFaceRenderer",
    };

    private static final Map<String, ResolvableProfile> PROFILES = new HashMap<>();
    private static Method faceMethod;
    private static boolean lookedUp;
    private static boolean failed;

    private PlayerHead() {
    }

    static void draw(GuiGraphicsExtractor g, String uuid, int x, int y, int size) {
        g.fill(x, y, x + size, y + size, 0xFF555555);
        if (failed || uuid == null || uuid.isEmpty()) return;
        try {
            Method m = find(g);
            if (m == null) {
                failed = true;
                return;
            }
            ResolvableProfile profile = PROFILES.computeIfAbsent(uuid, u -> ResolvableProfile.createUnresolved(UUID.fromString(u)));
            PlayerSkin skin = Minecraft.getInstance().playerSkinRenderCache().getOrDefault(profile).playerSkin();
            m.invoke(null, g, skin, x, y, size);
        } catch (Throwable t) {
            failed = true;
            System.err.println("[Parlor] Couldn't draw a player head: " + t);
        }
    }

    private static synchronized Method find(GuiGraphicsExtractor g) {
        if (lookedUp) return faceMethod;
        lookedUp = true;
        for (String name : CLASSES) {
            Class<?> cls;
            try {
                cls = Class.forName(name);
            } catch (ClassNotFoundException e) {
                continue;
            }
            for (Method m : cls.getDeclaredMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (Modifier.isStatic(m.getModifiers()) && p.length == 5 && p[0].isAssignableFrom(g.getClass())
                        && p[1] == PlayerSkin.class && p[2] == int.class && p[3] == int.class && p[4] == int.class) {
                    m.setAccessible(true);
                    faceMethod = m;
                    return m;
                }
            }
        }
        System.err.println("[Parlor] Couldn't find the player-face drawing method; showing gray squares.");
        return null;
    }
}
