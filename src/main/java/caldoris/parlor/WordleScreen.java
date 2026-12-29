package caldoris.parlor;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

public class WordleScreen extends Screen {
    private static final int ROWS = 6;
    private static final int COLS = 5;
    private static final int P = WormScreen.PITCH;

    private static final int INNER_W = 11 * P + 1;
    private static final int BOARD_H = ROWS * P + 1;
    private static final int KEYS_H = 3 * P + 1;
    private static final int PAD = 5;
    private static final int INNER_H = PAD + BOARD_H + 8 + KEYS_H + PAD;

    private static final long HOUR_MS = 3_600_000L;
    private static final String SAVE_FILE = "wordle-save.txt";
    private static final String STATS_FILE = "wordle-stats.txt";

    private static final Identifier STONE = block("stone");
    private static final Identifier GRAY = block("gray_concrete");
    private static final Identifier YELLOW = block("yellow_concrete");
    private static final Identifier GREEN = block("green_concrete");

    private static final int BG = 0xFF2A2A2A;

    private static final String[] KEY_ROWS = {"QWERTYUIOP", "ASDFGHJKL", "ZXCVBNM"};

    private static Identifier block(String name) {
        return Identifier.withDefaultNamespace("textures/block/" + name + ".png");
    }

    private static List<String> answers;
    private static Set<String> valid;

    private static void loadWords() {
        if (answers != null) return;
        List<String> a = readList("/assets/parlor/wordle/answers.txt");
        List<String> v = readList("/assets/parlor/wordle/valid.txt");
        if (a.isEmpty()) a.add("crane");
        Collections.shuffle(a, new Random(2602L));
        Set<String> vs = new HashSet<>(v);
        vs.addAll(a);
        valid = vs;
        answers = a;
    }

