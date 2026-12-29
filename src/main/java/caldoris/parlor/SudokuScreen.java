package caldoris.parlor;

import caldoris.parlor.Gfx;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import java.util.Random;

public class SudokuScreen extends Screen {
    private enum Difficulty {
        MEDIUM("Medium", 35), HARD("Hard", 28), EXTREME("Extreme", 23);

        final String label;
        final int clues;

        Difficulty(String label, int clues) {
            this.label = label;
            this.clues = clues;
        }
    }

    private enum Mode {MENU, GENERATING, PLAY, SOLVED}

    private static final int CELL = 16;
    private static final int[] POS = new int[9];
    private static final int BOARD;

    static {
        int p = 2;
        for (int i = 0; i < 9; i++) {
            if (i > 0) p += (i % 3 == 0) ? 2 : 1;
            POS[i] = p;
            p += CELL;
        }
        BOARD = p + 2;
    }

    private static final int LINE = 0xFF3A3A3A;
    private static final Identifier GIVEN = tex("smooth_stone");
    private static final Identifier EDITABLE = tex("stone");
    private static final Identifier WINDOW_BG = tex("stone");
    private static final Identifier BUTTON = Identifier.withDefaultNamespace("widget/button");
    private static final Identifier BUTTON_HI = Identifier.withDefaultNamespace("widget/button_highlighted");

    private static Identifier tex(String name) {
        return Identifier.withDefaultNamespace("textures/block/" + name + ".png");
    }

    private static final String[][] TINY = {
            {"010", "110", "010", "010", "111"},
            {"111", "001", "111", "100", "111"},
            {"111", "001", "111", "001", "111"},
            {"101", "101", "111", "001", "001"},
            {"111", "100", "111", "001", "111"},
            {"111", "100", "111", "101", "111"},
            {"111", "001", "001", "001", "001"},
            {"111", "101", "111", "101", "111"},
            {"111", "101", "111", "001", "111"},
    };

    private static final String SAVE_FILE = "sudoku-save.txt";
    private static final String BEST_FILE = "sudoku-best.txt";
    private static final int[] best = loadBest();

    private static int[] loadBest() {
        int[] out = new int[Difficulty.values().length];
        String text = GameStore.loadText(BEST_FILE);
        if (text == null) return out;
        try {
            String[] lines = text.split("\n");
            for (int i = 0; i < out.length && i < lines.length; i++) out[i] = Math.max(0, Integer.parseInt(lines[i].trim()));
        } catch (RuntimeException ignored) {
        }
        return out;
    }

    private static void saveBest() {
        StringBuilder sb = new StringBuilder();
        for (int b : best) sb.append(b).append('\n');
        GameStore.saveText(BEST_FILE, sb.toString());
    }

    private Mode mode = Mode.MENU;
    private Difficulty difficulty = Difficulty.MEDIUM;
    private int[] puzzle = new int[81];
    private int[] solution = new int[81];
    private int[] entries = new int[81];
    private int[] notes = new int[81];
    private int selected = -1;
    private boolean noteMode;
    private long elapsedBase;
    private long resumedAt;
    private long lastSave;
    private boolean newBest;
    private int finalSeconds;

    private volatile Generated generated;
    private Difficulty generating;

    private boolean hasSave;
    private Difficulty saveDifficulty;
    private long saveElapsed;

    private final GameInput gate = new GameInput();
    private boolean wasMouse;
    private final boolean[] prevKey = new boolean[Keys.LAST + 1];

    private record Generated(int[] puzzle, int[] solution) {
    }

    public SudokuScreen() {
        super(Component.literal("Sudoku"));
        readSaveHeader();
    }

    private void readSaveHeader() {
        hasSave = false;
        String text = GameStore.loadText(SAVE_FILE);
        if (text == null) return;
        try {
            String[] lines = text.split("\n");
            String[] head = lines[0].trim().split(" ");
            saveDifficulty = Difficulty.values()[Integer.parseInt(head[0])];
            saveElapsed = Long.parseLong(head[1]);
            hasSave = lines.length >= 5 && lines[1].trim().length() == 81;
        } catch (RuntimeException e) {
            hasSave = false;
        }
    }

