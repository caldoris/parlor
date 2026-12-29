package caldoris.parlor;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

final class JoinHint {
    private static long copiedAt;
    private static String copiedCode = "";

    private JoinHint() {
    }

    static void draw(GuiGraphicsExtractor g, String code, int cx, int y, int mouseX, int mouseY, boolean clicked) {
        Minecraft mc = Minecraft.getInstance();
        Font font = mc.font;
        String cmd = "/parlor join " + code;
        int w = font.width(cmd);
        boolean over = mouseX >= cx - w / 2 - 3 && mouseX < cx + w / 2 + 3 && mouseY >= y - 2 && mouseY < y + 11;
        GameCursor.hand(over);
        if (over && clicked) {
            mc.keyboardHandler.setClipboard(cmd);
            copiedAt = System.currentTimeMillis();
            copiedCode = code;
            GameSounds.play("minecraft:ui.button.click", 1.2f, 0.6f);
        }
        boolean copied = System.currentTimeMillis() - copiedAt < 2000 && copiedCode.equals(code);
        String label = copied ? "Copied to clipboard!" : "They join with (click to copy):";
        g.text(font, label, cx - font.width(label) / 2, y - 12, copied ? 0xFF55FF55 : 0xFFAAAAAA, true);
        g.text(font, cmd, cx - w / 2, y, over ? 0xFFFFFF55 : 0xFFFFFFFF, true);
        if (over) g.fill(cx - w / 2, y + 9, cx + w / 2, y + 10, 0xFFFFFF55);
    }
}