    private static List<String> readList(String path) {
        List<String> out = new ArrayList<>();
        try (InputStream in = WordleScreen.class.getResourceAsStream(path)) {
            if (in == null) return out;
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim().toLowerCase();
                if (line.length() == 5) out.add(line);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static long currentHour() {
        return System.currentTimeMillis() / HOUR_MS;
    }

    private static String wordFor(long hour) {
        loadWords();
        return answers.get((int) Math.floorMod(hour, (long) answers.size()));
    }

    private long hour;
    private String word;
    private final List<String> guesses = new ArrayList<>();
    private final StringBuilder cur = new StringBuilder();
    private boolean won;
    private boolean lost;

    private long revealStart = -1;
    private String toast;
    private long toastUntil;

    private final boolean[] prevKey = new boolean[Keys.LAST + 1];
    private boolean prevClick;
    private boolean inited;

    private int played;
    private int wins;
    private int streak;
    private int bestStreak;

    public WordleScreen() {
        super(Component.literal("Wordle"));
        loadStats();
        startHour(currentHour());
    }

    private void startHour(long h) {
        hour = h;
        word = wordFor(h);
        guesses.clear();
        cur.setLength(0);
        won = false;
        lost = false;
        revealStart = -1;
        String saved = GameStore.loadText(SAVE_FILE);
        if (saved != null) {
            String[] lines = saved.split("\\R");
            try {
                if (lines.length >= 1 && Long.parseLong(lines[0].trim()) == h) {
                    if (lines.length >= 2) {
                        for (String g : lines[1].trim().split("\\s+")) {
                            if (g.length() == 5 && g.chars().allMatch(Character::isLetter)) guesses.add(g.toLowerCase());
                        }
                    }
                }
            } catch (NumberFormatException ignored) {
            }
        }
        for (String g : guesses) {
            if (g.equals(word)) won = true;
        }
        if (!won && guesses.size() >= ROWS) lost = true;
    }

    private void save() {
        GameStore.saveText(SAVE_FILE, hour + "\n" + String.join(" ", guesses) + "\n");
    }

    private void loadStats() {
        String t = GameStore.loadText(STATS_FILE);
        if (t == null) return;
        try {
            String[] p = t.trim().split("\\s+");
            played = Integer.parseInt(p[0]);
            wins = Integer.parseInt(p[1]);
            streak = Integer.parseInt(p[2]);
            bestStreak = Integer.parseInt(p[3]);
        } catch (Exception e) {
            played = wins = streak = bestStreak = 0;
        }
    }

    private void saveStats() {
        GameStore.saveText(STATS_FILE, played + " " + wins + " " + streak + " " + bestStreak + "\n");
    }

    private boolean finished() {
        return won || lost;
    }

    private boolean revealing(long nowMs) {
        return revealStart >= 0 && nowMs - revealStart < (COLS - 1) * 180L + 260L;
    }

    private static int[] score(String guess, String answer) {
        int[] res = new int[COLS];
        int[] left = new int[26];
        for (int i = 0; i < COLS; i++) {
            if (guess.charAt(i) == answer.charAt(i)) {
                res[i] = 2;
            } else {
                left[answer.charAt(i) - 'a']++;
            }
        }
        for (int i = 0; i < COLS; i++) {
            if (res[i] == 2) continue;
            int idx = guess.charAt(i) - 'a';
            if (idx >= 0 && idx < 26 && left[idx] > 0) {
                res[i] = 1;
                left[idx]--;
            }
        }
        return res;
    }

    private void typeLetter(char c) {
        if (finished() || cur.length() >= COLS) return;
        cur.append(Character.toLowerCase(c));
        GameSounds.play("minecraft:block.stone.button.click_on", 1.7f, 0.3f);
    }

    private void backspace() {
        if (finished() || cur.length() == 0) return;
        cur.setLength(cur.length() - 1);
    }

    private void submit(long nowMs) {
        if (finished() || revealing(nowMs)) return;
        if (cur.length() < COLS) {
            toast("Not enough letters", nowMs);
            return;
        }
        String g = cur.toString();
        if (!valid.contains(g)) {
            toast("Not in word list", nowMs);
            return;
        }
        guesses.add(g);
        cur.setLength(0);
        revealStart = nowMs;
        if (g.equals(word)) {
            won = true;
        } else if (guesses.size() >= ROWS) {
            lost = true;
        }
        save();
        GameSounds.play("minecraft:block.wool.place", 1.2f, 0.6f);
        if (finished()) {
            played++;
            if (won) {
                wins++;
                streak++;
                bestStreak = Math.max(bestStreak, streak);
            } else {
                streak = 0;
            }
            saveStats();
        }
    }

    private void toast(String s, long nowMs) {
        toast = s;
        toastUntil = nowMs + 1500;
    }

    private void pollInput(long nowMs, double mouseX, double mouseY, int keysX, int keysY) {
        if (!inited) {
            inited = true;
            for (int k = Keys.SPACE; k <= Keys.LAST; k++) {
                prevKey[k] = Keys.down(k);
            }
            prevClick = Keys.mouseDown(Keys.MOUSE_LEFT);
            return;
        }
        for (int k = Keys.A; k <= Keys.Z; k++) {
            boolean down = Keys.down(k);
            if (down && !prevKey[k]) typeLetter((char) ('a' + (k - Keys.A)));
            prevKey[k] = down;
        }
        int[] special = {Keys.BACKSPACE, Keys.DELETE, Keys.ENTER, Keys.KP_ENTER};
        for (int k : special) {
            boolean down = Keys.down(k);
            if (down && !prevKey[k]) {
                if (k == Keys.BACKSPACE || k == Keys.DELETE) backspace();
                else submit(nowMs);
            }
            prevKey[k] = down;
        }
        boolean click = Keys.mouseDown(Keys.MOUSE_LEFT);
        hoverKeyboard(mouseX, mouseY, keysX, keysY);
        if (click && !prevClick) clickKeyboard(nowMs, mouseX, mouseY, keysX, keysY);
        prevClick = click;
    }

    private static int rowStart(int row) {
        int tiles = row == 2 ? 11 : KEY_ROWS[row].length();
        return (INNER_W - (tiles * P + 1)) / 2;
    }

    private void hoverKeyboard(double mx, double my, int keysX, int keysY) {
        for (int row = 0; row < 3; row++) {
            int x = keysX + rowStart(row) + 1;
            int y = keysY + row * P + 1;
            int tiles = KEY_ROWS[row].length();
            int w = tiles * P + (row == 2 ? 4 * P : 0);
            if (inside(mx, my, x, y, w, 16)) {
                GameCursor.hand(true);
                return;
            }
        }
    }

    private void clickKeyboard(long nowMs, double mx, double my, int keysX, int keysY) {
        for (int row = 0; row < 3; row++) {
            int x = keysX + rowStart(row) + 1;
            int y = keysY + row * P + 1;
            if (row == 2) {
                if (inside(mx, my, x, y, 2 * P - 1, 16)) {
                    submit(nowMs);
                    return;
                }
                x += 2 * P;
            }
            String letters = KEY_ROWS[row];
            for (int i = 0; i < letters.length(); i++) {
                if (inside(mx, my, x + i * P, y, 16, 16)) {
                    typeLetter(letters.charAt(i));
                    return;
                }
            }
            if (row == 2 && inside(mx, my, x + letters.length() * P, y, 2 * P - 1, 16)) {
                backspace();
                return;
            }
        }
    }

    private static boolean inside(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        super.extractRenderState(g, mouseX, mouseY, delta);
        GameCursor.frame();
        loadWords();

        long nowMs = System.currentTimeMillis();
        if (nowMs / HOUR_MS != hour) startHour(nowMs / HOUR_MS);

        int ww = INNER_W + 18;
        int wh = INNER_H + 27;
        int wx = (this.width - ww) / 2;
        int wy = Math.max(24, (this.height - wh - 14) / 2);
        int left = wx + 9;
        int top = wy + 18;
        int boardX = left + (INNER_W - (COLS * P + 1)) / 2;
        int boardY = top + PAD;
        int keysX = left;
        int keysY = boardY + BOARD_H + 8;

        pollInput(nowMs, mouseX, mouseY, keysX, keysY);

        String controls = "Type: Letters     Enter: Submit     Backspace: Delete     Esc: Quit";
        g.text(this.font, controls, (this.width - this.font.width(controls)) / 2, 15, 0xFFFFFFFF, true);

        g.fill(left, top, left + INNER_W, top + INNER_H, BG);

        boolean reveal = revealing(nowMs);
        int shown = guesses.size();
        long since = nowMs - revealStart;

        g.fill(boardX, boardY, boardX + COLS * P + 1, boardY + BOARD_H, WormScreen.LINE);
        for (int r = 0; r < ROWS; r++) {
            int[] res = r < guesses.size() ? score(guesses.get(r), word) : null;
            for (int c = 0; c < COLS; c++) {
                int x = boardX + 1 + c * P;
                int y = boardY + 1 + r * P;
                char ch = ' ';
                Identifier tex = STONE;
                boolean coloured = false;
                if (r < guesses.size()) {
                    ch = Character.toUpperCase(guesses.get(r).charAt(c));
                    boolean flipped = !(reveal && r == guesses.size() - 1) || since >= c * 180L;
                    if (flipped) {
                        tex = res[c] == 2 ? GREEN : res[c] == 1 ? YELLOW : GRAY;
                        coloured = true;
                    }
                } else if (r == guesses.size() && c < cur.length() && !finished()) {
                    ch = Character.toUpperCase(cur.charAt(c));
                }
                WormScreen.cell(g, tex, x, y);
                if (coloured) WormScreen.blockOutline(g, x, y);
                if (tex == GREEN) lighten(g, x, y);
                if (ch != ' ') drawLetter(g, ch, x, y, 16);
            }
        }

        int[] best = new int[26];
        for (int i = 0; i < guesses.size(); i++) {
            if (reveal && i == guesses.size() - 1) continue;
            int[] res = score(guesses.get(i), word);
            for (int c = 0; c < COLS; c++) {
                int idx = guesses.get(i).charAt(c) - 'a';
                int v = res[c] + 1;
                if (idx >= 0 && idx < 26 && v > best[idx]) best[idx] = v;
            }
        }
        for (int row = 0; row < 3; row++) {
            String letters = KEY_ROWS[row];
            int tiles = row == 2 ? 11 : letters.length();
            int rx = keysX + rowStart(row);
            int ry = keysY + row * P;
            g.fill(rx, ry, rx + tiles * P + 1, ry + P + 1, WormScreen.LINE);
            int x = rx + 1;
            int y = ry + 1;
            if (row == 2) {
                WormScreen.cell(g, STONE, x, y);
                WormScreen.cell(g, STONE, x + P, y);
                g.fill(x + 16, y, x + P, y + 16, WormScreen.LINE);
                String t = "Enter";
                g.text(this.font, t, x + (2 * P - 1 - this.font.width(t)) / 2, y + 4, 0xFFFFFFFF, true);
                x += 2 * P;
            }
            for (int i = 0; i < letters.length(); i++) {
                int st = best[letters.charAt(i) - 'A'];
                Identifier tex = st == 3 ? GREEN : st == 2 ? YELLOW : st == 1 ? GRAY : STONE;
                WormScreen.cell(g, tex, x + i * P, y);
                if (st > 0) WormScreen.blockOutline(g, x + i * P, y);
                if (st == 3) lighten(g, x + i * P, y);
                drawLetter(g, letters.charAt(i), x + i * P, y, 16);
            }
            if (row == 2) {
                x += letters.length() * P;
                WormScreen.cell(g, STONE, x, y);
                WormScreen.cell(g, STONE, x + P, y);
                g.fill(x + 16, y, x + P, y + 16, WormScreen.LINE);
                String t = "Back";
                g.text(this.font, t, x + (2 * P - 1 - this.font.width(t)) / 2, y + 4, 0xFFFFFFFF, true);
            }
        }

        WormScreen.frame(g, wx, wy, ww, wh);
        g.text(this.font, "Wordle", wx + 8, wy + 6, 0xFF404040, false);

        if (toast != null && nowMs < toastUntil) {
            int cx = left + INNER_W / 2;
            int w = this.font.width(toast);
            g.fill(cx - w / 2 - 6, boardY + 4, cx + w / 2 + 6, boardY + 20, 0xE0000000);
            g.text(this.font, toast, cx - w / 2, boardY + 8, 0xFFFFFFFF, true);
        }

        String line1;
        if (won) {
            line1 = "Solved in " + guesses.size() + "/" + ROWS + "!   Next word in " + countdown(nowMs);
        } else if (lost) {
            line1 = "The word was " + word.toUpperCase() + "   Next word in " + countdown(nowMs);
        } else {
            line1 = "Guess " + (guesses.size() + 1) + "/" + ROWS + "   New word in " + countdown(nowMs);
        }
        g.text(this.font, line1, (this.width - this.font.width(line1)) / 2, wy + wh + 3, won ? 0xFF55FF55 : lost ? 0xFFFF5555 : 0xFFFFFFFF, true);
        String line2 = "Played: " + played + "   Won: " + wins + "   Streak: " + streak + "   Best Streak: " + bestStreak;
        g.text(this.font, line2, (this.width - this.font.width(line2)) / 2, wy + wh + 14, 0xFFAAAAAA, true);
    }

    private static void lighten(GuiGraphicsExtractor g, int x, int y) {
        g.fill(x, y, x + 16, y + 16, 0x30FFFFFF);
    }

    private void drawLetter(GuiGraphicsExtractor g, char ch, int x, int y, int size) {
        String s = String.valueOf(ch);
        g.text(this.font, s, x + (size - this.font.width(s)) / 2 + 0, y + (size - 8) / 2, 0xFFFFFFFF, true);
    }

    private static String countdown(long nowMs) {
        long left = HOUR_MS - (nowMs % HOUR_MS);
        long m = left / 60_000;
        long s = (left / 1000) % 60;
        return String.format("%d:%02d", m, s);
    }
}
