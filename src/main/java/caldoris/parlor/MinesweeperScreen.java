package caldoris.parlor;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Random;

public class MinesweeperScreen extends Screen {
    private static final int COLS = 16;
    private static final int ROWS = 10;
    private static final int MINES = 25;
    private static final int CELL = 16;
    private static final int P = WormScreen.PITCH;

    private static final Identifier HIDDEN = tex("moss_block");
    private static final Identifier OPEN = tex("stone");
    private static final Identifier TNT = tex("tnt_side");

    private static final int[] NUMBER_COLORS = {
            0, 0xFF3F5FFF, 0xFF1FA01F, 0xFFE03030, 0xFF1A1A9A, 0xFF9A1A1A, 0xFF1A9A9A, 0xFF303030, 0xFF707070
    };

    private static Identifier tex(String name) {
        return Identifier.withDefaultNamespace("textures/block/" + name + ".png");
    }

    private static final int MOSS_LINE = 0xFF3A4D1F;

    private static final String[] MARK = {
        "..o########o..",
        ".###########o.",
        "o##o......###o",
        "##o......##o#o",
        "##......##o.#o",
        "##.....##o..#o",
        "##....##o...#o",
        "##...##o....#o",
        "##..##o.....#o",
        "##.##o......#o",
        "####o......##o",
        "o##o......###o",
        ".o##########o.",
        "..oooooooooo.."
    };

    private static final String BEST_FILE = "minesweeper-best.txt";
    private static int bestSeconds = GameStore.load(BEST_FILE);

    private static final byte HIDE = 0;
    private static final byte SHOWN = 1;
    private static final byte FLAG = 2;

    private final Random random = new Random();
    private final GameInput gate = new GameInput();
    private final boolean[][] mine = new boolean[ROWS][COLS];
    private final int[][] adj = new int[ROWS][COLS];
    private final byte[][] state = new byte[ROWS][COLS];
    private boolean placed;
    private boolean over;
    private boolean won;
    private int explodedX = -1;
    private int explodedY = -1;
    private long startMs;
    private long endMs;
    private boolean wasLeft;
    private boolean wasRight;

    public MinesweeperScreen() {
        super(Component.literal("Minesweeper"));
        reset();
    }

    private void reset() {
        for (int y = 0; y < ROWS; y++) {
            java.util.Arrays.fill(mine[y], false);
            java.util.Arrays.fill(adj[y], 0);
            java.util.Arrays.fill(state[y], HIDE);
        }
        placed = false;
        over = false;
        won = false;
        explodedX = -1;
        explodedY = -1;
        startMs = 0;
        endMs = 0;
    }

