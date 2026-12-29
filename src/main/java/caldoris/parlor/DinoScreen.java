package caldoris.parlor;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

public class DinoScreen extends Screen {
    private static final int W = 339;
    private static final int SKY = 104;
    private static final int GROUND = 16;
    private static final int BOARD_W = W + 2;
    private static final int BOARD_H = 1 + SKY + 1 + GROUND + 1;

    private static final int SKY_COLOR = 0xFF22262B;

    private static final Identifier CACTUS = block("cactus_side");
    private static final Identifier SAND = block("sand");

    private static final double GRAVITY = 1900;
    private static final double JUMP_SPEED = 560;
    private static final double START_SPEED = 210;
    private static final double MAX_SPEED = 480;
    private static final double ACCEL = 5;

    private static final int DINO_X = 36;
    private static final int DINO_W = 20;
    private static final int DINO_H = 20;
    private static final int DUCK_W = 20;
    private static final int DUCK_H = 13;

    private static final String BEST_FILE = "dino-best.txt";
    private static int best = GameStore.load(BEST_FILE);

    private static final String[] BIRD_UP = {
            ".......GG...........",
            "......GGGG..........",
            ".....GGGGGG.........",
            "....DGGGGGG....GG...",
            "....DGGGGGGGGGGGGGGG",
            "..DDDGGGGGGGGGGGkGGG",
            "....DDGGGGGGGGGGGG..",
            "......DDDDDDDDDD....",
            "........DDDDD.......",
    };

    private static final String[] BIRD_DOWN = {
            "....................",
            "....................",
            "....................",
            "..........GG....GG..",
            "..DDDGGGGGGGGGGGGGGG",
            "....DGGGGGGGGGGGkGGG",
            "....DGGGGGGGGGGGG...",
            ".....DGGGGGGGGGD....",
            "....GGGGGGGGGD......",
            "...GGGGGG...........",
            "..GGGG..............",
    };

    private static Identifier block(String name) {
        return Identifier.withDefaultNamespace("textures/block/" + name + ".png");
    }

    private static final class Obstacle {
        double x;
        final boolean bird;
        final int cols;
        final int rows;
        final int w;
        final int h;
        final int lift;

        Obstacle(double x, boolean bird, int cols, int rows, int lift, int w, int h) {
            this.x = x;
            this.bird = bird;
            this.cols = cols;
            this.rows = rows;
            this.lift = lift;
            this.w = w;
            this.h = h;
        }
    }

    private final Random random = new Random();
    private final List<Obstacle> obstacles = new ArrayList<>();
    private final List<double[]> clouds = new ArrayList<>();

    private final GameInput gate = new GameInput();
    private boolean started;
    private boolean dead;
    private double dinoY;
    private double vy;
    private boolean ducking;
    private double speed;
    private double distance;
    private double edge;
    private double gap;
    private double anim;
    private int score;
    private int lastHundred;
    private long lastNanos;
    private boolean wasJump;

    public DinoScreen() {
        super(Component.literal("Dino"));
        reset(false);
        for (int i = 0; i < 4; i++) {
            clouds.add(new double[]{random.nextInt(W), 8 + random.nextInt(40), 22 + random.nextInt(16)});
        }
    }

    private void reset(boolean run) {
        obstacles.clear();
        started = run;
        dead = false;
        dinoY = 0;
        vy = 0;
        ducking = false;
        speed = START_SPEED;
        distance = 0;
        edge = W + 140;
        gap = 0;
        anim = 0;
        score = 0;
        lastHundred = 0;
        lastNanos = System.nanoTime();
    }

    private static boolean down(int... keys) {
        for (int k : keys) {
            if (Keys.down(k)) return true;
        }
        return false;
    }

