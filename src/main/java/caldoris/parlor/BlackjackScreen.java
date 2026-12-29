package caldoris.parlor;

import com.google.gson.JsonObject;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

public class BlackjackScreen extends Screen {
    private enum Phase { LOADING, BET, PLAY, DEALER, RESULT }

    private static final int INNER_W = 264;
    private static final int INNER_H = 142;
    private static final int CW = 22;
    private static final int CH = 32;
    private static final int MIN_BET = 10;
    private static final int[] CHIP_VALUES = {10, 25, 100, 500};
    private static final int[] CHIP_COLORS = {0xFF2B5BD7, 0xFF5FD27E, 0xFF2A2A2A, 0xFF7B3FA0};
    private static final String SUITS = "SHDC";
    private static final Identifier STONE = Identifier.withDefaultNamespace("textures/block/stone.png");
    private static final Identifier BUTTON = Identifier.withDefaultNamespace("widget/button");
    private static final Identifier BUTTON_HI = Identifier.withDefaultNamespace("widget/button_highlighted");
    private static final Identifier BUTTON_OFF = Identifier.withDefaultNamespace("widget/button_disabled");

    private Phase phase = Phase.LOADING;
    private String player = "";
    private String dealer = "";
    private String dealerTarget = "";
    private int bet;
    private int lastBet = 50;
    private boolean doubled;
    private long dealerAt;
    private String resultText = "";
    private int resultColor = 0xFFFFFFFF;
    private String notice = "";
    private String error = "";
    private long errorAt;

    private int chips;
    private int peak;
    private int wins;
    private int losses;
    private int pushes;

    private boolean busy = true;
    private volatile JsonObject incoming;
    private volatile String incomingError;
    private JsonObject pending;
    private boolean sawNoBank;

    private final boolean[] prevKey = new boolean[Keys.LAST + 1];
    private boolean prevClick;
    private boolean prevRight;
    private boolean inited;
    private int atTable;
    private long refillAt;
    private long lastPoke;

    public BlackjackScreen() {
        super(Component.literal("Blackjack"));
        if (!BankClient.available()) {
            sawNoBank = true;
            busy = false;
            return;
        }
        send("state", 0);
    }

    private void send(String action, int amount) {
        busy = true;
        BankClient.call(action, amount).thenAccept(r -> incoming = r).exceptionally(t -> {
            Throwable root = t;
            while (root.getCause() != null) root = root.getCause();
            incomingError = String.valueOf(root.getMessage());
            return null;
        });
    }

    private static int num(JsonObject o, String key, int def) {
        try {
            return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsInt() : def;
        } catch (RuntimeException e) {
            return def;
        }
    }

    private static String str(JsonObject o, String key) {
        return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : "";
    }

    private void applyResponse(JsonObject r) {
        busy = false;
        player = str(r, "player");
        bet = num(r, "bet", 0);
        lastBet = Math.max(MIN_BET, num(r, "lastBet", 50));
        doubled = r.has("doubled") && r.get("doubled").getAsBoolean();
        if (r.has("refilled") && r.get("refilled").getAsBoolean()) notice = "Your wait is over - here's a fresh stack.";
        atTable = num(r, "atTable", 0);
        int refillIn = num(r, "refillIn", 0);
        refillAt = refillIn > 0 ? System.currentTimeMillis() + refillIn : 0;
        String ph = str(r, "phase");
        String finalDealer = str(r, "dealer");
        boolean hasResult = r.has("result") && !r.get("result").isJsonNull();
        if ("play".equals(ph)) {
            dealer = finalDealer;
            chips = num(r, "chips", chips);
            peak = num(r, "peak", peak);
            phase = Phase.PLAY;
            notice = "";
            GameSounds.play("minecraft:item.book.page_turn", 1.1f, 0.9f);
        } else if (hasResult) {
            pending = r;
            if (finalDealer.length() > 4) {
                dealer = finalDealer.substring(0, 4);
                dealerTarget = finalDealer;
                phase = Phase.DEALER;
                dealerAt = System.currentTimeMillis() + 700;
            } else {
                dealer = finalDealer;
                showResult();
            }
        } else {
            dealer = finalDealer;
            chips = num(r, "chips", chips);
            peak = num(r, "peak", peak);
            wins = num(r, "wins", wins);
            losses = num(r, "losses", losses);
            pushes = num(r, "pushes", pushes);
            phase = Phase.BET;
            bet = Math.min(lastBet, chips);
            dealerTarget = "";
        }
    }

