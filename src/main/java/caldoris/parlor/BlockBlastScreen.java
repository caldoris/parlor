package caldoris.parlor;

import caldoris.parlor.Gfx;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

public class BlockBlastScreen extends Screen {
    private static final int N = 8;
    private static final int CELL = 16;
    private static final int P = WormScreen.PITCH;
    private static final int BOARD = N * P + 1;
    private static final int SLOT_W = 5 * P + 1;
    private static final int SLOT_H = 5 * P + 1;
    private static final int GAP = 4;
    private static final int TRAY_W = SLOT_W * 3 + GAP * 2;
    private static final int[] COMBO_POINTS = {10, 20, 30, 40, 50, 65, 80, 95, 110, 125, 140, 155, 170, 185, 200,
            220, 240, 260, 280, 300, 325, 350, 375, 400, 430, 465, 500};

    private static int comboGain(int c) {
        if (c <= 1) return COMBO_POINTS[0];
        if (c <= COMBO_POINTS.length) return COMBO_POINTS[c - 1];
        return COMBO_POINTS[COMBO_POINTS.length - 1] + 50 * (c - COMBO_POINTS.length);
    }

    private static final Identifier STONE = tex("stone");
    private static final String[] COLORS = {"orange", "light_blue", "lime", "yellow", "magenta", "red", "cyan", "purple", "blue", "pink"};
    private static final Identifier[] BLOCKS = new Identifier[COLORS.length];

    static {
        for (int i = 0; i < COLORS.length; i++) BLOCKS[i] = tex(COLORS[i] + "_concrete");
    }

    private static Identifier tex(String name) {
        return Identifier.withDefaultNamespace("textures/block/" + name + ".png");
    }

    private static final String[][] BASE = {
            {"#"}, {"##"}, {"###"}, {"####"}, {"#####"},
            {"##", "##"}, {"###", "###", "###"}, {"###", "###"},
            {"##", "#."}, {"#.", "#.", "##"}, {"###", "#..", "#.."},
            {"###", ".#."}, {".##", "##."}, {"##.", ".##"},
            {"#.", ".#"}, {"#..", ".#.", "..#"}
    };
    private static final List<boolean[][]> SHAPES = new ArrayList<>();

    static {
        for (String[] rows : BASE) {
            boolean[][] shape = new boolean[rows.length][rows[0].length()];
            for (int r = 0; r < rows.length; r++) {
                for (int c = 0; c < rows[r].length(); c++) shape[r][c] = rows[r].charAt(c) == '#';
            }
            for (int rot = 0; rot < 4; rot++) {
                boolean dup = false;
                for (boolean[][] have : SHAPES) {
                    if (Arrays.deepEquals(have, shape)) {
                        dup = true;
                        break;
                    }
                }
                if (!dup) SHAPES.add(shape);
                shape = rotate(shape);
            }
        }
    }

    private static boolean[][] rotate(boolean[][] s) {
        int h = s.length;
        int w = s[0].length;
        boolean[][] out = new boolean[w][h];
        for (int r = 0; r < h; r++) {
            for (int c = 0; c < w; c++) out[c][h - 1 - r] = s[r][c];
        }
        return out;
    }

    private record Piece(boolean[][] shape, int color) {
        int h() {
            return shape.length;
        }

        int w() {
            return shape[0].length;
        }
    }

    private static final String SAVE_FILE = "blockblast-save.txt";
    private static final String BEST_FILE = "blockblast-best.txt";
    private static int best = GameStore.load(BEST_FILE);

    private final Random random = new Random();
    private final GameInput gate = new GameInput();
    private final int[][] grid = new int[N][N];
    private final Piece[] tray = new Piece[3];
    private int held = -1;
    private int selected = -1;
    private int pressX;
    private int pressY;
    private boolean dragMoved;
    private int score;
    private int streak;
    private boolean clearedThisSet;
    private boolean over;
    private boolean wasMouse;
    private String notice = "";
    private long noticeUntil;

