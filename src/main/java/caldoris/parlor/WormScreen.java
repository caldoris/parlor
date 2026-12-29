package caldoris.parlor;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Random;

public class WormScreen extends Screen {
    private static final int COLS = 20;
    private static final int ROWS = 11;
    private static final int CELL = 16;
    static final int PITCH = 17;
    static final int LINE = 0xFF575757;

    private static final Identifier WINDOW = Identifier.withDefaultNamespace("textures/gui/advancements/window.png");
    private static final Identifier STONE = block("stone");
    private static final Identifier BODY_OK = block("green_concrete");
    private static final Identifier BODY_DEAD = block("red_concrete");
    private static final Identifier HEAD_OK = block("green_wool");
    private static final Identifier HEAD_DEAD = block("red_wool");
    private static final Identifier FOOD = block("dirt");

    private static final int FRAME_L = 9;
    private static final int FRAME_T = 18;
    private static final int FRAME_B = 9;
    private static final int SRC_W = 252;
    private static final int SRC_H = 140;

    private static Identifier block(String name) {
        return Identifier.withDefaultNamespace("textures/block/" + name + ".png");
    }

    private static final long STEP_NANOS = 120_000_000L;

    private static int best = loadBest();

    private static java.nio.file.Path bestFile() {
        return caldoris.parlor.ConfigDir.get().resolve("worm-best.txt");
    }

    private static int loadBest() {
        try {
            return Math.max(0, Integer.parseInt(java.nio.file.Files.readString(bestFile()).trim()));
        } catch (Exception e) {
            return 0;
        }
    }

    private static void saveBest() {
        try {
            java.nio.file.Files.createDirectories(bestFile().getParent());
            java.nio.file.Files.writeString(bestFile(), Integer.toString(best));
        } catch (java.io.IOException ignored) {
        }
    }

    private final Random random = new Random();
    private final Deque<int[]> body = new ArrayDeque<>();
    private final Deque<int[]> turnQueue = new ArrayDeque<>();
    private int dx;
    private int dy;
    private int foodX;
    private int foodY;
    private int score;
    private boolean dead;
    private long lastStep;
    private final GameInput gate = new GameInput();
    private final boolean[] wasDown = new boolean[4];

    public WormScreen() {
        super(Component.literal("Worm"));
        reset();
    }

    private void reset() {
        body.clear();
        turnQueue.clear();
        body.addFirst(new int[]{COLS / 2, ROWS / 2});
        body.addLast(new int[]{COLS / 2 - 1, ROWS / 2});
        body.addLast(new int[]{COLS / 2 - 2, ROWS / 2});
        dx = 1;
        dy = 0;
        score = 0;
        dead = false;
        lastStep = System.nanoTime();
        placeFood();
    }

    private void placeFood() {
        for (int tries = 0; tries < 1000; tries++) {
            int x = random.nextInt(COLS);
            int y = random.nextInt(ROWS);
            boolean onBody = false;
            for (int[] seg : body) {
                if (seg[0] == x && seg[1] == y) {
                    onBody = true;
                    break;
                }
            }
            if (!onBody) {
                foodX = x;
                foodY = y;
                return;
            }
        }
    }

    private static boolean down(int... keys) {
        for (int k : keys) {
            if (Keys.down(k)) return true;
        }
        return false;
    }

    private void pollKeys() {
        boolean[] now = {
                down(Keys.UP, Keys.W),
                down(Keys.DOWN, Keys.S),
                down(Keys.LEFT, Keys.A),
                down(Keys.RIGHT, Keys.D)
        };
        int[][] dirs = {{0, -1}, {0, 1}, {-1, 0}, {1, 0}};
        for (int i = 0; i < 4; i++) {
            if (now[i] && !wasDown[i] && turnQueue.size() < 3) turnQueue.addLast(dirs[i]);
        }
        System.arraycopy(now, 0, wasDown, 0, now.length);
    }