    private void update(double dt) {
        boolean jump = down(Keys.SPACE, Keys.UP, Keys.W);
        boolean duck = down(Keys.DOWN, Keys.S);

        if (!started) {
            if (jump && !wasJump) {
                started = true;
                lastNanos = System.nanoTime();
            }
            wasJump = jump;
            return;
        }
        wasJump = jump;

        boolean onGround = dinoY <= 0;
        if (jump && onGround) {
            vy = JUMP_SPEED;
            dinoY = 0.01;
            GameSounds.play("minecraft:entity.rabbit.jump", 1.1f, 0.5f);
        }
        onGround = dinoY <= 0;
        ducking = duck && onGround;

        if (!onGround || vy > 0) {
            double g = duck ? GRAVITY * 3 : GRAVITY;
            dinoY += vy * dt;
            vy -= g * dt;
            if (dinoY <= 0) {
                dinoY = 0;
                vy = 0;
            }
        }

        speed = Math.min(MAX_SPEED, speed + ACCEL * dt);
        distance += speed * dt;
        anim += dt * (speed / 40.0);
        score = (int) (distance / 30);
        if (score > best) best = score;
        if (score / 100 > lastHundred) {
            lastHundred = score / 100;
            GameSounds.play("minecraft:entity.experience_orb.pickup", 1.6f, 0.4f);
        }

        edge -= speed * dt;
        for (int i = obstacles.size() - 1; i >= 0; i--) {
            Obstacle o = obstacles.get(i);
            o.x -= (o.bird ? speed + 40 : speed) * dt;
            if (o.x + o.w < 0) obstacles.remove(i);
        }
        for (double[] c : clouds) {
            c[0] -= speed * 0.15 * dt;
            if (c[0] + c[2] < 0) {
                c[0] = W + random.nextInt(60);
                c[1] = 8 + random.nextInt(40);
                c[2] = 22 + random.nextInt(16);
            }
        }

        if (edge < W - gap) spawn();

        double dw = ducking ? DUCK_W : DINO_W;
        double dh = ducking ? DUCK_H : DINO_H;
        double dl = DINO_X + 4;
        double dr = DINO_X + dw - 4;
        double db = dinoY + 2;
        double dt2 = dinoY + dh - 3;
        for (Obstacle o : obstacles) {
            double ol = o.x + 3;
            double or = o.x + o.w - 3;
            double ob = o.lift + 2;
            double ot = o.lift + o.h - 3;
            if (dr > ol && dl < or && dt2 > ob && db < ot) {
                die();
                return;
            }
        }
    }

    private void spawn() {
        Obstacle o;
        if (score >= 200 && random.nextInt(4) == 0) {
            int[] lifts = {4, 14, 30};
            o = new Obstacle(W, true, 0, 0, lifts[random.nextInt(3)], 20, 11);
        } else {
            int cols = 1 + random.nextInt(3);
            int rows = cols == 3 ? 1 : 1 + random.nextInt(2);
            o = new Obstacle(W, false, cols, rows, 0, cols * 16, rows * 16);
        }
        obstacles.add(o);
        edge = W + o.w;
        gap = speed * (0.85 + random.nextDouble() * 0.9) + (o.bird ? 60 : 0);
    }