    public BlockBlastScreen() {
        super(Component.literal("Block Blast"));
        if (!loadGame()) reset();
    }

    private void reset() {
        for (int[] row : grid) Arrays.fill(row, 0);
        score = 0;
        streak = 0;
        clearedThisSet = false;
        over = false;
        held = -1;
        selected = -1;
        deal();
        GameStore.delete(SAVE_FILE);
    }

    private void saveGame() {
        if (over) {
            GameStore.delete(SAVE_FILE);
            return;
        }
        StringBuilder sb = new StringBuilder();
        sb.append(score).append(' ').append(streak).append(' ').append(clearedThisSet ? 1 : 0).append('\n');
        for (int[] row : grid) {
            for (int v : row) sb.append(Character.forDigit(v, 16));
            sb.append('\n');
        }
        for (Piece p : tray) {
            if (p == null) {
                sb.append("-\n");
                continue;
            }
            sb.append(p.color()).append(';');
            for (int r = 0; r < p.h(); r++) {
                if (r > 0) sb.append('|');
                for (int c = 0; c < p.w(); c++) sb.append(p.shape()[r][c] ? '#' : '.');
            }
            sb.append('\n');
        }
        GameStore.saveText(SAVE_FILE, sb.toString());
    }

    private boolean loadGame() {
        String text = GameStore.loadText(SAVE_FILE);
        if (text == null) return false;
        try {
            String[] lines = text.split("\n");
            String[] head = lines[0].trim().split(" ");
            int sc = Integer.parseInt(head[0]);
            int st = Integer.parseInt(head[1]);
            boolean cs = head.length > 2 && head[2].equals("1");
            int[][] g = new int[N][N];
            for (int r = 0; r < N; r++) {
                String row = lines[1 + r].trim();
                if (row.length() != N) return false;
                for (int c = 0; c < N; c++) {
                    int v = Character.digit(row.charAt(c), 16);
                    if (v < 0 || v > COLORS.length) return false;
                    g[r][c] = v;
                }
            }
            Piece[] t = new Piece[3];
            for (int i = 0; i < 3; i++) {
                String line = lines[1 + N + i].trim();
                if (line.equals("-")) continue;
                String[] parts = line.split(";");
                int color = Integer.parseInt(parts[0]);
                if (color < 0 || color >= COLORS.length) return false;
                String[] rows = parts[1].split("\\|");
                boolean[][] shape = new boolean[rows.length][rows[0].length()];
                for (int r = 0; r < rows.length; r++) {
                    if (rows[r].length() != shape[0].length) return false;
                    for (int c = 0; c < rows[r].length(); c++) shape[r][c] = rows[r].charAt(c) == '#';
                }
                t[i] = new Piece(shape, color);
            }
            for (int r = 0; r < N; r++) System.arraycopy(g[r], 0, grid[r], 0, N);
            System.arraycopy(t, 0, tray, 0, 3);
            score = sc;
            streak = st;
            clearedThisSet = cs;
            over = false;
            held = -1;
            selected = -1;
            boolean any = false;
            for (Piece p : tray) any |= p != null;
            if (!any) deal();
            if (!anyFits()) {
                reset();
            }
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private void deal() {
        int shapes = SHAPES.size();
        double[] weight = new double[shapes];
        int filled = 0;
        for (int[] row : grid) {
            for (int v : row) if (v != 0) filled++;
        }
        double crowd = filled / (double) (N * N);
        for (int i = 0; i < shapes; i++) {
            boolean[][] shape = SHAPES.get(i);
            int cells = 0;
            for (boolean[] row : shape) for (boolean b : row) if (b) cells++;
            int bestLines = 0;
            int bestProgress = 0;
            for (int y = 0; y + shape.length <= N; y++) {
                for (int x = 0; x + shape[0].length <= N; x++) {
                    if (!fitsOn(grid, shape, x, y)) continue;
                    int[][] t = copy(grid);
                    put(t, shape, x, y);
                    bestLines = Math.max(bestLines, countFull(t));
                    bestProgress = Math.max(bestProgress, fullestLine(t));
                }
            }
            double w = 1 + 4 * bestLines;
            w += 0.4 * Math.max(0, bestProgress - 4);
            if (cells >= 4) w *= 1 + 0.6 * (1 - crowd);
            w *= 1 + crowd * Math.max(0, 6 - cells) / 2.0;
            weight[i] = w;
        }
        Piece[] chosen = new Piece[3];
        long board = toBits(grid);
        int tries = 20;
        int[][] cand = new int[tries][];
        int[] score = new int[tries];
        int count = 0;
        int top = -1;
        for (int attempt = 0; attempt < tries; attempt++) {
            int[] idx = new int[3];
            for (int i = 0; i < 3; i++) idx[i] = attempt % 2 == 0 ? pick(weight) : random.nextInt(shapes);
            int s = plan(board, idx);
            if (s < 0) continue;
            cand[count] = idx;
            score[count] = s;
            if (top < 0 || s > score[top]) top = count;
            count++;
        }
        int[] picked = null;
        if (count > 0) {
            int choice = top;
            if (random.nextDouble() >= HELP) choice = random.nextInt(count);
            else {
                int ties = 0;
                for (int i = 0; i < count; i++) {
                    if (score[i] == score[top] && random.nextInt(++ties) == 0) choice = i;
                }
            }
            picked = cand[choice];
        }
        if (picked != null) {
            for (int i = 0; i < 3; i++) chosen[i] = new Piece(SHAPES.get(picked[i]), random.nextInt(COLORS.length));
        } else {
            for (int attempt = 0; attempt < 25; attempt++) {
                for (int i = 0; i < 3; i++) {
                    chosen[i] = new Piece(SHAPES.get(pick(weight)), random.nextInt(COLORS.length));
                }
                List<boolean[][]> rest = new ArrayList<>();
                for (Piece c : chosen) rest.add(c.shape());
                if (solvable(grid, rest)) break;
            }
        }
        System.arraycopy(chosen, 0, tray, 0, 3);
        if (!anyFits()) {
            tray[0] = new Piece(new boolean[][]{{true}}, random.nextInt(COLORS.length));
        }
    }

    private static final double HELP = 0.7;

    private static final long[] ROW = new long[N];
    private static final long[] COL = new long[N];
    private static long[][] masks;

    private static void buildMasks() {
        for (int i = 0; i < N; i++) {
            ROW[i] = 0xFFL << (i * N);
            long c = 0;
            for (int r = 0; r < N; r++) c |= 1L << (r * N + i);
            COL[i] = c;
        }
        long[][] m = new long[SHAPES.size()][];
        for (int s = 0; s < m.length; s++) {
            boolean[][] shape = SHAPES.get(s);
            List<Long> list = new ArrayList<>();
            for (int y = 0; y + shape.length <= N; y++) {
                for (int x = 0; x + shape[0].length <= N; x++) {
                    long mask = 0;
                    for (int r = 0; r < shape.length; r++) {
                        for (int c = 0; c < shape[0].length; c++) {
                            if (shape[r][c]) mask |= 1L << ((y + r) * N + x + c);
                        }
                    }
                    list.add(mask);
                }
            }
            m[s] = new long[list.size()];
            for (int i = 0; i < m[s].length; i++) m[s][i] = list.get(i);
        }
        masks = m;
    }

    private static long toBits(int[][] g) {
        long b = 0;
        for (int y = 0; y < N; y++) {
            for (int x = 0; x < N; x++) {
                if (g[y][x] != 0) b |= 1L << (y * N + x);
            }
        }
        return b;
    }

    private int budget;

    private int plan(long board, int[] idx) {
        if (masks == null) buildMasks();
        budget = 60000;
        return search(board, idx, 0, 0);
    }

    private int search(long b, int[] idx, int used, int depth) {
        if (depth == 3) return 0;
        int best = -1;
        for (int i = 0; i < 3; i++) {
            if ((used & (1 << i)) != 0) continue;
            boolean dupe = false;
            for (int j = 0; j < i; j++) {
                if ((used & (1 << j)) == 0 && idx[j] == idx[i]) dupe = true;
            }
            if (dupe) continue;
            for (long m : masks[idx[i]]) {
                if ((b & m) != 0) continue;
                if (--budget < 0) return best;
                long nb = b | m;
                long full = 0;
                int lines = 0;
                for (int r = 0; r < N; r++) {
                    if ((nb & ROW[r]) == ROW[r]) {
                        full |= ROW[r];
                        lines++;
                    }
                    if ((nb & COL[r]) == COL[r]) {
                        full |= COL[r];
                        lines++;
                    }
                }
                nb &= ~full;
                int gain = lines * lines + (lines > 0 && nb == 0 ? 40 : 0);
                int rest = search(nb, idx, used | (1 << i), depth + 1);
                if (rest >= 0) best = Math.max(best, gain + rest);
            }
        }
        return best;
    }

    private int pick(double[] weight) {
        double sum = 0;
        for (double w : weight) sum += w;
        double r = random.nextDouble() * sum;
        for (int i = 0; i < weight.length; i++) {
            r -= weight[i];
            if (r <= 0) return i;
        }
        return weight.length - 1;
    }

    private static boolean fitsOn(int[][] g, boolean[][] shape, int gx, int gy) {
        for (int r = 0; r < shape.length; r++) {
            for (int c = 0; c < shape[0].length; c++) {
                if (shape[r][c] && g[gy + r][gx + c] != 0) return false;
            }
        }
        return true;
    }

    private static int linesCompleted(int[][] g, boolean[][] shape, int gx, int gy) {
        int[][] t = copy(g);
        put(t, shape, gx, gy);
        return countFull(t);
    }

    private static int fullestLine(int[][] g) {
        int best = 0;
        for (int i = 0; i < N; i++) {
            int row = 0;
            int col = 0;
            for (int j = 0; j < N; j++) {
                if (g[i][j] != 0) row++;
                if (g[j][i] != 0) col++;
            }
            best = Math.max(best, Math.max(row, col));
        }
        return best;
    }

    private static int countFull(int[][] g) {
        int lines = 0;
        for (int i = 0; i < N; i++) {
            boolean row = true;
            boolean col = true;
            for (int j = 0; j < N; j++) {
                row &= g[i][j] != 0;
                col &= g[j][i] != 0;
            }
            if (row) lines++;
            if (col) lines++;
        }
        return lines;
    }

    private static int[][] copy(int[][] g) {
        int[][] t = new int[N][];
        for (int i = 0; i < N; i++) t[i] = g[i].clone();
        return t;
    }

    private static void put(int[][] g, boolean[][] shape, int gx, int gy) {
        for (int r = 0; r < shape.length; r++) {
            for (int c = 0; c < shape[0].length; c++) {
                if (shape[r][c]) g[gy + r][gx + c] = 1;
            }
        }
    }

    private static void clearFull(int[][] g) {
        boolean[] row = new boolean[N];
        boolean[] col = new boolean[N];
        for (int i = 0; i < N; i++) {
            row[i] = true;
            col[i] = true;
            for (int j = 0; j < N; j++) {
                if (g[i][j] == 0) row[i] = false;
                if (g[j][i] == 0) col[i] = false;
            }
        }
        for (int i = 0; i < N; i++) {
            for (int j = 0; j < N; j++) {
                if (row[i] || col[j]) g[i][j] = 0;
            }
        }
    }

    private static boolean solvable(int[][] g, List<boolean[][]> shapes) {
        if (shapes.isEmpty()) return true;
        for (int i = 0; i < shapes.size(); i++) {
            boolean[][] shape = shapes.get(i);
            List<boolean[][]> rest = new ArrayList<>(shapes);
            rest.remove(i);
            for (int y = 0; y + shape.length <= N; y++) {
                for (int x = 0; x + shape[0].length <= N; x++) {
                    if (!fitsOn(g, shape, x, y)) continue;
                    int[][] t = copy(g);
                    put(t, shape, x, y);
                    clearFull(t);
                    if (solvable(t, rest)) return true;
                }
            }
        }
        return false;
    }

    private boolean fits(Piece p, int gx, int gy) {
        if (gx < 0 || gy < 0 || gx + p.w() > N || gy + p.h() > N) return false;
        for (int r = 0; r < p.h(); r++) {
            for (int c = 0; c < p.w(); c++) {
                if (p.shape()[r][c] && grid[gy + r][gx + c] != 0) return false;
            }
        }
        return true;
    }

    private boolean fitsAnywhere(Piece p) {
        for (int y = 0; y < N; y++) {
            for (int x = 0; x < N; x++) {
                if (fits(p, x, y)) return true;
            }
        }
        return false;
    }

    private boolean anyFits() {
        for (Piece p : tray) {
            if (p != null && fitsAnywhere(p)) return true;
        }
        return false;
    }

    private void place(Piece p, int gx, int gy) {
        int cells = 0;
        for (int r = 0; r < p.h(); r++) {
            for (int c = 0; c < p.w(); c++) {
                if (p.shape()[r][c]) {
                    grid[gy + r][gx + c] = p.color() + 1;
                    cells++;
                }
            }
        }
        boolean[] rowFull = new boolean[N];
        boolean[] colFull = new boolean[N];
        int lines = 0;
        for (int i = 0; i < N; i++) {
            rowFull[i] = true;
            colFull[i] = true;
            for (int j = 0; j < N; j++) {
                if (grid[i][j] == 0) rowFull[i] = false;
                if (grid[j][i] == 0) colFull[i] = false;
            }
            if (rowFull[i]) lines++;
            if (colFull[i]) lines++;
        }
        for (int i = 0; i < N; i++) {
            for (int j = 0; j < N; j++) {
                if (rowFull[i] || colFull[j]) grid[i][j] = 0;
            }
        }

        int gained = cells;
        String msg = "";
        GameSounds.play("minecraft:block.stone.place", 0.9f + random.nextFloat() * 0.2f, 1f);
        if (lines > 0) {
            clearedThisSet = true;
            streak++;
            boolean empty = true;
            for (int[] row : grid) {
                for (int v : row) empty &= v == 0;
            }
            int multiplier = empty ? 10 : lines;
            int clearPoints = comboGain(streak) * multiplier;
            gained += clearPoints;
            float pitch = Math.min(2f, 0.8f + Math.min(streak, 24) * 0.05f);
            GameSounds.play("minecraft:entity.experience_orb.pickup", pitch, 1f);
            if (lines > 1) GameSounds.play("minecraft:entity.experience_orb.pickup", Math.min(2f, pitch * 1.25f), 1f);
            if (empty) GameSounds.play("minecraft:entity.player.levelup", 1f, 1f);
            msg = "Combo x" + streak + "!  +" + clearPoints + (empty ? "     Board cleared!" : "");
        }
        if (!msg.isEmpty()) {
            notice = msg;
            noticeUntil = System.currentTimeMillis() + 3000;
        }
        score += gained;
        if (score > best) {
            best = score;
            GameStore.save(BEST_FILE, best);
        }
    }

    private void commit(int idx, int ax, int ay) {
        Piece p = tray[idx];
        place(p, ax, ay);
        tray[idx] = null;
        boolean empty = true;
        for (Piece t : tray) empty &= t == null;
        if (empty) {
            if (!clearedThisSet) streak = 0;
            clearedThisSet = false;
            deal();
        }
        if (!anyFits()) over = true;
        saveGame();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        GameCursor.frame();

        int ww = BOARD + 18;
        int wh = BOARD + 27;
        int totalH = wh + 14 + SLOT_H;
        int wy = Math.max(24, (this.height - totalH) / 2);
        int wx = (this.width - ww) / 2;
        int boardX = wx + 9;
        int boardY = wy + 18;
        int left = (this.width - TRAY_W) / 2;
        int trayY = wy + wh + 14;

        if (gate.shouldRestart(over)) reset();

        boolean mouse = Gfx.leftDown();
        boolean pressed = mouse && !wasMouse;
        if (!over) {
            boolean hoverPiece = held >= 0 || selected >= 0;
            for (int i = 0; i < 3; i++) {
                if (tray[i] != null && Gfx.in(mouseX, mouseY, left + i * (SLOT_W + GAP), trayY, SLOT_W, SLOT_H)) hoverPiece = true;
            }
            GameCursor.hand(hoverPiece);
        }
        if (pressed && !over) {
            int hit = -1;
            for (int i = 0; i < 3; i++) {
                if (tray[i] != null && Gfx.in(mouseX, mouseY, left + i * (SLOT_W + GAP), trayY, SLOT_W, SLOT_H)) hit = i;
            }
            if (hit >= 0) {
                held = hit;
                pressX = mouseX;
                pressY = mouseY;
                dragMoved = false;
            } else if (selected >= 0 && tray[selected] != null) {
                Piece sp = tray[selected];
                int ax = Math.round((mouseX - pieceW(sp) / 2f - (boardX + 1)) / P);
                int ay = Math.round((mouseY - pieceH(sp) / 2f - (boardY + 1)) / P);
                if (fits(sp, ax, ay)) commit(selected, ax, ay);
                selected = -1;
            }
        }
        int anchorX = 0;
        int anchorY = 0;
        boolean valid = false;
        int act = -1;
        if (held >= 0) {
            if (Math.abs(mouseX - pressX) > 3 || Math.abs(mouseY - pressY) > 3) dragMoved = true;
            if (dragMoved) act = held;
        } else if (selected >= 0 && tray[selected] != null) {
            act = selected;
        }
        if (act >= 0) {
            Piece p = tray[act];
            anchorX = Math.round((mouseX - pieceW(p) / 2f - (boardX + 1)) / P);
            anchorY = Math.round((mouseY - pieceH(p) / 2f - (boardY + 1)) / P);
            valid = fits(p, anchorX, anchorY);
        }
        if (held >= 0 && !mouse) {
            if (dragMoved) {
                if (valid) commit(held, anchorX, anchorY);
                selected = -1;
                act = -1;
                valid = false;
            } else {
                selected = selected == held ? -1 : held;
            }
            held = -1;
        }
        wasMouse = mouse;

        String controls = "Drag Or Click Pieces Onto The Grid     Esc: Quit";
        graphics.text(this.font, controls, (this.width - this.font.width(controls)) / 2, 15, 0xFFFFFFFF, true);

        graphics.fill(boardX, boardY, boardX + BOARD, boardY + BOARD, WormScreen.LINE);
        for (int y = 0; y < N; y++) {
            for (int x = 0; x < N; x++) {
                int v = grid[y][x];
                WormScreen.cell(graphics, v != 0 ? BLOCKS[v - 1] : STONE, boardX + 1 + x * P, boardY + 1 + y * P);
                if (v != 0) WormScreen.blockOutline(graphics, boardX + 1 + x * P, boardY + 1 + y * P);
            }
        }

        if (act >= 0 && valid) {
            Piece p = tray[act];
            boolean[][] filled = new boolean[N][N];
            for (int y = 0; y < N; y++) {
                for (int x = 0; x < N; x++) filled[y][x] = grid[y][x] != 0;
            }
            for (int r = 0; r < p.h(); r++) {
                for (int c = 0; c < p.w(); c++) {
                    if (p.shape()[r][c]) filled[anchorY + r][anchorX + c] = true;
                }
            }
            for (int i = 0; i < N; i++) {
                boolean row = true;
                boolean col = true;
                for (int j = 0; j < N; j++) {
                    row &= filled[i][j];
                    col &= filled[j][i];
                }
                for (int j = 0; j < N; j++) {
                    if (row) highlight(graphics, boardX + 1 + j * P, boardY + 1 + i * P);
                    if (col) highlight(graphics, boardX + 1 + i * P, boardY + 1 + j * P);
                }
            }
            for (int r = 0; r < p.h(); r++) {
                for (int c = 0; c < p.w(); c++) {
                    if (p.shape()[r][c]) {
                        int gx = boardX + 1 + (anchorX + c) * P;
                        int gy = boardY + 1 + (anchorY + r) * P;
                        graphics.fill(gx, gy, gx + CELL, gy + CELL, 0x70FFFFFF);
                    }
                }
            }
        }

        for (int i = 0; i < 3; i++) {
            int sx = left + i * (SLOT_W + GAP);
            Piece p = tray[i];
            if (p == null || (i == held && dragMoved)) continue;
            drawPiece(graphics, p, sx + (SLOT_W - pieceW(p)) / 2, trayY + (SLOT_H - pieceH(p)) / 2,
                    !fitsAnywhere(p));
            if (i == selected) {
                int fx = sx + 1;
                int fy = trayY;
                graphics.fill(fx, fy, fx + SLOT_W - 2, fy + 1, 0xFFFFD84A);
                graphics.fill(fx, fy + SLOT_H - 1, fx + SLOT_W - 2, fy + SLOT_H, 0xFFFFD84A);
                graphics.fill(fx, fy, fx + 1, fy + SLOT_H, 0xFFFFD84A);
                graphics.fill(fx + SLOT_W - 3, fy, fx + SLOT_W - 2, fy + SLOT_H, 0xFFFFD84A);
            }
        }

        WormScreen.frame(graphics, wx, wy, ww, wh);
        graphics.text(this.font, "Block Blast", wx + 8, wy + 6, 0xFF404040, false);

        String scoreText = "Score: " + score + "   Best: " + best;
        if (streak > 1) scoreText += "   Combo: " + streak;
        graphics.text(this.font, scoreText, (this.width - this.font.width(scoreText)) / 2, wy + wh + 3, 0xFFFFFFFF, true);
        if (System.currentTimeMillis() < noticeUntil) {
            graphics.text(this.font, notice, wx + ww + 8, wy + 22, 0xFFFFE066, true);
        }

        if (over) WormScreen.deathBanner(graphics, this.font, boardX + BOARD / 2, boardY + BOARD / 2);

        if (held >= 0 && dragMoved) {
            Piece p = tray[held];
            drawPiece(graphics, p, mouseX - pieceW(p) / 2, mouseY - pieceH(p) / 2, false);
        }
    }

    private void drawPiece(GuiGraphicsExtractor g, Piece p, int x, int y, boolean dim) {
        for (int r = 0; r < p.h(); r++) {
            for (int c = 0; c < p.w(); c++) {
                if (!p.shape()[r][c]) continue;
                int tx = x + c * P;
                int ty = y + r * P;
                WormScreen.cell(g, BLOCKS[p.color()], tx, ty);
                WormScreen.blockOutline(g, tx, ty);
                if (dim) g.fill(tx, ty, tx + CELL, ty + CELL, 0xA0000000);
            }
        }
    }

    private static int pieceW(Piece p) {
        return p.w() * P - 1;
    }

    private static int pieceH(Piece p) {
        return p.h() * P - 1;
    }

    private static void highlight(GuiGraphicsExtractor g, int x, int y) {
        g.fill(x, y, x + CELL, y + CELL, 0x90FFE066);
    }
}
