package caldoris.parlor;

import org.lwjgl.sdl.SDLMouse;

public final class GameCursor {
    private static long handCursor;
    private static boolean handOn;
    private static boolean want;
    private static long lastFrame;

    private GameCursor() {
    }

    public static void hand(boolean over) {
        if (over) want = true;
    }

    public static void frame() {
        lastFrame = System.currentTimeMillis();
        apply(want);
        want = false;
    }

    public static void tick() {
        if (handOn && System.currentTimeMillis() - lastFrame > 150) apply(false);
    }

    private static void apply(boolean on) {
        if (on == handOn) return;
        try {
            if (on) {
                if (handCursor == 0L) handCursor = SDLMouse.SDL_CreateSystemCursor(SDLMouse.SDL_SYSTEM_CURSOR_POINTER);
                if (handCursor == 0L) return;
                SDLMouse.SDL_SetCursor(handCursor);
            } else {
                SDLMouse.SDL_SetCursor(SDLMouse.SDL_GetDefaultCursor());
            }
            handOn = on;
        } catch (Throwable ignored) {
        }
    }
}