    private void die() {
        dead = true;
        GameSounds.play("minecraft:entity.player.hurt", 0.8f, 0.7f);
        GameStore.save(BEST_FILE, best);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        super.extractRenderState(g, mouseX, mouseY, delta);
        GameCursor.frame();

        long now = System.nanoTime();
        double dt = Math.min(0.05, (now - lastNanos) / 1e9);
        lastNanos = now;
        if (gate.shouldRestart(dead)) {
            reset(true);
            wasJump = true;
        }
        if (!dead) update(dt);

        int ww = BOARD_W + 18;
        int wh = BOARD_H + 27;
        int wx = (this.width - ww) / 2;
        int wy = Math.max(24, (this.height - wh - 14) / 2);
        int left = wx + 9;
        int top = wy + 18;

        String controls = "Space / Up / W: Jump     Down / S: Duck     Esc: Quit";
        g.text(this.font, controls, (this.width - this.font.width(controls)) / 2, 15, 0xFFFFFFFF, true);

        g.fill(left, top, left + BOARD_W, top + BOARD_H, WormScreen.LINE);
        int ix = left + 1;
        int iy = top + 1;
        g.fill(ix, iy, ix + W, iy + SKY, SKY_COLOR);
        int groundTop = iy + SKY + 1;
        int feet = iy + SKY;

        for (double[] c : clouds) {
            int cx = (int) c[0];
            int cy = iy + (int) c[1];
            int cw = (int) c[2];
            clipFill(g, ix, cx, cy, cw, 4, 0x38FFFFFF);
            clipFill(g, ix, cx + 4, cy - 3, cw - 10, 3, 0x38FFFFFF);
        }

        int off = (int) (distance % 16);
        for (int gx = -off; gx < W; gx += 16) {
            clipBlit(g, SAND, ix, ix + gx, groundTop, 16, 16);
        }

        for (Obstacle o : obstacles) {
            int ox = ix + (int) o.x;
            if (o.bird) {
                String[] art = ((int) (anim * 2) & 1) == 0 ? BIRD_UP : BIRD_DOWN;
                int by = feet - o.lift - art.length;
                drawArt(g, ix, art, ox, by, 0xFFC9CED6, 0xFF7C838F, false);
            } else {
                for (int r = 0; r < o.rows; r++) {
                    for (int c = 0; c < o.cols; c++) {
                        clipBlit(g, CACTUS, ix, ox + c * 16, feet - (r + 1) * 16, 16, 16);
                    }
                }
            }
        }

        drawDino(g, ix + DINO_X, feet);

        WormScreen.frame(g, wx, wy, ww, wh);
        g.text(this.font, "Dino", wx + 8, wy + 6, 0xFF404040, false);

        String info = "Score: " + score + "   Best: " + best;
        g.text(this.font, info, (this.width - this.font.width(info)) / 2, wy + wh + 3, 0xFFFFFFFF, true);

        if (!started) {
            String s = "Press Space To Start";
            int cx = left + BOARD_W / 2;
            g.fill(cx - this.font.width(s) / 2 - 6, iy + 14, cx + this.font.width(s) / 2 + 6, iy + 30, 0xD0000000);
            g.text(this.font, s, cx - this.font.width(s) / 2, iy + 18, 0xFFFFFFFF, true);
        }
        if (dead) WormScreen.banner(g, this.font, left + BOARD_W / 2, iy + 40, "Game Over", 0xFFFF5555);
    }

    private static int sc(double u) {
        return (int) Math.round(u * 1.5);
    }

    private static int shade(int color, double f) {
        int r = Math.min(255, (int) Math.round(((color >> 16) & 255) * f));
        int gr = Math.min(255, (int) Math.round(((color >> 8) & 255) * f));
        int b = Math.min(255, (int) Math.round((color & 255) * f));
        return 0xFF000000 | r << 16 | gr << 8 | b;
    }

    private static final double[] PATCH = {1.0, 0.92, 1.07, 0.88, 0.97, 1.04};
    private static final int BEAK_TOP = 0xFF8A6428;
    private static final int BEAK_DARK = 0xFF6B4A1E;
    private static final int WATTLE_RED = 0xFFB00000;
    private static final int FOOT_LIGHT = 0xFFF5D86A;
    private static final int FOOT_DARK = 0xFFD9A93A;
    private static final int STICK = 0xFFE8C860;

    private static void patchy(GuiGraphicsExtractor g, int x, int base, double u0, double v0, double u1, double v1, int color, int seed) {
        for (int cu = (int) Math.floor(u0); cu < Math.ceil(u1); cu++) {
            for (int cv = (int) Math.floor(v0); cv < Math.ceil(v1); cv++) {
                int a = x + sc(Math.max(u0, cu));
                int b = x + sc(Math.min(u1, cu + 1));
                int c = base - sc(24 - Math.max(v0, cv));
                int e = base - sc(24 - Math.min(v1, cv + 1));
                if (b <= a || e <= c) continue;
                int h = ((cu - (int) Math.floor(u0)) * 73856093) ^ ((cv - (int) Math.floor(v0)) * 19349663) ^ (seed * 83492791);
                g.fill(a, c, b, e, shade(color, PATCH[Math.floorMod(h >>> 3, PATCH.length)]));
            }
        }
    }

