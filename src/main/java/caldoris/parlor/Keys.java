package caldoris.parlor;

import com.mojang.blaze3d.platform.InputConstants;
import org.lwjgl.sdl.SDLMouse;

import java.nio.FloatBuffer;

final class Keys {
    static final int SPACE = 32;
    static final int APOSTROPHE = 39;
    static final int COMMA = 44;
    static final int MINUS = 45;
    static final int PERIOD = 46;
    static final int SLASH = 47;
    static final int NUM_0 = 48;
    static final int NUM_1 = 49;
    static final int NUM_9 = 57;
    static final int A = 65;
    static final int D = 68;
    static final int H = 72;
    static final int M = 77;
    static final int N = 78;
    static final int R = 82;
    static final int S = 83;
    static final int W = 87;
    static final int Z = 90;
    static final int ESCAPE = 256;
    static final int ENTER = 257;
    static final int TAB = 258;
    static final int BACKSPACE = 259;
    static final int DELETE = 261;
    static final int RIGHT = 262;
    static final int LEFT = 263;
    static final int DOWN = 264;
    static final int UP = 265;
    static final int PRINT_SCREEN = 283;
    static final int F1 = 290;
    static final int F2 = 291;
    static final int KP_0 = 320;
    static final int KP_ENTER = 335;
    static final int LEFT_SHIFT = 340;
    static final int LEFT_ALT = 342;
    static final int LEFT_SUPER = 343;
    static final int RIGHT_SHIFT = 344;
    static final int RIGHT_ALT = 346;
    static final int RIGHT_SUPER = 347;
    static final int LAST = 348;

    static final int MOUSE_LEFT = 0;
    static final int MOUSE_RIGHT = 1;
    static final int MOUSE_MIDDLE = 2;

    private static final int[] SCANCODES = {
        0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
        0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 44, 0, 0, 0, 0, 0, 0, 52,
        0, 0, 0, 0, 54, 45, 55, 56, 39, 30, 31, 32, 33, 34, 35, 36, 37, 38, 0, 51,
        0, 46, 0, 0, 0, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18,
        19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 47, 49, 48, 0, 0, 53, 0, 0, 0,
        0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
        0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
        0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
        0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
        0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
        0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
        0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
        0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 41, 40, 43, 42,
        73, 76, 79, 80, 81, 82, 75, 78, 74, 77, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
        57, 0, 0, 70, 0, 0, 0, 0, 0, 0, 58, 59, 60, 61, 62, 63, 64, 65, 66, 67,
        68, 69, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
        98, 89, 90, 91, 92, 93, 94, 95, 96, 97, 99, 84, 85, 86, 87, 88, 0, 0, 0, 0,
        225, 224, 226, 227, 229, 228, 230, 231, 0,
    };

    static boolean down(int key) {
        if (key < 0 || key >= SCANCODES.length || SCANCODES[key] == 0) return false;
        return InputConstants.isKeyDown(SCANCODES[key]);
    }

    static boolean mouseDown(int button) {
        int mask = switch (button) {
            case MOUSE_LEFT -> SDLMouse.SDL_BUTTON_LMASK;
            case MOUSE_RIGHT -> SDLMouse.SDL_BUTTON_RMASK;
            case MOUSE_MIDDLE -> SDLMouse.SDL_BUTTON_MMASK;
            default -> 0;
        };
        return (SDLMouse.SDL_GetMouseState((FloatBuffer) null, (FloatBuffer) null) & mask) != 0;
    }

    private Keys() {
    }
}
