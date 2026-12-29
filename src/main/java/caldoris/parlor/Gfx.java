package caldoris.parlor;

import net.minecraft.client.gui.GuiGraphicsExtractor;
public final class Gfx {
    private Gfx() {
    }

    public static final int BLACK = 0xFF000000;
    public static final int BODY = 0xFF3C3C3C;
    public static final int BODY_LIGHT = 0xFF595959;
    public static final int BODY_DARK = 0xFF262626;
    public static final int SLOT = 0xFF2E2E2E;
    public static final int SLOT_DARK = 0xFF1C1C1C;
    public static final int SLOT_LIGHT = 0xFF4A4A4A;
    public static final int FIELD = 0xFF2B2B2B;
    public static final int TEXT = 0xFFFFFFFF;
    public static final int TEXT_DIM = 0xFFA0A0A0;
    public static final int GOLD = 0xFFFFD84A;

    public static void bevel(GuiGraphicsExtractor g, int x0, int y0, int x1, int y1, int body, int light, int dark) {
        g.fill(x0, y0, x1, y1, dark);
        g.fill(x0, y0, x1 - 1, y1 - 1, light);
        g.fill(x0 + 1, y0 + 1, x1 - 1, y1 - 1, body);
    }

    public static void slot(GuiGraphicsExtractor g, int x0, int y0, int x1, int y1) {
        bevel(g, x0, y0, x1, y1, SLOT, SLOT_DARK, SLOT_LIGHT);
    }

    public static void field(GuiGraphicsExtractor g, int x0, int y0, int x1, int y1) {
        bevel(g, x0, y0, x1, y1, FIELD, SLOT_DARK, SLOT_LIGHT);
        g.fill(x0, y0, x0 + 1, y1, BLACK);
        g.fill(x0, y0, x1, y0 + 1, BLACK);
    }

    public static void slotButton(GuiGraphicsExtractor g, net.minecraft.client.gui.Font font, String label,
            int x, int y, int w, int h, boolean hover, boolean on) {
        slot(g, x, y, x + w, y + h);
        if (on) g.fill(x + 1, y + 1, x + w - 1, y + h - 1, 0x60FFD84A);
        else if (hover) g.fill(x + 1, y + 1, x + w - 1, y + h - 1, 0x40FFFFFF);
        g.text(font, label, x + (w - font.width(label)) / 2, y + (h - 8) / 2 + 1, on ? GOLD : TEXT, false);
    }

    public static void button(GuiGraphicsExtractor g, int x0, int y0, int x1, int y1, boolean hover) {
        bevel(g, x0, y0, x1, y1, hover ? 0xFF505050 : 0xFF444444, BODY_LIGHT, BODY_DARK);
        g.fill(x0, y0, x1, y0 + 1, BLACK);
        g.fill(x0, y1 - 1, x1, y1, BLACK);
        g.fill(x0, y0, x0 + 1, y1, BLACK);
        g.fill(x1 - 1, y0, x1, y1, BLACK);
    }

    public static void scrollbar(GuiGraphicsExtractor g, int x, int y, int w, int h, int scroll, int visible, int total) {
        slot(g, x, y, x + w, y + h);
        boolean can = total > visible;
        int thumbH = can ? Math.max(12, (h - 2) * visible / total) : h - 2;
        int thumbY = can ? y + 1 + (h - 2 - thumbH) * scroll / Math.max(1, total - visible) : y + 1;
        bevel(g, x + 1, thumbY, x + w - 1, thumbY + thumbH, 0xFF505050, can ? 0xFF6A6A6A : 0xFF444444, 0xFF2A2A2A);
        int mid = thumbY + thumbH / 2;
        for (int i = -2; i <= 2; i += 2) g.fill(x + 2, mid + i, x + w - 2, mid + i + 1, 0xFF2A2A2A);
    }

    public static int scrollFromMouse(double my, int y, int h, int visible, int total) {
        int max = Math.max(0, total - visible);
        if (max == 0) return 0;
        int thumbH = Math.max(12, (h - 2) * visible / total);
        double frac = (my - y - 1 - thumbH / 2.0) / Math.max(1, h - 2 - thumbH);
        return (int) Math.max(0, Math.min(max, Math.round(frac * max)));
    }

    public static boolean leftDown() {
        return Keys.mouseDown(Keys.MOUSE_LEFT);
    }

    public static boolean in(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }
}
