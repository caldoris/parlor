package caldoris.parlor;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;

final class ChainImage {
    record Entry(String author, String text, byte[] px) {
    }

    private static final int WIDTH = 480;
    private static final int PAD = 16;
    private static final int DRAW_W = 384;

    private ChainImage() {
    }

    static byte[] render(String owner, List<Entry> entries, int[] palette, int gw, int gh) throws IOException {
        System.setProperty("java.awt.headless", "true");
        int scale = Math.max(1, DRAW_W / gw);
        int drawW = gw * scale;
        int drawH = gh * scale;
        Font title = new Font(Font.SANS_SERIF, Font.BOLD, 22);
        Font who = new Font(Font.SANS_SERIF, Font.BOLD, 15);
        Font body = new Font(Font.SANS_SERIF, Font.PLAIN, 20);

        BufferedImage probe = new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB);
        Graphics2D pg = probe.createGraphics();
        FontMetrics bm = pg.getFontMetrics(body);
        List<List<String>> wrapped = new ArrayList<>();
        int height = 52;
        for (Entry e : entries) {
            height += 30;
            if (e.px() != null) {
                wrapped.add(null);
                height += drawH + 22;
            } else {
                List<String> lines = wrap(e.text(), bm, WIDTH - 2 * PAD - 24);
                wrapped.add(lines);
                height += lines.size() * 26 + 22;
            }
        }
        height += PAD;
        pg.dispose();

        BufferedImage img = new BufferedImage(WIDTH, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(new Color(0xF1EADA));
        g.fillRect(0, 0, WIDTH, height);
        g.setColor(new Color(0x3A3A3A));
        g.fillRect(0, 0, WIDTH, 40);
        g.setColor(Color.WHITE);
        g.setFont(title);
        g.drawString(owner + "'s chain", PAD, 28);

        int y = 52;
        for (int i = 0; i < entries.size(); i++) {
            Entry e = entries.get(i);
            String verb = i == 0 ? " wrote" : i % 2 == 1 ? " drew" : " guessed";
            g.setFont(who);
            g.setColor(new Color(0x2F6FB5));
            g.drawString(e.author() + verb, PAD, y + 16);
            y += 30;
            if (e.px() != null) {
                int x = (WIDTH - drawW) / 2;
                g.setColor(new Color(0x1A1A1A));
                g.fillRect(x - 2, y - 2, drawW + 4, drawH + 4);
                for (int cy = 0; cy < gh; cy++) {
                    int c = 0;
                    while (c < gw) {
                        byte v = e.px()[cy * gw + c];
                        int end = c + 1;
                        while (end < gw && e.px()[cy * gw + end] == v) end++;
                        g.setColor(new Color(palette[Math.max(0, Math.min(palette.length - 1, v))]));
                        g.fillRect(x + c * scale, y + cy * scale, (end - c) * scale, scale);
                        c = end;
                    }
                }
                y += drawH + 22;
            } else {
                g.setFont(body);
                g.setColor(new Color(0x1E1E1E));
                for (String line : wrapped.get(i)) {
                    g.drawString(line, PAD + 12, y + 20);
                    y += 26;
                }
                y += 22;
            }
        }
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    private static List<String> wrap(String text, FontMetrics fm, int max) {
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : (text == null || text.isEmpty() ? "..." : text).split(" ")) {
            String test = line.length() == 0 ? word : line + " " + word;
            if (fm.stringWidth(test) > max && line.length() > 0) {
                lines.add(line.toString());
                line = new StringBuilder(word);
            } else {
                line = new StringBuilder(test);
            }
        }
        if (line.length() > 0) lines.add(line.toString());
        return lines;
    }
}
