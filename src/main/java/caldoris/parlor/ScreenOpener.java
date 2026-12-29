package caldoris.parlor;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

public final class ScreenOpener {
    private ScreenOpener() {
    }

    private static Method method;
    private static Object target;

    public static boolean open(Minecraft mc, Screen screen) {
        try {
            if (method == null && !find(mc)) {
                System.err.println("[Parlor] Could not find a setScreen-style method on Minecraft.");
                return false;
            }
            method.invoke(target, screen);
            return true;
        } catch (ReflectiveOperationException e) {
            System.err.println("[Parlor] Opening screen failed: " + e);
            return false;
        }
    }

    private static boolean find(Minecraft mc) {
        if (search(mc, mc.getClass())) return true;
        for (Field f : Minecraft.class.getFields()) {
            if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) continue;
            try {
                Object value = f.get(mc);
                if (value != null && search(value, value.getClass())) return true;
            } catch (ReflectiveOperationException ignored) {
            }
        }
        return false;
    }

    private static boolean search(Object obj, Class<?> cls) {
        for (Method m : cls.getMethods()) {
            if (m.getParameterCount() == 1 && m.getParameterTypes()[0] == Screen.class
                    && m.getReturnType() == void.class && !Modifier.isStatic(m.getModifiers())
                    && m.getName().toLowerCase().contains("screen")) {
                method = m;
                target = obj;
                return true;
            }
        }
        return false;
    }
}