    private void showResult() {
        JsonObject r = pending;
        pending = null;
        dealerTarget = "";
        if (r == null) return;
        chips = num(r, "chips", chips);
        peak = num(r, "peak", peak);
        wins = num(r, "wins", wins);
        losses = num(r, "losses", losses);
        pushes = num(r, "pushes", pushes);
        JsonObject res = r.getAsJsonObject("result");
        int delta = num(res, "delta", 0);
        String text = str(res, "text");
        String kind = str(res, "kind");
        if ("win".equals(kind)) {
            resultColor = 0xFF55FF55;
            text += " - you win " + delta;
            GameSounds.play("minecraft:entity.player.levelup", 1f, 1f);
        } else if ("lose".equals(kind)) {
            resultColor = 0xFFFF5555;
            text += " - you lose " + (-delta);
            GameSounds.play("minecraft:entity.villager.no", 1f, 0.8f);
        } else {
            resultColor = 0xFFFFFF55;
            text += " - bet returned";
            GameSounds.play("minecraft:block.note_block.bass", 0.8f, 0.8f);
        }
        resultText = text;
        phase = Phase.RESULT;
    }

    private String waitText(long now) {
        long secs = Math.max(0, (refillAt - now + 999) / 1000);
        return String.format("%d:%02d", secs / 60, secs % 60);
    }

    private void tickDealer(long now) {
        if (phase != Phase.DEALER || now < dealerAt) return;
        if (dealer.length() < dealerTarget.length()) {
            dealer = dealerTarget.substring(0, dealer.length() + 2);
            dealerAt = now + 700;
            GameSounds.play("minecraft:item.book.page_turn", 1.2f, 0.8f);
        } else {
            showResult();
        }
    }

    private static int total(String h) {
        int s = 0;
        int aces = 0;
        for (int i = 0; i + 1 < h.length(); i += 2) {
            char r = h.charAt(i);
            if (r == '?') continue;
            if (r == 'A') {
                aces++;
                s += 11;
            } else if ("TJQK".indexOf(r) >= 0) {
                s += 10;
            } else {
                s += r - '0';
            }
        }
        while (s > 21 && aces > 0) {
            s -= 10;
            aces--;
        }
        return s;
    }

    private static final String[][] SUIT_ART = {
        {"...#...", "..###..", ".#####.", "#######", "#######", "...#...", "..###.."},
        {".##.##.", "#######", "#######", "#######", ".#####.", "..###..", "...#..."},
        {"...#...", "..###..", ".#####.", "#######", ".#####.", "..###..", "...#..."},
        {"..###..", "..###..", "#######", "#######", "##.#.##", "...#...", "..###.."},
    };

    private void suit(GuiGraphicsExtractor g, int x, int y, char s, int color, int sc) {
        String[] art = SUIT_ART[Math.max(0, SUITS.indexOf(s))];
        for (int r = 0; r < 7; r++) {
            for (int c = 0; c < 7; c++) {
                if (art[r].charAt(c) == '#') g.fill(x + c * sc, y + r * sc, x + (c + 1) * sc, y + (r + 1) * sc, color);
            }
        }
    }