    private void placeMines(int sx, int sy) {
        int put = 0;
        while (put < MINES) {
            int x = random.nextInt(COLS);
            int y = random.nextInt(ROWS);
            if (mine[y][x] || (Math.abs(x - sx) <= 1 && Math.abs(y - sy) <= 1)) continue;
            mine[y][x] = true;
            put++;
        }
        for (int y = 0; y < ROWS; y++) {
            for (int x = 0; x < COLS; x++) {
                int n = 0;
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        int nx = x + dx;
                        int ny = y + dy;
                        if ((dx != 0 || dy != 0) && nx >= 0 && ny >= 0 && nx < COLS && ny < ROWS && mine[ny][nx]) n++;
                    }
                }
                adj[y][x] = n;
            }
        }
        placed = true;
        startMs = System.currentTimeMillis();
    }

    private void reveal(int x, int y) {
        if (state[y][x] != HIDE) return;
        if (!placed) placeMines(x, y);
        if (mine[y][x]) {
            explode(x, y);
            return;
        }
        GameSounds.play("minecraft:block.stone.button.click_on", 1.4f, 0.5f);
        Deque<int[]> queue = new ArrayDeque<>();
        queue.add(new int[]{x, y});
        state[y][x] = SHOWN;
        while (!queue.isEmpty()) {
            int[] c = queue.poll();
            if (adj[c[1]][c[0]] != 0) continue;
            for (int dy = -1; dy <= 1; dy++) {
                for (int dx = -1; dx <= 1; dx++) {
                    int nx = c[0] + dx;
                    int ny = c[1] + dy;
                    if (nx < 0 || ny < 0 || nx >= COLS || ny >= ROWS || state[ny][nx] != HIDE) continue;
                    state[ny][nx] = SHOWN;
                    queue.add(new int[]{nx, ny});
                }
            }
        }
        checkWin();
    }

    private void chord(int x, int y) {
        if (state[y][x] != SHOWN || adj[y][x] == 0) return;
        int flags = 0;
        for (int dy = -1; dy <= 1; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                int nx = x + dx;
                int ny = y + dy;
                if (nx >= 0 && ny >= 0 && nx < COLS && ny < ROWS && state[ny][nx] == FLAG) flags++;
            }
        }
        if (flags != adj[y][x]) return;
        for (int dy = -1; dy <= 1; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                int nx = x + dx;
                int ny = y + dy;
                if (nx >= 0 && ny >= 0 && nx < COLS && ny < ROWS && state[ny][nx] == HIDE) reveal(nx, ny);
                if (over) return;
            }
        }
    }

    private void flag(int x, int y) {
        if (state[y][x] == SHOWN) return;
        state[y][x] = state[y][x] == FLAG ? HIDE : FLAG;
        GameSounds.play("minecraft:block.wool.place", 1.2f, 0.7f);
    }

    private void explode(int x, int y) {
        over = true;
        won = false;
        explodedX = x;
        explodedY = y;
        endMs = System.currentTimeMillis();
        GameSounds.play("minecraft:entity.generic.explode", 1f, 0.6f);
    }

    private void checkWin() {
        int hidden = 0;
        for (int y = 0; y < ROWS; y++) {
            for (int x = 0; x < COLS; x++) {
                if (state[y][x] != SHOWN) hidden++;
            }
        }
        if (hidden != MINES) return;
        over = true;
        won = true;
        endMs = System.currentTimeMillis();
        for (int y = 0; y < ROWS; y++) {
            for (int x = 0; x < COLS; x++) {
                if (mine[y][x]) state[y][x] = FLAG;
            }
        }
        int secs = Math.max(1, (int) ((endMs - startMs) / 1000));
        if (bestSeconds == 0 || secs < bestSeconds) {
            bestSeconds = secs;
            GameStore.save(BEST_FILE, secs);
        }
        GameSounds.play("minecraft:entity.player.levelup", 1f, 1f);
    }

    private int flagsPlaced() {
        int n = 0;
        for (byte[] row : state) {
            for (byte b : row) if (b == FLAG) n++;
        }
        return n;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        GameCursor.frame();

        int boardW = COLS * P + 1;
        int boardH = ROWS * P + 1;
        int ww = boardW + 18;
        int wh = boardH + 27;
        int wx = (this.width - ww) / 2;
        int wy = Math.max(24, (this.height - wh - 14) / 2);
        int left = wx + 9;
        int top = wy + 18;

        if (gate.shouldRestart(over)) reset();

        boolean l = Keys.mouseDown(Keys.MOUSE_LEFT);
        boolean r = Keys.mouseDown(Keys.MOUSE_RIGHT);
        int relX = mouseX - (left + 1);
        int relY = mouseY - (top + 1);
        int cx = relX >= 0 ? relX / P : -1;
        int cy = relY >= 0 ? relY / P : -1;
        boolean onTile = cx >= 0 && cy >= 0 && cx < COLS && cy < ROWS && relX % P < CELL && relY % P < CELL;
        GameCursor.hand(onTile && !over);
        if (onTile && !over) {
            if (l && !wasLeft) {
                if (state[cy][cx] == SHOWN) chord(cx, cy);
                else if (state[cy][cx] == HIDE) reveal(cx, cy);
            }
            if (r && !wasRight) flag(cx, cy);
        }
        wasLeft = l;
        wasRight = r;

        String controls = "Left Click: Reveal     Right Click: Flag     Esc: Quit";
        graphics.text(this.font, controls, (this.width - this.font.width(controls)) / 2, 15, 0xFFFFFFFF, true);

        graphics.fill(left, top, left + boardW, top + boardH, MOSS_LINE);
        for (int y = 0; y < ROWS; y++) {
            for (int x = 0; x < COLS; x++) {
                if (isShown(x, y)) {
                    int tx = left + 1 + x * P;
                    int ty = top + 1 + y * P;
                    graphics.fill(tx - 1, ty - 1, tx + CELL + 1, ty + CELL + 1, WormScreen.LINE);
                }
            }
        }
        for (int y = 0; y < ROWS; y++) {
            for (int x = 0; x < COLS; x++) {
                int tx = left + 1 + x * P;
                int ty = top + 1 + y * P;
                if (!isShown(x, y)) {
                    WormScreen.cell(graphics, HIDDEN, tx, ty);
                    WormScreen.blockOutline(graphics, tx, ty);
                    if (state[y][x] == FLAG) drawMark(graphics, tx, ty);
                    continue;
                }
                WormScreen.cell(graphics, OPEN, tx, ty);
                if (mine[y][x]) {
                    WormScreen.cell(graphics, TNT, tx, ty);
                    if (x == explodedX && y == explodedY) graphics.fill(tx, ty, tx + CELL, ty + CELL, 0x90FF2020);
                } else if (adj[y][x] > 0) {
                    String n = Integer.toString(adj[y][x]);
                    graphics.text(this.font, n, tx + (CELL - this.font.width(n)) / 2, ty + 4, NUMBER_COLORS[adj[y][x]], false);
                }
            }
        }

        if (over && !won) {
            for (int y = 0; y < ROWS; y++) {
                for (int x = 0; x < COLS; x++) {
                    if (state[y][x] == FLAG && !mine[y][x]) {
                        int tx = left + 1 + x * P;
                        int ty = top + 1 + y * P;
                        graphics.fill(tx, ty, tx + CELL, ty + CELL, 0x80FF0000);
                    }
                }
            }
        }

        WormScreen.frame(graphics, wx, wy, ww, wh);
        graphics.text(this.font, "Minesweeper", wx + 8, wy + 6, 0xFF404040, false);

        long now = over ? endMs : (placed ? System.currentTimeMillis() : startMs);
        int secs = placed ? (int) Math.max(0, (now - startMs) / 1000) : 0;
        String info = "Time: " + secs + "s   Mines: " + Math.max(0, MINES - flagsPlaced())
                + "   Best: " + (bestSeconds == 0 ? "-" : bestSeconds + "s");
        graphics.text(this.font, info, (this.width - this.font.width(info)) / 2, wy + wh + 3, 0xFFFFFFFF, true);

        if (over) {
            if (won) WormScreen.banner(graphics, this.font, left + boardW / 2, top + boardH / 2, "You win!", 0xFF55FF55);
            else WormScreen.deathBanner(graphics, this.font, left + boardW / 2, top + boardH / 2);
        }
    }

    private boolean isShown(int x, int y) {
        return state[y][x] == SHOWN || (over && !won && mine[y][x] && state[y][x] != FLAG);
    }

    private static void drawMark(GuiGraphicsExtractor g, int x, int y) {
        for (int py = 0; py < MARK.length; py++) {
            String row = MARK[py];
            for (int px = 0; px < row.length(); px++) {
                char c = row.charAt(px);
                if (c == '.') continue;
                int col = c == '#' ? 0xFFE00000 : 0xFFB30000;
                g.fill(x + 1 + px, y + 1 + py, x + 2 + px, y + 2 + py, col);
            }
        }
    }
}