    private static void leg(GuiGraphicsExtractor g, int x, int base, double u, double v0, double v1) {
        int lx = x + sc(u);
        int top = base - sc(24 - v0);
        int bottom = base - sc(24 - v1);
        g.fill(lx, top, lx + 1, bottom, STICK);
        g.fill(lx - 1, bottom - 2, lx + 5, bottom - 1, FOOT_LIGHT);
        g.fill(lx - 1, bottom - 1, lx + 5, bottom, FOOT_DARK);
    }

    private void drawDino(GuiGraphicsExtractor g, int x, int feet) {
        int body = dead ? 0xFFB85050 : 0xFFDADADA;
        int head = dead ? 0xFFCC6666 : 0xFFEEEEEE;
        boolean a = ((int) (anim * 2) & 1) == 0;
        if (ducking) {
            double bt = 17;
            leg(g, x, feet, 3, bt + 6, a ? 24 : 23);
            leg(g, x, feet, 5.5, bt + 6, a ? 23 : 24);
            patchy(g, x, feet, 0, bt, 8, bt + 6, body, 1);
            patchy(g, x, feet, 7, bt - 2, 10, bt + 4, head, 2);
            g.fill(x + sc(10), feet - sc(24 - (bt)), x + sc(12), feet - sc(24 - (bt + 2)), BEAK_DARK);
            g.fill(x + sc(10), feet - sc(24 - (bt)), x + sc(12), feet - sc(24 - (bt)) + 1, BEAK_TOP);
            g.fill(x + sc(10), feet - sc(24 - (bt + 2)), x + sc(10.8), feet - sc(24 - (bt + 4)), WATTLE_RED);
            return;
        }
        int base = feet - (int) Math.round(dinoY);
        boolean air = dinoY > 0;
        leg(g, x, base, 3, 19, air || a ? 24 : 22);
        leg(g, x, base, 5.5, 19, air || !a ? 24 : 22);
        patchy(g, x, base, 0, 13, 8, 19, body, 1);
        patchy(g, x, base, 7, 9, 10, 15, head, 2);
        int bx0 = x + sc(10);
        int bx1 = x + sc(12);
        int by0 = base - sc(24 - 11);
        int by1 = base - sc(24 - 13);
        g.fill(bx0, by0, bx1, by1, BEAK_DARK);
        g.fill(bx0, by0, bx1, by0 + 1, BEAK_TOP);
        g.fill(bx0, by1, x + sc(10.8), base - sc(24 - 15), WATTLE_RED);
    }

    private static void drawArt(GuiGraphicsExtractor g, int clipLeft, String[] art, int x, int y, int body, int shade, boolean dead) {
        for (int r = 0; r < art.length; r++) {
            String row = art[r];
            int c = 0;
            while (c < row.length()) {
                char ch = row.charAt(c);
                if (ch == '.') {
                    c++;
                    continue;
                }
                int end = c + 1;
                while (end < row.length() && row.charAt(end) == ch) end++;
                int col = switch (ch) {
                    case 'G' -> body;
                    case 'D' -> shade;
                    case 'w' -> 0xFFFFFFFF;
                    default -> dead ? 0xFFFFFF55 : 0xFF111111;
                };
                if (clipLeft == 0) {
                    g.fill(x + c, y + r, x + end, y + r + 1, col);
                } else {
                    clipFill(g, clipLeft, x + c, y + r, end - c, 1, col);
                }
                c = end;
            }
        }
    }

    private static void clipFill(GuiGraphicsExtractor g, int boardLeft, int x, int y, int w, int h, int color) {
        int l = Math.max(x, boardLeft);
        int r = Math.min(x + w, boardLeft + W);
        if (r > l) g.fill(l, y, r, y + h, color);
    }

    private static void clipBlit(GuiGraphicsExtractor g, Identifier tex, int boardLeft, int x, int y, int w, int h) {
        int l = Math.max(x, boardLeft);
        int r = Math.min(x + w, boardLeft + W);
        if (r <= l) return;
        g.blit(RenderPipelines.GUI_TEXTURED, tex, l, y, (float) (l - x), 0f, r - l, h, 16, 16);
    }
}