    private void card(GuiGraphicsExtractor g, int x, int y, String c) {
        g.fill(x - 1, y - 1, x + CW + 1, y + CH + 1, 0xFF111111);
        if (c == null) {
            g.fill(x, y, x + CW, y + CH, 0xFF2B3F9E);
            g.fill(x + 2, y + 2, x + CW - 2, y + CH - 2, 0xFF6E86E8);
            g.fill(x + 3, y + 3, x + CW - 3, y + CH - 3, 0xFF2B3F9E);
            g.fill(x + 6, y + 10, x + CW - 6, y + CH - 10, 0xFF6E86E8);
            return;
        }
        g.fill(x, y, x + CW, y + CH, 0xFFF5F2E8);
        char r = c.charAt(0);
        char su = c.charAt(1);
        int col = su == 'H' || su == 'D' ? 0xFFC62828 : 0xFF1A1A1A;
        g.text(this.font, r == 'T' ? "10" : String.valueOf(r), x + 2, y + 2, col, false);
        suit(g, x + (CW - 14) / 2, y + 15, su, col, 2);
    }

    private static void disc(GuiGraphicsExtractor g, double cx, double cy, double r, int color) {
        for (int y = (int) Math.floor(cy - r); y < (int) Math.ceil(cy + r); y++) {
            double dy = y + 0.5 - cy;
            if (Math.abs(dy) >= r) continue;
            double w = Math.sqrt(r * r - dy * dy);
            g.fill((int) Math.round(cx - w), y, (int) Math.round(cx + w), y + 1, color);
        }
    }

    private boolean chip(GuiGraphicsExtractor g, int cx, int cy, int value, int color, boolean enabled, int mouseX, int mouseY) {
        boolean over = (mouseX - cx) * (mouseX - cx) + (mouseY - cy) * (mouseY - cy) <= 12 * 12;
        int base = enabled ? color : 0xFF555555;
        disc(g, cx, cy, 12.5, 0xFF111111);
        disc(g, cx, cy, 11.5, base);
        disc(g, cx, cy, 8.5, 0xFFF1EBDD);
        disc(g, cx, cy, 7.5, base);
        if (over && enabled) disc(g, cx, cy, 11.5, 0x40FFFFFF);
        String s = String.valueOf(value);
        g.text(this.font, s, cx - this.font.width(s) / 2, cy - 4, enabled ? 0xFFFFFFFF : 0xFFA0A0A0, true);
        return over;
    }

    private boolean button(GuiGraphicsExtractor g, int x, int y, int w, int h, String label, boolean enabled, int mouseX, int mouseY) {
        boolean over = enabled && mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
        GameCursor.hand(over);
        g.blitSprite(RenderPipelines.GUI_TEXTURED, !enabled ? BUTTON_OFF : over ? BUTTON_HI : BUTTON, x, y, w, h);
        g.text(this.font, label, x + (w - this.font.width(label)) / 2, y + (h - 8) / 2, !enabled ? 0xFFA0A0A0 : over ? 0xFFFFFFA0 : 0xFFFFFFFF, true);
        return over;
    }

    private void center(GuiGraphicsExtractor g, String s, int cx, int y, int color) {
        g.text(this.font, s, cx - this.font.width(s) / 2, y, color, true);
    }