    private void saveGame() {
        if (mode != Mode.PLAY) return;
        long elapsed = elapsedMs();
        StringBuilder sb = new StringBuilder();
        sb.append(difficulty.ordinal()).append(' ').append(elapsed).append('\n');
        for (int v : puzzle) sb.append(v);
        sb.append('\n');
        for (int v : solution) sb.append(v);
        sb.append('\n');
        for (int v : entries) sb.append(v);
        sb.append('\n');
        for (int i = 0; i < 81; i++) {
            if (i > 0) sb.append(',');
            sb.append(Integer.toHexString(notes[i]));
        }
        sb.append('\n');
        GameStore.saveText(SAVE_FILE, sb.toString());
        lastSave = System.currentTimeMillis();
        hasSave = true;
        saveDifficulty = difficulty;
        saveElapsed = elapsed;
    }

    private boolean loadGame() {
        String text = GameStore.loadText(SAVE_FILE);
        if (text == null) return false;
        try {
            String[] lines = text.split("\n");
            String[] head = lines[0].trim().split(" ");
            Difficulty d = Difficulty.values()[Integer.parseInt(head[0])];
            long elapsed = Long.parseLong(head[1]);
            int[] pz = digits(lines[1].trim());
            int[] sol = digits(lines[2].trim());
            int[] en = digits(lines[3].trim());
            String[] nt = lines[4].trim().split(",");
            if (nt.length != 81) return false;
            int[] notesIn = new int[81];
            for (int i = 0; i < 81; i++) notesIn[i] = Integer.parseInt(nt[i], 16) & 0x1FF;
            difficulty = d;
            puzzle = pz;
            solution = sol;
            entries = en;
            notes = notesIn;
            elapsedBase = elapsed;
            resumedAt = System.currentTimeMillis();
            selected = -1;
            noteMode = false;
            mode = Mode.PLAY;
            lastSave = resumedAt;
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static int[] digits(String s) {
        if (s.length() != 81) throw new IllegalArgumentException("bad length");
        int[] out = new int[81];
        for (int i = 0; i < 81; i++) {
            out[i] = Character.digit(s.charAt(i), 10);
            if (out[i] < 0) throw new IllegalArgumentException("bad digit");
        }
        return out;
    }

    private long elapsedMs() {
        return mode == Mode.PLAY ? elapsedBase + (System.currentTimeMillis() - resumedAt) : elapsedBase;
    }

    private void startGenerating(Difficulty d) {
        generating = d;
        generated = null;
        mode = Mode.GENERATING;
        Thread t = new Thread(() -> {
            int[][] r = SudokuGenerator.make(d);
            generated = new Generated(r[0], r[1]);
        }, "parlor-sudoku-generator");
        t.setDaemon(true);
        t.start();
    }

    private void beginPlay(Generated g) {
        difficulty = generating;
        puzzle = g.puzzle();
        solution = g.solution();
        entries = new int[81];
        notes = new int[81];
        selected = -1;
        noteMode = false;
        elapsedBase = 0;
        resumedAt = System.currentTimeMillis();
        mode = Mode.PLAY;
        generated = null;
        saveGame();
    }

    private void toMenu() {
        if (mode == Mode.PLAY) {
            elapsedBase = elapsedMs();
            saveGame();
            mode = Mode.MENU;
            saveElapsed = elapsedBase;
        } else {
            mode = Mode.MENU;
        }
        readSaveHeader();
    }

    private int value(int i) {
        return puzzle[i] != 0 ? puzzle[i] : entries[i];
    }

    private boolean conflicts(int i) {
        int v = value(i);
        if (v == 0) return false;
        int r = i / 9;
        int c = i % 9;
        for (int j = 0; j < 81; j++) {
            if (j == i || value(j) != v) continue;
            if (j / 9 == r || j % 9 == c || (j / 9 / 3 == r / 3 && j % 9 / 3 == c / 3)) return true;
        }
        return false;
    }

    private void enter(int digit) {
        if (selected < 0 || puzzle[selected] != 0) return;
        if (noteMode) {
            if (entries[selected] != 0) return;
            notes[selected] ^= 1 << (digit - 1);
        } else {
            entries[selected] = entries[selected] == digit ? 0 : digit;
            notes[selected] = 0;
            if (entries[selected] != 0) {
                int r = selected / 9;
                int c = selected % 9;
                for (int j = 0; j < 81; j++) {
                    if (j / 9 == r || j % 9 == c || (j / 9 / 3 == r / 3 && j % 9 / 3 == c / 3)) notes[j] &= ~(1 << (digit - 1));
                }
            }
            GameSounds.play("minecraft:block.stone.place", 1.3f, 0.6f);
        }
        checkSolved();
        saveGame();
    }

    private void erase() {
        if (selected < 0 || puzzle[selected] != 0) return;
        entries[selected] = 0;
        notes[selected] = 0;
        saveGame();
    }

    private void checkSolved() {
        for (int i = 0; i < 81; i++) {
            if (value(i) != solution[i]) return;
        }
        elapsedBase = elapsedMs();
        mode = Mode.SOLVED;
        finalSeconds = Math.max(1, (int) (elapsedBase / 1000));
        int idx = difficulty.ordinal();
        newBest = best[idx] == 0 || finalSeconds < best[idx];
        if (newBest) {
            best[idx] = finalSeconds;
            saveBest();
        }
        GameStore.delete(SAVE_FILE);
        hasSave = false;
        GameSounds.play("minecraft:entity.player.levelup", 1f, 1f);
    }

    private static String time(long seconds) {
        return (seconds / 60) + ":" + String.format("%02d", seconds % 60);
    }

    private boolean pressed(int key) {
        boolean now = Keys.down(key);
        boolean edge = now && !prevKey[key];
        prevKey[key] = now;
        return edge;
    }

    private void pollKeys() {
        for (int d = 1; d <= 9; d++) {
            boolean a = pressed(Keys.NUM_0 + d);
            boolean b = pressed(Keys.KP_0 + d);
            if ((a || b) && mode == Mode.PLAY) enter(d);
        }
        boolean zero = pressed(Keys.NUM_0) | pressed(Keys.KP_0);
        boolean back = pressed(Keys.BACKSPACE) | pressed(Keys.DELETE);
        if ((zero || back) && mode == Mode.PLAY) erase();
        boolean n = pressed(Keys.N);
        if (n && mode == Mode.PLAY) noteMode = !noteMode;
        boolean m = pressed(Keys.M);
        if (m && mode == Mode.PLAY) toMenu();
        boolean up = pressed(Keys.UP);
        boolean down = pressed(Keys.DOWN);
        boolean left = pressed(Keys.LEFT);
        boolean right = pressed(Keys.RIGHT);
        if (mode == Mode.PLAY && (up || down || left || right)) {
            if (selected < 0) selected = 40;
            else {
                int r = selected / 9;
                int c = selected % 9;
                if (up) r = Math.max(0, r - 1);
                if (down) r = Math.min(8, r + 1);
                if (left) c = Math.max(0, c - 1);
                if (right) c = Math.min(8, c + 1);
                selected = r * 9 + c;
            }
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        GameCursor.frame();

        int ww = BOARD + 18;
        int wh = BOARD + 27;
        int wx = (this.width - ww) / 2;
        int wy = Math.max(24, (this.height - wh - 14) / 2);
        int left = wx + 9;
        int top = wy + 18;

        if (gate.shouldRestart(mode == Mode.SOLVED)) toMenu();
        pollKeys();
        boolean mouse = Gfx.leftDown();
        boolean click = mouse && !wasMouse;
        wasMouse = mouse;

        if (mode == Mode.GENERATING && generated != null) beginPlay(generated);
        if (mode == Mode.PLAY && System.currentTimeMillis() - lastSave > 5000) saveGame();

        String controls = switch (mode) {
            case MENU, GENERATING -> "Pick A Difficulty     Esc: Quit";
            default -> "Click A Tile + Press 1-9     N: Notes     Backspace: Erase     M: Menu     Esc: Quit";
        };
        graphics.text(this.font, controls, (this.width - this.font.width(controls)) / 2, 15, 0xFFFFFFFF, true);

        if (mode == Mode.MENU || mode == Mode.GENERATING) {
            drawMenu(graphics, left, top, mouseX, mouseY, click);
        } else {
            drawBoard(graphics, left, top, mouseX, mouseY, click);
        }

        WormScreen.frame(graphics, wx, wy, ww, wh);
        graphics.text(this.font, "Sudoku", wx + 8, wy + 6, 0xFF404040, false);

        String info;
        if (mode == Mode.MENU || mode == Mode.GENERATING) {
            info = "Best:  Medium " + bestText(0) + "   Hard " + bestText(1) + "   Extreme " + bestText(2);
        } else {
            info = "Time: " + time(elapsedMs() / 1000) + "   " + difficulty.label + "   Best: " + bestText(difficulty.ordinal())
                    + (noteMode ? "   Notes: ON" : "");
        }
        graphics.text(this.font, info, (this.width - this.font.width(info)) / 2, wy + wh + 3, 0xFFFFFFFF, true);

        if (mode == Mode.SOLVED) {
            WormScreen.banner(graphics, this.font, left + BOARD / 2, top + BOARD / 2,
                    (newBest ? "New best!  " : "Solved!  ") + time(finalSeconds), 0xFF55FF55);
        }
    }

    private String bestText(int idx) {
        return best[idx] == 0 ? "-" : time(best[idx]);
    }

    private void drawMenu(GuiGraphicsExtractor g, int left, int top, int mouseX, int mouseY, boolean click) {
        for (int ty = 0; ty < BOARD; ty += 16) {
            for (int tx = 0; tx < BOARD; tx += 16) {
                g.blit(RenderPipelines.GUI_TEXTURED, WINDOW_BG, left + tx, top + ty, 0f, 0f,
                        Math.min(16, BOARD - tx), Math.min(16, BOARD - ty), 16, 16);
            }
        }

        String head = mode == Mode.GENERATING ? "Making a " + generating.label + " puzzle..." : "Select A Difficulty";
        g.text(this.font, head, left + (BOARD - this.font.width(head)) / 2, top + 10, 0xFFFFFFFF, true);
        if (mode == Mode.GENERATING) return;

        int bw = 130;
        int bx = left + (BOARD - bw) / 2;
        int by = top + 28;
        for (Difficulty d : Difficulty.values()) {
            String label = d.label + "   (Best " + bestText(d.ordinal()) + ")";
            if (button(g, bx, by, bw, 20, label, mouseX, mouseY) && click) {
                startGenerating(d);
                return;
            }
            by += 26;
        }
        if (hasSave) {
            by += 6;
            String label = "Continue: " + saveDifficulty.label + " " + time(saveElapsed / 1000);
            if (button(g, bx, by, bw, 20, label, mouseX, mouseY) && click) {
                if (!loadGame()) hasSave = false;
            }
        }
    }

    private boolean button(GuiGraphicsExtractor g, int x, int y, int w, int h, String label, int mouseX, int mouseY) {
        boolean hover = Gfx.in(mouseX, mouseY, x, y, w, h);
        GameCursor.hand(hover);
        g.blitSprite(RenderPipelines.GUI_TEXTURED, hover ? BUTTON_HI : BUTTON, x, y, w, h);
        g.text(this.font, label, x + (w - this.font.width(label)) / 2, y + (h - 8) / 2, hover ? 0xFFFFFFA0 : 0xFFFFFFFF, true);
        return hover;
    }

    private void drawBoard(GuiGraphicsExtractor g, int left, int top, int mouseX, int mouseY, boolean click) {
        g.fill(left, top, left + BOARD, top + BOARD, LINE);
        GameCursor.hand(mode == Mode.PLAY && Gfx.in(mouseX, mouseY, left, top, BOARD, BOARD));

        if (click && mode == Mode.PLAY) {
            for (int r = 0; r < 9; r++) {
                for (int c = 0; c < 9; c++) {
                    if (Gfx.in(mouseX, mouseY, left + POS[c], top + POS[r], CELL, CELL)) selected = r * 9 + c;
                }
            }
        }
        int selValue = selected >= 0 ? value(selected) : 0;
        int selRow = selected >= 0 ? selected / 9 : -1;
        int selCol = selected >= 0 ? selected % 9 : -1;

        for (int r = 0; r < 9; r++) {
            for (int c = 0; c < 9; c++) {
                int i = r * 9 + c;
                int tx = left + POS[c];
                int ty = top + POS[r];
                boolean given = puzzle[i] != 0;
                WormScreen.cell(g, given ? GIVEN : EDITABLE, tx, ty);

                if (selected >= 0) {
                    boolean sees = r == selRow || c == selCol || (r / 3 == selRow / 3 && c / 3 == selCol / 3);
                    if (sees) g.fill(tx, ty, tx + CELL, ty + CELL, 0x30FFE066);
                    if (selValue != 0 && value(i) == selValue) g.fill(tx, ty, tx + CELL, ty + CELL, 0x55FFE066);
                    if (i == selected) g.fill(tx, ty, tx + CELL, ty + CELL, 0x70FFD040);
                }

                int v = value(i);
                if (v != 0) {
                    String s = Integer.toString(v);
                    int color = given ? 0xFF1C1C1C : (conflicts(i) ? 0xFFD01818 : 0xFF1A3CCF);
                    g.text(this.font, s, tx + (CELL - this.font.width(s)) / 2, ty + 4, color, false);
                } else if (notes[i] != 0) {
                    for (int d = 1; d <= 9; d++) {
                        if ((notes[i] & (1 << (d - 1))) != 0) tinyDigit(g, d, tx + 1 + ((d - 1) % 3) * 5, ty + 1 + ((d - 1) / 3) * 5);
                    }
                }
            }
        }
    }

    private static void tinyDigit(GuiGraphicsExtractor g, int digit, int x, int y) {
        String[] rows = TINY[digit - 1];
        for (int r = 0; r < 5; r++) {
            for (int c = 0; c < 3; c++) {
                if (rows[r].charAt(c) == '1') g.fill(x + c, y + r, x + c + 1, y + r + 1, 0xFF404040);
            }
        }
    }

    static final class SudokuGenerator {
        private SudokuGenerator() {
        }

        static int[][] make(Difficulty d) {
            Random rnd = new Random();
            long budget = d == Difficulty.MEDIUM ? 700 : d == Difficulty.HARD ? 1500 : 3500;
            long deadline = System.currentTimeMillis() + budget;
            int[] bestPuzzle = null;
            int[] bestSolution = null;
            int bestScore = Integer.MIN_VALUE;
            int target = d.clues;
            do {
                int[] solution = fullGrid(rnd);
                int[] puzzle = solution.clone();
                int[] order = new int[81];
                for (int i = 0; i < 81; i++) order[i] = i;
                for (int i = 80; i > 0; i--) {
                    int j = rnd.nextInt(i + 1);
                    int t = order[i];
                    order[i] = order[j];
                    order[j] = t;
                }
                int clues = 81;
                for (int pos : order) {
                    if (clues <= target) break;
                    int v = puzzle[pos];
                    puzzle[pos] = 0;
                    if (countSolutions(puzzle, 2) != 1) puzzle[pos] = v;
                    else clues--;
                }
                boolean singles = solvableBySingles(puzzle);
                boolean rule = d == Difficulty.MEDIUM ? singles : d == Difficulty.HARD ? true : !singles;
                int score = (rule ? 1000 : 0) - Math.abs(clues - target) * (d == Difficulty.MEDIUM ? 1 : 0)
                        - (d == Difficulty.MEDIUM ? 0 : clues);
                if (score > bestScore) {
                    bestScore = score;
                    bestPuzzle = puzzle;
                    bestSolution = solution;
                }
                if (rule && clues <= target + (d == Difficulty.EXTREME ? 2 : 0)) {
                    bestPuzzle = puzzle;
                    bestSolution = solution;
                    break;
                }
            } while (System.currentTimeMillis() < deadline);
            return new int[][]{bestPuzzle, bestSolution};
        }

        private static int[] fullGrid(Random rnd) {
            int[] g = new int[81];
            int[] row = new int[9];
            int[] col = new int[9];
            int[] box = new int[9];
            fill(g, row, col, box, rnd);
            return g;
        }

        private static boolean fill(int[] g, int[] row, int[] col, int[] box, Random rnd) {
            int best = -1;
            int bestCount = 10;
            int bestMask = 0;
            for (int i = 0; i < 81; i++) {
                if (g[i] != 0) continue;
                int r = i / 9;
                int c = i % 9;
                int cand = ~(row[r] | col[c] | box[r / 3 * 3 + c / 3]) & 0x1FF;
                int n = Integer.bitCount(cand);
                if (n == 0) return false;
                if (n < bestCount) {
                    best = i;
                    bestCount = n;
                    bestMask = cand;
                }
            }
            if (best < 0) return true;
            int r = best / 9;
            int c = best % 9;
            int b = r / 3 * 3 + c / 3;
            int[] digits = new int[9];
            int n = 0;
            for (int d = 0; d < 9; d++) if ((bestMask >> d & 1) != 0) digits[n++] = d;
            for (int i = n - 1; i > 0; i--) {
                int j = rnd.nextInt(i + 1);
                int t = digits[i];
                digits[i] = digits[j];
                digits[j] = t;
            }
            for (int k = 0; k < n; k++) {
                int d = digits[k];
                g[best] = d + 1;
                row[r] |= 1 << d;
                col[c] |= 1 << d;
                box[b] |= 1 << d;
                if (fill(g, row, col, box, rnd)) return true;
                g[best] = 0;
                row[r] &= ~(1 << d);
                col[c] &= ~(1 << d);
                box[b] &= ~(1 << d);
            }
            return false;
        }

        static int countSolutions(int[] puzzle, int limit) {
            int[] g = puzzle.clone();
            int[] row = new int[9];
            int[] col = new int[9];
            int[] box = new int[9];
            for (int i = 0; i < 81; i++) {
                if (g[i] == 0) continue;
                int bit = 1 << (g[i] - 1);
                row[i / 9] |= bit;
                col[i % 9] |= bit;
                box[i / 9 / 3 * 3 + i % 9 / 3] |= bit;
            }
            return count(g, row, col, box, limit);
        }

        private static int count(int[] g, int[] row, int[] col, int[] box, int limit) {
            int best = -1;
            int bestCount = 10;
            int bestMask = 0;
            for (int i = 0; i < 81; i++) {
                if (g[i] != 0) continue;
                int r = i / 9;
                int c = i % 9;
                int cand = ~(row[r] | col[c] | box[r / 3 * 3 + c / 3]) & 0x1FF;
                int n = Integer.bitCount(cand);
                if (n == 0) return 0;
                if (n < bestCount) {
                    best = i;
                    bestCount = n;
                    bestMask = cand;
                    if (n == 1) break;
                }
            }
            if (best < 0) return 1;
            int r = best / 9;
            int c = best % 9;
            int b = r / 3 * 3 + c / 3;
            int total = 0;
            for (int d = 0; d < 9; d++) {
                if ((bestMask >> d & 1) == 0) continue;
                g[best] = d + 1;
                row[r] |= 1 << d;
                col[c] |= 1 << d;
                box[b] |= 1 << d;
                total += count(g, row, col, box, limit - total);
                g[best] = 0;
                row[r] &= ~(1 << d);
                col[c] &= ~(1 << d);
                box[b] &= ~(1 << d);
                if (total >= limit) return total;
            }
            return total;
        }

        static boolean solvableBySingles(int[] puzzle) {
            int[] g = puzzle.clone();
            boolean progress = true;
            while (progress) {
                progress = false;
                int[] cand = new int[81];
                for (int i = 0; i < 81; i++) {
                    if (g[i] != 0) continue;
                    int used = 0;
                    int r = i / 9;
                    int c = i % 9;
                    for (int j = 0; j < 81; j++) {
                        if (g[j] == 0) continue;
                        if (j / 9 == r || j % 9 == c || (j / 9 / 3 == r / 3 && j % 9 / 3 == c / 3)) used |= 1 << (g[j] - 1);
                    }
                    cand[i] = ~used & 0x1FF;
                    if (cand[i] == 0) return false;
                    if (Integer.bitCount(cand[i]) == 1) {
                        g[i] = Integer.numberOfTrailingZeros(cand[i]) + 1;
                        progress = true;
                    }
                }
                if (progress) continue;
                for (int unit = 0; unit < 27 && !progress; unit++) {
                    for (int d = 0; d < 9 && !progress; d++) {
                        int spot = -1;
                        int found = 0;
                        for (int k = 0; k < 9; k++) {
                            int i = unitCell(unit, k);
                            if (g[i] == 0 && (cand[i] >> d & 1) != 0) {
                                found++;
                                spot = i;
                            }
                        }
                        if (found == 1) {
                            g[spot] = d + 1;
                            progress = true;
                        }
                    }
                }
            }
            for (int v : g) if (v == 0) return false;
            return true;
        }

        private static int unitCell(int unit, int k) {
            if (unit < 9) return unit * 9 + k;
            if (unit < 18) return k * 9 + (unit - 9);
            int b = unit - 18;
            return (b / 3 * 3 + k / 3) * 9 + (b % 3 * 3 + k % 3);
        }
    }
}