    private void step() {
        while (!turnQueue.isEmpty()) {
            int[] t = turnQueue.pollFirst();
            if (t[0] != -dx || t[1] != -dy) {
                if (t[0] != dx || t[1] != dy) {
                    dx = t[0];
                    dy = t[1];
                    break;
                }
            }
        }
        int[] head = body.peekFirst();
        int nx = head[0] + dx;
        int ny = head[1] + dy;
        if (nx < 0 || ny < 0 || nx >= COLS || ny >= ROWS) {
            dead = true;
            return;
        }
        boolean eating = nx == foodX && ny == foodY;
        int skip = eating ? 0 : 1;
        int i = 0;
        int size = body.size();
        for (int[] seg : body) {
            if (i >= size - skip) break;
            if (seg[0] == nx && seg[1] == ny) {
                dead = true;
                return;
            }
            i++;
        }
        body.addFirst(new int[]{nx, ny});
        if (eating) {
            score++;
            best = Math.max(best, score);
            placeFood();
        } else {
            body.removeLast();
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        GameCursor.frame();

        pollKeys();
        if (gate.shouldRestart(dead)) reset();
        long nowNanos = System.nanoTime();
        if (!dead && nowNanos - lastStep >= STEP_NANOS) {
            lastStep = nowNanos;
            step();
        }

        int boardW = COLS * PITCH + 1;
        int boardH = ROWS * PITCH + 1;
        int ww = boardW + FRAME_L * 2;
        int wh = boardH + FRAME_T + FRAME_B;
        int wx = (this.width - ww) / 2;
        int wy = Math.max(24, (this.height - wh - 14) / 2);
        int left = wx + FRAME_L;
        int top = wy + FRAME_T;

        String controls = "Arrow Keys / WASD: Steer     Esc: Quit";
        graphics.text(this.font, controls, (this.width - this.font.width(controls)) / 2, 15, 0xFFFFFFFF, true);

        graphics.fill(left, top, left + boardW, top + boardH, LINE);
        for (int cy = 0; cy < ROWS; cy++) {
            for (int cx = 0; cx < COLS; cx++) {
                cell(graphics, STONE, left + 1 + cx * PITCH, top + 1 + cy * PITCH);
            }
        }
        cell(graphics, FOOD, left + 1 + foodX * PITCH, top + 1 + foodY * PITCH);
        blockOutline(graphics, left + 1 + foodX * PITCH, top + 1 + foodY * PITCH);

        boolean first = true;
        for (int[] seg : body) {
            Identifier tex = first ? (dead ? HEAD_DEAD : HEAD_OK) : (dead ? BODY_DEAD : BODY_OK);
            cell(graphics, tex, left + 1 + seg[0] * PITCH, top + 1 + seg[1] * PITCH);
            blockOutline(graphics, left + 1 + seg[0] * PITCH, top + 1 + seg[1] * PITCH);
            first = false;
        }

        frame(graphics, wx, wy, ww, wh);
        graphics.text(this.font, "Worm", wx + 8, wy + 6, 0xFF404040, false);

        String scoreText = "Score: " + score + "   Best: " + best;
        graphics.text(this.font, scoreText, (this.width - this.font.width(scoreText)) / 2, wy + wh + 3, 0xFFFFFFFF, true);

        if (dead) deathBanner(graphics, this.font, left + boardW / 2, top + boardH / 2);
    }

    static void deathBanner(GuiGraphicsExtractor g, net.minecraft.client.gui.Font font, int cx, int cy) {
        banner(g, font, cx, cy, "You died!", 0xFFFF5555);
    }

    static void banner(GuiGraphicsExtractor g, net.minecraft.client.gui.Font font, int cx, int cy, String a, int color) {
        String b = "Press any key to restart";
        int w = Math.max(font.width(a), font.width(b));
        g.fill(cx - w / 2 - 6, cy - 16, cx + w / 2 + 6, cy + 16, 0xD0000000);
        g.text(font, a, cx - font.width(a) / 2, cy - 11, color, true);
        g.text(font, b, cx - font.width(b) / 2, cy + 3, 0xFFFFFFFF, true);
    }

    static void blockOutline(GuiGraphicsExtractor g, int x, int y) {
        int c = 0x70000000;
        g.fill(x, y, x + 16, y + 1, c);
        g.fill(x, y + 15, x + 16, y + 16, c);
        g.fill(x, y + 1, x + 1, y + 15, c);
        g.fill(x + 15, y + 1, x + 16, y + 15, c);
    }

    static void cell(GuiGraphicsExtractor g, Identifier tex, int x, int y) {
        g.blit(RenderPipelines.GUI_TEXTURED, tex, x, y, 0f, 0f, 16, 16, 16, 16);
    }

    private static void tile(GuiGraphicsExtractor g, int x, int y, int u, int v, int segW, int segH, int len, boolean horiz) {
        int seg = horiz ? segW : segH;
        for (int o = 0; o < len; o += seg) {
            int l = Math.min(seg, len - o);
            if (horiz) {
                g.blit(RenderPipelines.GUI_TEXTURED, WINDOW, x + o, y, (float) u, (float) v, l, segH, 256, 256);
            } else {
                g.blit(RenderPipelines.GUI_TEXTURED, WINDOW, x, y + o, (float) u, (float) v, segW, l, 256, 256);
            }
        }
    }

    static void frame(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        int midW = SRC_W - FRAME_L * 2;
        int midH = SRC_H - FRAME_T - FRAME_B;
        int r = x + w - FRAME_L;
        int b = y + h - FRAME_B;
        tile(g, x + FRAME_L, y, FRAME_L, 0, midW, FRAME_T, w - FRAME_L * 2, true);
        tile(g, x + FRAME_L, b, FRAME_L, SRC_H - FRAME_B, midW, FRAME_B, w - FRAME_L * 2, true);
        tile(g, x, y + FRAME_T, 0, FRAME_T, FRAME_L, midH, h - FRAME_T - FRAME_B, false);
        tile(g, r, y + FRAME_T, SRC_W - FRAME_L, FRAME_T, FRAME_L, midH, h - FRAME_T - FRAME_B, false);
        g.blit(RenderPipelines.GUI_TEXTURED, WINDOW, x, y, 0f, 0f, FRAME_L, FRAME_T, 256, 256);
        g.blit(RenderPipelines.GUI_TEXTURED, WINDOW, r, y, (float) (SRC_W - FRAME_L), 0f, FRAME_L, FRAME_T, 256, 256);
        g.blit(RenderPipelines.GUI_TEXTURED, WINDOW, x, b, 0f, (float) (SRC_H - FRAME_B), FRAME_L, FRAME_B, 256, 256);
        g.blit(RenderPipelines.GUI_TEXTURED, WINDOW, r, b, (float) (SRC_W - FRAME_L), (float) (SRC_H - FRAME_B), FRAME_L, FRAME_B, 256, 256);
    }
}