    private void row(GuiGraphicsExtractor g, int left, int y, boolean isDealer) {
        String hand = isDealer ? dealer : player;
        g.text(this.font, isDealer ? "Dealer" : "You", left + 8, y + 1, 0xFFFFFFFF, true);
        String line2 = "";
        int c2 = 0xFFDDDDDD;
        if (!hand.isEmpty()) {
            boolean hidden = isDealer && hand.contains("?");
            int t = total(hand);
            line2 = String.valueOf(t);
            boolean bj = hand.length() == 4 && t == 21 && !hidden;
            if (t > 21) {
                line2 += " Bust";
                c2 = isDealer ? 0xFF55FF55 : 0xFFFF5555;
            } else if (bj) {
                line2 += " Blackjack";
                c2 = 0xFFFFD34D;
            }
        }
        g.text(this.font, line2, left + 8, y + 12, c2, true);
        if (isDealer) {
            g.text(this.font, "Stands on 17", left + 8, y + 23, 0xFFAAAAAA, true);
        } else if (phase == Phase.PLAY || phase == Phase.DEALER || phase == Phase.RESULT) {
            g.text(this.font, "Bet: " + bet + (doubled ? " (doubled)" : ""), left + 8, y + 23, 0xFFFFD34D, true);
        }
        for (int i = 0; i < hand.length() / 2; i++) {
            String c = hand.substring(2 * i, 2 * i + 2);
            card(g, left + 98 + i * 16, y, c.charAt(0) == '?' ? null : c);
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        super.extractRenderState(g, mouseX, mouseY, delta);
        GameCursor.frame();
        long now = System.currentTimeMillis();

        int ww = INNER_W + 18;
        int wh = INNER_H + 27;
        int wx = (this.width - ww) / 2;
        int wy = Math.max(24, (this.height - wh - 14) / 2);
        int left = wx + 9;
        int top = wy + 18;
        int cx = left + INNER_W / 2;

        boolean click = Keys.mouseDown(Keys.MOUSE_LEFT);
        boolean clicked = inited && click && !prevClick;
        prevClick = click;
        boolean rightDown = Keys.mouseDown(Keys.MOUSE_RIGHT);
        boolean rclicked = inited && rightDown && !prevRight;
        prevRight = rightDown;
        boolean[] key = new boolean[Keys.LAST + 1];
        for (int k = Keys.SPACE; k <= Keys.LAST; k++) {
            boolean down = Keys.down(k);
            key[k] = inited && down && !prevKey[k];
            prevKey[k] = down;
        }
        inited = true;

        JsonObject resp = incoming;
        incoming = null;
        if (resp != null) applyResponse(resp);
        String err = incomingError;
        if (err != null) {
            incomingError = null;
            error = err;
            errorAt = now;
            send("state", 0);
        }
        if (!error.isEmpty() && now - errorAt > 5000) error = "";
        tickDealer(now);
        if (refillAt > 0 && now >= refillAt && !busy && chips < MIN_BET && now - lastPoke > 3000 && (phase == Phase.BET || phase == Phase.RESULT)) {
            lastPoke = now;
            send("state", 0);
        }

        String controls = phase == Phase.BET ? "Right Click A Chip To Lower Your Bet     Esc: Quit" : "Esc: Quit";
        center(g, controls, this.width / 2, 15, 0xFFFFFFFF);

        g.fill(left, top, left + INNER_W, top + INNER_H, 0xFF1D6B3C);

        row(g, left, top + 6, true);
        row(g, left, top + 46, false);

        int msgY = top + 84;
        int by = top + 100;
        if (sawNoBank) {
            center(g, "The multiplayer service isn't set up,", cx, top + 100, 0xFFFF5555);
            center(g, "so the bank can't be reached.", cx, top + 112, 0xFFFF5555);
        }
        if (!error.isEmpty() && phase != Phase.BET) center(g, this.font.width(error) > INNER_W - 8 ? error.substring(0, Math.min(error.length(), 36)) + "..." : error, cx, msgY, 0xFFFF5555);
        switch (phase) {
            case LOADING -> {
                if (!sawNoBank) center(g, "Opening your bank...", cx, msgY + 8, 0xFFFFFFFF);
            }
            case BET -> {
                if (!error.isEmpty()) center(g, this.font.width(error) > INNER_W - 8 ? error.substring(0, Math.min(error.length(), 36)) + "..." : error, cx, msgY, 0xFFFF5555);
                else if (chips < MIN_BET && atTable > 0) center(g, atTable + " chips are at your poker table", cx, msgY, 0xFFFFAA00);
                else if (chips < MIN_BET) center(g, "Out of chips! More in " + waitText(now), cx, msgY, 0xFFFF5555);
                else center(g, notice.isEmpty() ? "Bet: " + bet : notice, cx, msgY, notice.isEmpty() ? 0xFFFFD34D : 0xFFFFAA00);
                for (int i = 0; i < CHIP_VALUES.length; i++) {
                    int v = CHIP_VALUES[i];
                    int ccx = left + 38 + i * 32;
                    boolean canAdd = !busy && chips >= MIN_BET && bet + v <= chips;
                    boolean hov = chip(g, ccx, by + 9, v, CHIP_COLORS[i], canAdd, mouseX, mouseY);
                    GameCursor.hand(hov && (canAdd || (!busy && bet > 0)));
                    if (hov && clicked && canAdd) {
                        bet = Math.min(chips, bet + v);
                        GameSounds.play("minecraft:block.stone_button.click_on", 1.6f, 0.6f);
                    }
                    if (hov && rclicked && !busy && bet > 0) {
                        bet = Math.max(0, bet - v);
                        GameSounds.play("minecraft:block.stone_button.click_off", 1.6f, 0.6f);
                    }
                }
                if (button(g, left + 172, by, 36, 18, "Clear", !busy && bet > 0, mouseX, mouseY) && clicked) bet = 0;
                boolean ok = !busy && bet >= MIN_BET && bet <= chips;
                if ((button(g, left + 212, by, 44, 18, "Deal", ok, mouseX, mouseY) && clicked) || (ok && (key[Keys.ENTER] || key[Keys.SPACE]))) send("deal", bet);
                if (bet < MIN_BET) center(g, "Minimum bet is " + MIN_BET, cx, by + 22, 0xFFAAAAAA);
            }
            case PLAY -> {
                if (error.isEmpty()) center(g, busy ? "..." : "Your move", cx, msgY, 0xFFFFE066);
                if ((button(g, left + 19, by + 6, 70, 18, "Hit", !busy, mouseX, mouseY) && clicked) || (!busy && key[Keys.H])) send("hit", 0);
                if ((button(g, left + 97, by + 6, 70, 18, "Stand", !busy, mouseX, mouseY) && clicked) || (!busy && key[Keys.S])) send("stand", 0);
                boolean canDouble = !busy && player.length() == 4 && chips >= bet;
                if ((button(g, left + 175, by + 6, 70, 18, "Double", canDouble, mouseX, mouseY) && clicked) || (canDouble && key[Keys.D])) send("double", 0);
            }
            case DEALER -> center(g, "Dealer's turn...", cx, msgY, 0xFFFFFFFF);
            case RESULT -> {
                center(g, chips < MIN_BET ? resultText + "  (out of chips: " + waitText(now) + ")" : resultText, cx, msgY, resultColor);
                boolean again = !busy && chips >= Math.max(MIN_BET, lastBet);
                if ((button(g, left + 40, by + 6, 86, 18, "Same Bet", again, mouseX, mouseY) && clicked) || (again && (key[Keys.ENTER] || key[Keys.SPACE]))) send("deal", lastBet);
                if (button(g, left + 138, by + 6, 86, 18, "Change Bet", !busy, mouseX, mouseY) && clicked) {
                    if (chips < MIN_BET) {
                        send("state", 0);
                    } else {
                        phase = Phase.BET;
                        bet = 0;
                        notice = "";
                    }
                }
            }
        }

        WormScreen.frame(g, wx, wy, ww, wh);
        g.text(this.font, "Blackjack", wx + 8, wy + 6, 0xFF404040, false);
        String bank = "Chips: " + chips;
        g.text(this.font, bank, wx + ww - 8 - this.font.width(bank), wy + 6, 0xFF404040, false);
        String stats = "Won: " + wins + "   Lost: " + losses + "   Pushed: " + pushes + "   Best: " + peak;
        center(g, stats, this.width / 2, wy + wh + 3, 0xFFFFFFFF);
    }
}
