package caldoris.parlor;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import java.util.Random;

public class ChessScreen extends Screen {
    private enum Mode { MENU, ENTER_CODE, CONNECTING, LOBBY, PLAY, ERROR }

    private static final int P = WormScreen.PITCH;
    private static final int CELL = 20;
    private static final int BOARD = 8 * CELL;
    private static final int INNER_W = BOARD;
    private static final int INNER_H = BOARD;
    private static final Identifier BUTTON = Identifier.withDefaultNamespace("widget/button");
    private static final Identifier BUTTON_HI = Identifier.withDefaultNamespace("widget/button_highlighted");

    private static final String ROOMS = "parlor-rooms/";
    private static final String STATS_FILE = "chess-stats.txt";
    private static final String CODE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int CODE_LEN = 4;

    private static final Identifier STONE = block("stone");
    private static final Identifier SMOOTH = block("smooth_stone");
    private static final Identifier BUTTON_OFF = Identifier.withDefaultNamespace("widget/button_disabled");
    private static final String BANS = "parlor-bans/";

    private static Identifier block(String name) {
        return Identifier.withDefaultNamespace("textures/block/" + name + ".png");
    }

    private final Random random = new Random();
    private final GameRelay relay;
    private final String myName;
    private final String myUuid;
    private final GameInput rematchGate = new GameInput();
    private final GameInput errorGate = new GameInput();

    private volatile Mode mode = Mode.MENU;
    private volatile String[] error = {};
    private volatile JsonObject incoming;
    private volatile boolean pollInFlight;
    private volatile String oppName = "";
    private volatile String oppUuid = "";
    private boolean seenSelf;
    private boolean started;

    private String code = "";
    private final StringBuilder typed = new StringBuilder();
    private char me = 'X';

    private final char[] board = new char[64];
    {
        setupBoard(board);
    }
    private char turn = 'X';
    private char winner = ' ';
    private int round = 1;
    private int version;
    private boolean rx;
    private boolean ro;
    private boolean resetSent;
    private int countedRound;

    private int hbMine;
    private long lastHb;
    private long lastPoll;
    private int oppHb = -1;
    private long oppHbChanged = System.currentTimeMillis();

    private int wins;
    private int losses;
    private int draws;

    private final boolean[] prevKey = new boolean[Keys.LAST + 1];
    private boolean prevClick;
    private boolean released;
    private boolean mouseDown;
    private boolean oppGone;
    private static final int FORFEIT_MIN_MOVES = 8;
    private boolean inited;

    public ChessScreen(String action, String joinCode) {
        super(Component.literal("Chess"));
        this.myName = Minecraft.getInstance().getUser().getName();
        this.myUuid = Minecraft.getInstance().getUser().getProfileId().toString();
        loadStats();
        this.relay = GameRelay.load();
        if (relay == null) {
            fail("The multiplayer relay isn't set up yet.", "Add parlor-firebase.properties and rebuild the mod", "");
            return;
        }
        if ("host".equals(action)) {
            startHost();
        } else if ("join".equals(action) && joinCode != null && !joinCode.isBlank()) {
            startJoin(joinCode.trim().toUpperCase());
        }
    }

    private void fail(String... lines) {
        error = lines;
        mode = Mode.ERROR;
    }

    private void failNetwork(Throwable t) {
        Throwable root = t;
        while (root.getCause() != null) root = root.getCause();
        String why = String.valueOf(root.getMessage());
        System.err.println("[Parlor] Multiplayer relay problem: " + why);
        fail("Couldn't connect to the relay.", why);
    }

    private String path() {
        return ROOMS + code;
    }

    private void startHost() {
        me = 'X';
        resetState();
        mode = Mode.CONNECTING;
        tryHost(0);
    }

    private void tryHost(int attempt) {
        if (attempt >= 8) {
            fail("Couldn't find a free room code.", "Try again in a moment.");
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < CODE_LEN; i++) sb.append(CODE_CHARS.charAt(random.nextInt(CODE_CHARS.length())));
        String candidate = sb.toString();
        relay.get(ROOMS + candidate).thenAccept(el -> {
            if (el != null && !el.isJsonNull()) {
                tryHost(attempt + 1);
                return;
            }
            code = candidate;
            JsonObject doc = new JsonObject();
            doc.addProperty("game", "chess");
            doc.addProperty("host", myName);
            doc.addProperty("guest", "");
            doc.addProperty("hostUuid", myUuid);
            doc.addProperty("guestUuid", "");
            doc.addProperty("board", new String(board));
            doc.addProperty("castle", "KQkq");
            doc.addProperty("ep", -1);
            doc.addProperty("half", 0);
            doc.addProperty("lf", -1);
            doc.addProperty("lt", -1);
            doc.addProperty("moves", 0);
            doc.addProperty("turn", "X");
            doc.addProperty("winner", "");
            doc.addProperty("round", 1);
            doc.addProperty("v", 0);
            doc.addProperty("rx", false);
            doc.addProperty("ro", false);
            doc.addProperty("hbH", 0);
            doc.addProperty("hbG", 0);
            doc.addProperty("started", false);
            relay.put(path(), doc).thenRun(() -> {
                oppName = "";
                oppUuid = "";
                mode = Mode.LOBBY;
                relay.delete(BANS + code);
            }).exceptionally(t -> {
                failNetwork(t);
                return null;
            });
        }).exceptionally(t -> {
            failNetwork(t);
            return null;
        });
    }

    private void startJoin(String roomCode) {
        code = roomCode;
        me = 'O';
        resetState();
        mode = Mode.CONNECTING;
        relay.get(BANS + roomCode + "/" + myUuid).thenCompose(ban -> {
            if (ban != null && !ban.isJsonNull()) {
                fail("You were removed from this game", "and can't join it again.");
                return java.util.concurrent.CompletableFuture.<Void>completedFuture(null);
            }
            return relay.get(path()).thenCompose(el -> {
                if (el == null || !el.isJsonObject()) {
                    fail("No game found with code " + roomCode + ".", "Check the code and try again.");
                    return java.util.concurrent.CompletableFuture.<Void>completedFuture(null);
                }
                JsonObject o = el.getAsJsonObject();
                if (!"chess".equals(str(o, "game", ""))) {
                    fail("That room isn't a Chess game.");
                    return java.util.concurrent.CompletableFuture.<Void>completedFuture(null);
                }
                if (!str(o, "guest", "").isEmpty()) {
                    fail("That game is already full.");
                    return java.util.concurrent.CompletableFuture.<Void>completedFuture(null);
                }
                JsonObject p = new JsonObject();
                p.addProperty("guest", myName);
                p.addProperty("guestUuid", myUuid);
                p.addProperty("hbG", 0);
                return relay.patch(path(), p).thenRun(() -> {
                    adopt(o);
                    oppName = str(o, "host", "?");
                    oppUuid = str(o, "hostUuid", "");
                    seenSelf = false;
                    started = false;
                    GameSounds.play("minecraft:entity.experience_orb.pickup", 1.2f, 0.5f);
                    mode = Mode.LOBBY;
                });
            });
        }).exceptionally(t -> {
            failNetwork(t);
            return null;
        });
    }

    private void resetState() {
        myReqAt = 0;
        erN = 0;
        eaN = 0;
                answeredReq = 0;
        setupBoard(board);
        resetChessFields();
        turn = 'X';
        winner = ' ';
        round = 1;
        version = 0;
        rx = false;
        ro = false;
        resetSent = false;
        countedRound = 0;
        oppHb = -1;
        oppHbChanged = System.currentTimeMillis();
        hbMine = 0;
        oppGone = false;
    }

    private static String str(JsonObject o, String key, String def) {
        JsonElement e = o.get(key);
        return e == null || e.isJsonNull() ? def : e.getAsString();
    }

    private static int num(JsonObject o, String key, int def) {
        JsonElement e = o.get(key);
        try {
            return e == null || e.isJsonNull() ? def : e.getAsInt();
        } catch (Exception ex) {
            return def;
        }
    }

    private static boolean bool(JsonObject o, String key) {
        JsonElement e = o.get(key);
        try {
            return e != null && !e.isJsonNull() && e.getAsBoolean();
        } catch (Exception ex) {
            return false;
        }
    }

    private void adopt(JsonObject o) {
        String b = str(o, "board", "");
        if (b.length() == 64) {
            for (int i = 0; i < 64; i++) board[i] = b.charAt(i);
        }
        String t = str(o, "turn", "X");
        turn = t.isEmpty() ? 'X' : t.charAt(0);
        String w = str(o, "winner", "");
        winner = w.isEmpty() ? ' ' : w.charAt(0);
        int newRound = num(o, "round", 1);
        if (newRound != round) resetSent = false;
        round = newRound;
        version = num(o, "v", 0);
        erN = num(o, "er", 0);
        erBy = str(o, "erBy", "");
        eaN = num(o, "ea", 0);
        rx = bool(o, "rx");
        ro = bool(o, "ro");
        castle = str(o, "castle", "");
        ep = num(o, "ep", -1);
        half = num(o, "half", 0);
        lastFrom = num(o, "lf", -1);
        lastTo = num(o, "lt", -1);
        moves = num(o, "moves", 0);
    }

    private static final String[] ART_P = {
            "....##....", "...####...", "...####...", "....##....", "..######..", "....##....", "...####...", "..######..", ".########.", ".########."};;
    private static final String[] ART_R = {
            "##.####.##", "##########", ".########.", "..######..", "..######..", "..######..", "..######..", ".########.", "##########", "##########"};;
    private static final String[] ART_N = {
            "..#...#...", "..##.###..", ".#########", "##e#######", "#########.", "#####.###.", "####..###.", "....#####.", "...######.", "..#######.", ".#########", "##########"};;
    private static final String[] ART_B = {
            "....##....", "...####...", "..######..", "..###.##..", ".####.###.", "..######..", "...####...", "....##....", "...####...", "..######..", ".########.", "##########"};;
    private static final String[] ART_Q = {
            "#.#.##.#.#", "#.#.##.#.#", ".########.", "..######..", "..######..", "...####...", "...####...", "..######..", ".########.", "##########"};;
    private static final String[] ART_K = {
            "....##....", "..######..", "....##....", "...####...", ".########.", "..######..", "...####...", "...####...", "..######..", ".########.", "##########", "##########"};;

    private static String[] art(char c) {
        return switch (Character.toUpperCase(c)) {
            case 'P' -> ART_P;
            case 'R' -> ART_R;
            case 'N' -> ART_N;
            case 'B' -> ART_B;
            case 'Q' -> ART_Q;
            default -> ART_K;
        };
    }

    private static void drawPiece(GuiGraphicsExtractor g, char c, double cx, double cy) {
        String[] rows = art(c);
        boolean white = ChessRules.isWhite(c);
        int body = white ? 0xFFEDEDED : 0xFF3A3A3A;
        int edge = white ? 0xFF202020 : 0xFFD0D0D0;
        int detail = white ? 0xFF202020 : 0xFFE6E6E6;
        int x0 = (int) Math.round(cx - rows[0].length() / 2.0);
        int y0 = (int) Math.round(cy - rows.length / 2.0);
        for (int r = 0; r < rows.length; r++) {
            for (int k = 0; k < rows[r].length(); k++) {
                if (rows[r].charAt(k) != '.') g.fill(x0 + k - 1, y0 + r - 1, x0 + k + 2, y0 + r + 2, edge);
            }
        }
        for (int r = 0; r < rows.length; r++) {
            for (int k = 0; k < rows[r].length(); k++) {
                char ch = rows[r].charAt(k);
                if (ch != '.') g.fill(x0 + k, y0 + r, x0 + k + 1, y0 + r + 1, ch == 'e' ? detail : body);
            }
        }
    }

    private String castle = "KQkq";
    private int ep = -1;
    private int half;
    private int lastFrom = -1;
    private int lastTo = -1;
    private int moves;
    private int selected = -1;
    private java.util.List<int[]> promoChoices;

    private ChessRules.Pos pos() {
        ChessRules.Pos p = new ChessRules.Pos();
        System.arraycopy(board, 0, p.b, 0, 64);
        p.castle[0] = castle.indexOf('K') >= 0;
        p.castle[1] = castle.indexOf('Q') >= 0;
        p.castle[2] = castle.indexOf('k') >= 0;
        p.castle[3] = castle.indexOf('q') >= 0;
        p.ep = ep;
        p.half = half;
        return p;
    }

    private static String castleString(ChessRules.Pos p) {
        return (p.castle[0] ? "K" : "") + (p.castle[1] ? "Q" : "") + (p.castle[2] ? "k" : "") + (p.castle[3] ? "q" : "");
    }

    private static void setupBoard(char[] b) {
        System.arraycopy(ChessRules.start().b, 0, b, 0, 64);
    }

    private void resetChessFields() {
        castle = "KQkq";
        ep = -1;
        half = 0;
        lastFrom = -1;
        lastTo = -1;
        moves = 0;
        selected = -1;
        promoChoices = null;
    }

    private String endReason() {
        if (oppGone || winner == ' ') return "";
        char next = turn;
        char st = ChessRules.status(pos(), next);
        return switch (st) {
            case 'C' -> "Checkmate";
            case 'S' -> "Stalemate";
            case 'F' -> "50-move rule";
            case 'M' -> "Not enough pieces";
            default -> "";
        };
    }

    private void onCellClick(int idx, java.util.List<int[]> legal) {
        if (mode != Mode.PLAY || winner != ' ' || turn != me || oppName.isEmpty() || oppGone) return;
        if (selected >= 0) {
            java.util.List<int[]> hits = new java.util.ArrayList<>();
            for (int[] m : legal) if (m[0] == selected && m[1] == idx) hits.add(m);
            if (hits.size() == 1) {
                makeMove(hits.get(0));
                return;
            }
            if (hits.size() > 1) {
                promoChoices = hits;
                return;
            }
        }
        for (int[] m : legal) {
            if (m[0] == idx) {
                selected = idx;
                return;
            }
        }
        selected = -1;
    }

    private void makeMove(int[] m) {
        char opp = me == 'X' ? 'O' : 'X';
        ChessRules.Pos before = pos();
        boolean capture = board[m[1]] != '-' || m[3] == ChessRules.EN_PASSANT;
        ChessRules.Pos after = ChessRules.apply(before, m, me);
        System.arraycopy(after.b, 0, board, 0, 64);
        castle = castleString(after);
        ep = after.ep;
        half = after.half;
        lastFrom = m[0];
        lastTo = m[1];
        moves++;
        turn = opp;
        selected = -1;
        promoChoices = null;
        char st = ChessRules.status(after, opp);
        if (st == 'C') winner = me;
        else if (st != ' ') winner = 'D';
        version++;
        boolean check = ChessRules.inCheck(after, opp);
        GameSounds.play(capture ? "minecraft:block.stone.break" : "minecraft:block.stone.place", capture ? 1.0f : 1.1f, capture ? 0.9f : 0.7f);
        if (check && st != 'C') GameSounds.play("minecraft:block.note_block.pling", 1.3f, 0.6f);
        JsonObject p = new JsonObject();
        p.addProperty("board", new String(board));
        p.addProperty("turn", String.valueOf(turn));
        p.addProperty("winner", winner == ' ' ? "" : String.valueOf(winner));
        p.addProperty("castle", castle);
        p.addProperty("ep", ep);
        p.addProperty("half", half);
        p.addProperty("lf", lastFrom);
        p.addProperty("lt", lastTo);
        p.addProperty("moves", moves);
        p.addProperty("v", version);
        relay.patch(path(), p);
        afterRound();
    }

    private void afterRound() {
        if (winner == ' ' || countedRound == round) return;
        countedRound = round;
        if (winner == 'D') {
            draws++;
            GameSounds.play("minecraft:block.note_block.bass", 0.8f, 0.8f);
        } else if (winner == me) {
            wins++;
            GameSounds.play("minecraft:entity.player.levelup", 1f, 1f);
        } else {
            losses++;
            GameSounds.play("minecraft:entity.villager.no", 1f, 0.8f);
        }
        saveStats();
    }

    private void sendRematch() {
        JsonObject p = new JsonObject();
        p.addProperty(me == 'X' ? "rx" : "ro", true);
        if (me == 'X') rx = true;
        else ro = true;
        relay.patch(path(), p);
    }

    private void hostReset(boolean fresh, Boolean startedValue) {
        JsonObject p = new JsonObject();
        int nextRound = fresh ? 1 : round + 1;
        char starter = 'X';
        setupBoard(board);
        resetChessFields();
        turn = starter;
        winner = ' ';
        round = nextRound;
        version++;
        rx = false;
        ro = false;
        resetSent = true;
        countedRound = fresh ? 0 : countedRound;
        p.addProperty("board", new String(board));
        p.addProperty("castle", "KQkq");
        p.addProperty("ep", -1);
        p.addProperty("half", 0);
        p.addProperty("lf", -1);
        p.addProperty("lt", -1);
        p.addProperty("moves", 0);
        p.addProperty("turn", String.valueOf(starter));
        p.addProperty("winner", "");
        p.addProperty("round", nextRound);
        p.addProperty("v", version);
        p.addProperty("rx", false);
        p.addProperty("er", 0);
        p.addProperty("ea", 0);
        myReqAt = 0;
        p.addProperty("ro", false);
        if (startedValue != null) p.addProperty("started", startedValue);
        relay.patch(path(), p);
    }

    private void startGame() {
        if (me != 'X' || mode != Mode.LOBBY || oppName.isEmpty()) return;
        hostReset(true, true);
        started = true;
        resetSent = false;
        oppHb = -1;
        oppHbChanged = System.currentTimeMillis();
        GameSounds.play("minecraft:block.stone.place", 1.1f, 0.7f);
        mode = Mode.PLAY;
    }

    private void kickGuest() {
        if (me != 'X' || mode != Mode.LOBBY || oppUuid.isEmpty()) return;
        String uuid = oppUuid;
        oppName = "";
        oppUuid = "";
        JsonObject ban = new JsonObject();
        ban.addProperty(uuid, true);
        JsonObject clear = new JsonObject();
        clear.addProperty("guest", "");
        clear.addProperty("guestUuid", "");
        relay.patch(BANS + code, ban).thenCompose(v -> relay.patch(path(), clear)).exceptionally(t -> {
            failNetwork(t);
            return null;
        });
        GameSounds.play("minecraft:entity.villager.no", 1f, 0.9f);
    }

    private void tick(long now) {
        if (mode != Mode.LOBBY && mode != Mode.PLAY) return;

        if (!pollInFlight && now - lastPoll >= 400) {
            lastPoll = now;
            pollInFlight = true;
            relay.get(path()).thenAccept(el -> {
                if (el == null || !el.isJsonObject()) {
                    incoming = new JsonObject();
                } else {
                    incoming = el.getAsJsonObject();
                }
                pollInFlight = false;
            }).exceptionally(t -> {
                pollInFlight = false;
                return null;
            });
        }

        if (now - lastHb >= 3000) {
            lastHb = now;
            hbMine++;
            JsonObject p = new JsonObject();
            p.addProperty(me == 'X' ? "hbH" : "hbG", hbMine);
            relay.patch(path(), p);
        }

        JsonObject o = incoming;
        incoming = null;
        if (o == null) return;
        if (!o.has("game")) {
            if (oppGone) return;
            if (me == 'O' && mode == Mode.PLAY && winner == ' ' && movesMade() >= FORFEIT_MIN_MOVES) {
                declareForfeitWin();
                return;
            }
            fail(me == 'X' ? "The game was closed." : "The host left the game.");
            return;
        }

        String guest = str(o, "guest", "");
        if (me == 'X') {
            if (mode == Mode.LOBBY) {
                if (!guest.isEmpty() && oppName.isEmpty()) {
                    GameSounds.play("minecraft:entity.experience_orb.pickup", 1.2f, 0.5f);
                }
                oppName = guest;
                oppUuid = str(o, "guestUuid", "");
                return;
            }
            if (mode == Mode.PLAY && guest.isEmpty() && !oppGone) {
                if (winner == ' ' && movesMade() >= FORFEIT_MIN_MOVES) {
                    declareForfeitWin();
                    return;
                }
                oppName = "";
                oppUuid = "";
                started = false;
                mode = Mode.LOBBY;
                hostReset(true, false);
                return;
            }
        } else {
            String gu = str(o, "guestUuid", "");
            if (gu.equals(myUuid)) {
                seenSelf = true;
            } else if (seenSelf) {
                fail("The host removed you from this game.", "You can't join it again.");
                return;
            }
            if (mode == Mode.LOBBY) {
                oppName = str(o, "host", oppName);
                if (bool(o, "started")) {
                    adopt(o);
                    oppHb = -1;
                    oppHbChanged = now;
                    started = true;
                    GameSounds.play("minecraft:block.stone.place", 1.1f, 0.7f);
                    mode = Mode.PLAY;
                }
                return;
            }
        }
        if (mode != Mode.PLAY || oppGone) return;

        int v = num(o, "v", 0);
        if (v >= version) {
            adopt(o);
            afterRound();
        }
        int theirHb = num(o, me == 'X' ? "hbG" : "hbH", 0);
        if (theirHb != oppHb) {
            oppHb = theirHb;
            oppHbChanged = now;
        }
        if (winner != ' ') myReqAt = 0;
        if (myReqAt > 0) {
            if (eaN == myReq) {
                myReqAt = 0;
                oppHbChanged = now;
                JsonObject c = new JsonObject();
                c.addProperty("er", 0);
                relay.patch(path(), c);
            } else if (now - myReqAt > SILENT_ANSWER_MS) {
                endSilent();
                return;
            }
        }
        if (winner == ' ') resetSent = false;
        if (me == 'X' && winner != ' ' && rx && ro && !resetSent) hostReset(false, null);
    }

    private int movesMade() {
        return moves;
    }

    private static final long SILENT_AFTER_MS = 45000;
    private static final long SILENT_ANSWER_MS = 20000;
    private int erN;
    private String erBy = "";
    private int eaN;
    private int myReq;
    private long myReqAt;
    private int answeredReq;

    private void endSilent() {
        declareForfeitWin();
        myReqAt = 0;
        version++;
        JsonObject p = new JsonObject();
        p.addProperty("winner", String.valueOf(me));
        p.addProperty("v", version);
        p.addProperty("er", 0);
        relay.patch(path(), p);
    }

    private void drawSilent(GuiGraphicsExtractor g, int mouseX, int mouseY, boolean clicked, int y) {
        if (mode != Mode.PLAY || winner != ' ' || oppGone || oppName.isEmpty()) return;
        long now = System.currentTimeMillis();
        String other = me == 'X' ? "O" : "X";
        if (erN != 0 && erBy.equals(other) && erN != answeredReq) {
            String label = "Opponent wants to end the game - I'm here!";
            int w = this.font.width(label) + 16;
            if (button(g, (this.width - w) / 2, y, w, 16, label, mouseX, mouseY) && clicked) {
                answeredReq = erN;
                JsonObject p = new JsonObject();
                p.addProperty("ea", erN);
                relay.patch(path(), p);
            }
        } else if (myReqAt > 0) {
            long left = Math.max(0, (SILENT_ANSWER_MS - (now - myReqAt) + 999) / 1000);
            String t = "Waiting for opponent to respond... " + left + "s";
            g.text(this.font, t, (this.width - this.font.width(t)) / 2, y + 4, 0xFFFFAA00, true);
        } else if (now - oppHbChanged > SILENT_AFTER_MS && movesMade() >= FORFEIT_MIN_MOVES) {
            String label = "Opponent is silent. End game?";
            int w = this.font.width(label) + 16;
            if (button(g, (this.width - w) / 2, y, w, 16, label, mouseX, mouseY) && clicked) {
                myReq = 1 + (int) (now % 1000000);
                myReqAt = now;
                JsonObject p = new JsonObject();
                p.addProperty("er", myReq);
                p.addProperty("erBy", me == 'X' ? "X" : "O");
                relay.patch(path(), p);
            }
        }
    }

    private void declareForfeitWin() {
        oppGone = true;
        winner = me;
        afterRound();
    }

    private void leaveAfterForfeit() {
        oppGone = false;
        if (me == 'X') {
            oppName = "";
            oppUuid = "";
            started = false;
            mode = Mode.LOBBY;
            hostReset(true, false);
        } else {
            code = "";
            oppName = "";
            mode = Mode.MENU;
        }
    }

    private void loadStats() {
        String t = GameStore.loadText(STATS_FILE);
        if (t == null) return;
        try {
            String[] p = t.trim().split("\\s+");
            wins = Integer.parseInt(p[0]);
            losses = Integer.parseInt(p[1]);
            draws = Integer.parseInt(p[2]);
        } catch (Exception e) {
            wins = losses = draws = 0;
        }
    }

    private void saveStats() {
        GameStore.saveText(STATS_FILE, wins + " " + losses + " " + draws + "\n");
    }

    @Override
    public void onClose() {
        if (relay != null && mode == Mode.PLAY && winner == ' ' && !oppGone && !oppName.isEmpty() && movesMade() >= FORFEIT_MIN_MOVES) {
            losses++;
            saveStats();
        }
        if (relay != null && !code.isEmpty()) {
            if (me == 'X' && (mode == Mode.LOBBY || mode == Mode.PLAY || mode == Mode.CONNECTING)) {
                relay.delete(BANS + code).whenComplete((v, t) -> relay.delete(path()));
            } else if (me == 'O' && (mode == Mode.LOBBY || mode == Mode.PLAY)) {
                JsonObject p = new JsonObject();
                p.addProperty("guest", "");
                p.addProperty("guestUuid", "");
                relay.patch(path(), p);
            }
        }
        super.onClose();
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
        int cxMid = left + INNER_W / 2;

        boolean click = Keys.mouseDown(Keys.MOUSE_LEFT);
        boolean clicked = inited && click && !prevClick;
        released = inited && !click && prevClick;
        mouseDown = click;
        prevClick = click;
        boolean[] keyPressed = new boolean[Keys.LAST + 1];
        for (int k = Keys.SPACE; k <= Keys.LAST; k++) {
            boolean down = Keys.down(k);
            keyPressed[k] = inited && down && !prevKey[k];
            prevKey[k] = down;
        }
        inited = true;

        tick(now);
        Mode m = mode;
        boolean finished = m == Mode.PLAY && winner != ' ';
        boolean wantRematch = rematchGate.shouldRestart(finished);
        if (errorGate.shouldRestart(m == Mode.ERROR)) {
            mode = Mode.MENU;
            m = Mode.MENU;
            error = new String[]{};
        }
        if (wantRematch && oppGone) leaveAfterForfeit();
        else if (wantRematch && !(me == 'X' ? rx : ro)) sendRematch();

        String controls = switch (m) {
            case PLAY -> movesMade() >= FORFEIT_MIN_MOVES ? "Esc: Leave (counts as a loss)" : "Esc: Leave";
            case ENTER_CODE -> "Type The Room Code     Enter: Join     Esc: Quit";
            default -> "Esc: Quit";
        };
        g.text(this.font, controls, (this.width - this.font.width(controls)) / 2, 15, 0xFFFFFFFF, true);

        for (int ty = 0; m != Mode.PLAY && ty < INNER_H; ty += 16) {
            for (int tx = 0; tx < INNER_W; tx += 16) {
                g.blit(RenderPipelines.GUI_TEXTURED, STONE, left + tx, top + ty, 0f, 0f, Math.min(16, INNER_W - tx), Math.min(16, INNER_H - ty), 16, 16);
            }
        }

        int bx = left;
        int by = top;

        switch (m) {
            case MENU -> {
                if (button(g, cxMid - 60, top + 46, 120, 20, "Host A Game", mouseX, mouseY) && clicked) startHost();
                if (button(g, cxMid - 60, top + 74, 120, 20, "Join A Game", mouseX, mouseY) && clicked) {
                    typed.setLength(0);
                    mode = Mode.ENTER_CODE;
                }
                center(g, "/parlor join CODE", cxMid, top + 106, 0xFFFFFFFF);
            }
            case ENTER_CODE -> {
                center(g, "Enter the room code", cxMid, top + 26, 0xFFFFFFFF);
                for (int k = Keys.A; k <= Keys.Z && typed.length() < CODE_LEN; k++) {
                    if (keyPressed[k]) typed.append((char) ('A' + (k - Keys.A)));
                }
                for (int k = Keys.NUM_0; k <= Keys.NUM_9 && typed.length() < CODE_LEN; k++) {
                    if (keyPressed[k]) typed.append((char) ('0' + (k - Keys.NUM_0)));
                }
                if ((keyPressed[Keys.BACKSPACE] || keyPressed[Keys.DELETE]) && typed.length() > 0) {
                    typed.setLength(typed.length() - 1);
                }
                drawCode(g, typed.toString(), cxMid, top + 44);
                if (keyPressed[Keys.ENTER] || keyPressed[Keys.KP_ENTER]) {
                    if (typed.length() == CODE_LEN) startJoin(typed.toString());
                }
                if (button(g, cxMid - 60, top + 84, 120, 20, "Join", mouseX, mouseY) && clicked && typed.length() == CODE_LEN) {
                    startJoin(typed.toString());
                }
                if (button(g, cxMid - 60, top + 110, 120, 20, "Back", mouseX, mouseY) && clicked) mode = Mode.MENU;
            }
            case CONNECTING -> center(g, "Connecting...", cxMid, top + 70, 0xFFFFFFFF);
            case LOBBY -> {
                center(g, "Room code", cxMid, top + 8, 0xFFFFFFFF);
                drawCode(g, code, cxMid, top + 21);
                int hx = left + 24;
                boolean hasGuest = !oppName.isEmpty();
                String hostName = me == 'X' ? myName : oppName;
                String hostId = me == 'X' ? myUuid : oppUuid;
                String guestName = me == 'X' ? oppName : myName;
                String guestId = me == 'X' ? oppUuid : myUuid;
                PlayerHead.draw(g, hostId, hx, top + 50, 16);
                g.text(this.font, hostName + "  (Host)", hx + 22, top + 54, 0xFFFFFFFF, true);
                int gy = top + 72;
                PlayerHead.draw(g, hasGuest ? guestId : "", hx, gy, 16);
                if (hasGuest) {
                    g.text(this.font, guestName, hx + 22, gy + 4, 0xFFFFFFFF, true);
                    boolean over = me == 'X' && mouseX >= hx && mouseX < hx + 16 && mouseY >= gy && mouseY < gy + 16;
                    GameCursor.hand(over);
                    if (over) {
                        g.fill(hx, gy, hx + 16, gy + 16, 0x70FF2020);
                        center(g, "Click the head to kick " + guestName, cxMid, top + 94, 0xFFFF5555);
                        if (clicked) kickGuest();
                    } else if (me == 'X') {
                        center(g, "Click their head to kick them", cxMid, top + 94, 0xFFAAAAAA);
                    }
                } else {
                    g.text(this.font, "Waiting for a player...", hx + 22, gy + 4, 0xFFFFFF55, true);
                }
                if (me == 'X') {
                    if (hasGuest) {
                        if (button(g, cxMid - 60, top + 108, 120, 20, "Start Game", mouseX, mouseY) && clicked) startGame();
                    } else {
                        g.blitSprite(RenderPipelines.GUI_TEXTURED, BUTTON_OFF, cxMid - 60, top + 108, 120, 20);
                        center(g, "Start Game", cxMid, top + 114, 0xFFA0A0A0);
                    }
                    JoinHint.draw(g, code, cxMid, top + 148, mouseX, mouseY, clicked);
                } else {
                    center(g, "Waiting for the host to start...", cxMid, top + 118, 0xFFFFFF55);
                }
            }
            case ERROR -> {
                java.util.List<String> lines = new java.util.ArrayList<>();
                for (String l : error) lines.addAll(wrap(l, INNER_W - 12));
                int y = top + 20;
                for (String l : lines) {
                    center(g, l, cxMid, y, 0xFFFF5555);
                    y += 11;
                }
                center(g, "Click or press any key to go back", cxMid, Math.max(y + 12, top + INNER_H - 24), 0xFFFFFFFF);
            }
            case PLAY -> drawBoard(g, bx, by, mouseX, mouseY, clicked);
        }

        WormScreen.frame(g, wx, wy, ww, wh);
        g.text(this.font, "Chess", wx + 8, wy + 6, 0xFF404040, false);

        if (m == Mode.PLAY) {
            if (finished) {
                String title = winner == 'D' ? "Draw!" : winner == me ? "You win!" : "You lose!";
                String why = endReason();
                if (!why.isEmpty()) title = why + (winner == 'D' ? " - draw" : winner == me ? " - you win!" : " - you lose!");
                int color = winner == 'D' ? 0xFFFFFF55 : winner == me ? 0xFF55FF55 : 0xFFFF5555;
                boolean asked = me == 'X' ? rx : ro;
                boolean theyAsked = me == 'X' ? ro : rx;
                String sub = asked ? "Waiting for opponent..." : theyAsked ? "Opponent wants a rematch! Press any key" : "Press any key for a rematch";
                if (oppGone) {
                    title = "Opponent left - you win!";
                    sub = "Press any key to continue";
                    color = 0xFF55FF55;
                }
                banner(g, left + INNER_W / 2, by + BOARD / 2, title, sub, asked ? color : theyAsked ? 0xFF55FF55 : color);
            }
            String status;
            int sc = 0xFFFFFFFF;
            if (finished) {
                status = "Game over";
            } else if (turn == me) {
                status = ChessRules.inCheck(pos(), me) ? "Your turn - you're in check" : "Your turn";
                sc = 0xFF55FF55;
            } else {
                status = "Opponent's turn";
            }
            if (now - oppHbChanged > 20000) {
                status = "Opponent not responding...";
                sc = 0xFFFFAA00;
            }
            g.text(this.font, status, (this.width - this.font.width(status)) / 2, wy + wh + 3, sc, true);
            String names = "You: " + (me == 'X' ? "White" : "Black") + " (" + myName + ")   Opponent: " + (me == 'X' ? "Black" : "White") + " (" + oppName + ")";
            g.text(this.font, names, (this.width - this.font.width(names)) / 2, wy + wh + 14, 0xFFAAAAAA, true);
        }
        String stats = "Wins: " + wins + "   Losses: " + losses + "   Draws: " + draws;
        g.text(this.font, stats, (this.width - this.font.width(stats)) / 2, wy + wh + (m == Mode.PLAY ? 25 : 3), 0xFFFFFFFF, true);
        drawSilent(g, mouseX, mouseY, clicked, wy + wh + 37);
    }

    private static final Identifier LIGHT_SQ = block("birch_planks");
    private static final Identifier DARK_SQ = block("dark_oak_planks");

    private int dragFrom = -1;
    private boolean dragMoved;
    private boolean dragWasSel;
    private int dragX0;
    private int dragY0;

    private int cellAt(int bx, int by, int mouseX, int mouseY) {
        int dc = Math.floorDiv(mouseX - bx, CELL);
        int dr = Math.floorDiv(mouseY - by, CELL);
        if (dc < 0 || dc > 7 || dr < 0 || dr > 7) return -1;
        boolean flip = me == 'O';
        return (flip ? 7 - dr : dr) * 8 + (flip ? 7 - dc : dc);
    }

    private void drawBoard(GuiGraphicsExtractor g, int bx, int by, int mouseX, int mouseY, boolean clicked) {
        boolean flip = me == 'O';
        boolean myTurn = turn == me && winner == ' ' && !oppName.isEmpty() && !oppGone;
        if (!myTurn) {
            selected = -1;
            dragFrom = -1;
            promoChoices = null;
        }
        if (!mouseDown && !released) dragFrom = -1;
        ChessRules.Pos position = pos();
        java.util.List<int[]> legal = myTurn ? ChessRules.legal(position, me) : java.util.List.of();
        boolean[] movable = new boolean[64];
        for (int[] m : legal) movable[m[0]] = true;
        int checkedKing = -1;
        if (winner == ' ' || winner == 'X' || winner == 'O') {
            char side = turn;
            if (ChessRules.inCheck(position, side)) {
                for (int i = 0; i < 64; i++) if (board[i] == (side == 'X' ? 'K' : 'k')) checkedKing = i;
            }
        }
        boolean[] checker = new boolean[64];
        if (checkedKing >= 0) {
            char att = turn == 'X' ? 'O' : 'X';
            for (int i = 0; i < 64; i++) {
                if (board[i] == '-' || ChessRules.sideOf(board[i]) != att) continue;
                char[] only = board.clone();
                for (int k = 0; k < 64; k++) if (k != i && only[k] != '-' && ChessRules.sideOf(only[k]) == att) only[k] = '-';
                if (ChessRules.attacked(only, checkedKing, att)) checker[i] = true;
            }
        }
        boolean popup = promoChoices != null;
        int popX = bx + (BOARD - 4 * 24) / 2;
        int popY = by + (BOARD - 24) / 2;
        boolean click = clicked && !popup;
        for (int dr = 0; dr < 8; dr++) {
            for (int dc = 0; dc < 8; dc++) {
                int mr = flip ? 7 - dr : dr;
                int mc = flip ? 7 - dc : dc;
                int idx = mr * 8 + mc;
                int x0 = bx + dc * CELL;
                int y0 = by + dr * CELL;
                tile(g, (mr + mc) % 2 == 1 ? DARK_SQ : LIGHT_SQ, x0, y0, CELL, CELL);
                boolean over = !popup && mouseX >= x0 && mouseX < x0 + CELL && mouseY >= y0 && mouseY < y0 + CELL;
                if (idx == lastFrom || idx == lastTo) g.fill(x0, y0, x0 + CELL, y0 + CELL, 0x50FFE066);
                if (idx == selected) g.fill(x0, y0, x0 + CELL, y0 + CELL, 0x70FFD84A);
                if (checkedKing >= 0) {
                    boolean fix = movable[idx];
                    if (idx == checkedKing && fix) {
                        for (int i = 0; i < CELL; i++) {
                            g.fill(x0, y0 + i, x0 + i + 1, y0 + i + 1, 0x70FFD84A);
                            g.fill(x0 + i + 1, y0 + i, x0 + CELL, y0 + i + 1, 0x90FF2020);
                        }
                    } else if (idx == checkedKing || checker[idx]) {
                        g.fill(x0, y0, x0 + CELL, y0 + CELL, 0x90FF2020);
                    } else if (fix) {
                        g.fill(x0, y0, x0 + CELL, y0 + CELL, 0x70FFD84A);
                    }
                }
                char c = board[idx];
                double cx = x0 + CELL / 2.0;
                double cy = y0 + CELL / 2.0;
                if (c != '-' && !(dragFrom == idx && dragMoved)) drawPiece(g, c, cx, cy);
                boolean dest = false;
                for (int[] m : legal) {
                    if (m[0] == selected && m[1] == idx) {
                        if (c == '-' && m[3] != ChessRules.EN_PASSANT) ring(g, cx, cy, 3.5, 0, 0xB055FF55);
                        else ring(g, cx, cy, 9.5, 7.5, 0xC055FF55);
                        dest = true;
                    }
                }
                if (over && ((selected < 0 && movable[idx]) || dest)) g.fill(x0, y0, x0 + CELL, y0 + CELL, 0x30FFFFFF);
                GameCursor.hand(over && (dragMoved || (selected < 0 && movable[idx]) || dest || idx == selected));
                if (over && click) {
                    boolean wasSel = selected == idx;
                    onCellClick(idx, legal);
                    if (selected == idx && myTurn && ChessRules.sideOf(board[idx]) == me) {
                        dragFrom = idx;
                        dragWasSel = wasSel;
                        dragMoved = false;
                        dragX0 = mouseX;
                        dragY0 = mouseY;
                    }
                }
            }
        }
        if (dragFrom >= 0 && !dragMoved && (Math.abs(mouseX - dragX0) > 3 || Math.abs(mouseY - dragY0) > 3)) dragMoved = true;
        if (released && dragFrom >= 0) {
            if (dragMoved) {
                int target = cellAt(bx, by, mouseX, mouseY);
                java.util.List<int[]> hits = new java.util.ArrayList<>();
                for (int[] m : legal) if (m[0] == dragFrom && m[1] == target) hits.add(m);
                if (hits.size() == 1) makeMove(hits.get(0));
                else if (hits.size() > 1) promoChoices = hits;
            }
            if (!dragMoved && dragWasSel) selected = -1;
            dragFrom = -1;
            dragMoved = false;
        }
        if (dragFrom >= 0 && dragMoved) drawPiece(g, board[dragFrom], mouseX, mouseY);

        if (promoChoices != null) {
            g.fill(popX - 3, popY - 3, popX + 4 * 24 + 3, popY + 24 + 3, 0xFF202020);
            g.fill(popX - 2, popY - 2, popX + 4 * 24 + 2, popY + 24 + 2, 0xFFFFD84A);
            g.fill(popX - 1, popY - 1, popX + 4 * 24 + 1, popY + 24 + 1, 0xFF3C3C3C);
            for (int i = 0; i < promoChoices.size() && i < 4; i++) {
                int[] m = promoChoices.get(i);
                int px = popX + i * 24;
                boolean over = mouseX >= px && mouseX < px + 24 && mouseY >= popY && mouseY < popY + 24;
                if (over) g.fill(px, popY, px + 24, popY + 24, 0x50FFFFFF);
                GameCursor.hand(over);
                drawPiece(g, (char) m[2], px + 12, popY + 12);
                if (over && clicked) {
                    makeMove(m);
                    return;
                }
            }
            if (clicked) {
                boolean inside = mouseX >= popX && mouseX < popX + 4 * 24 && mouseY >= popY && mouseY < popY + 24;
                if (!inside) promoChoices = null;
            }
        }
    }

    private static final int OUTLINE = WormScreen.LINE;

    private static void tile(GuiGraphicsExtractor g, Identifier tex, int x, int y, int w, int h) {
        for (int ty = 0; ty < h; ty += 16) {
            for (int tx = 0; tx < w; tx += 16) {
                g.blit(RenderPipelines.GUI_TEXTURED, tex, x + tx, y + ty, 0f, 0f, Math.min(16, w - tx), Math.min(16, h - ty), 16, 16);
            }
        }
    }

    private static void ring(GuiGraphicsExtractor g, double cx, double cy, double ro, double ri, int color) {
        int top = (int) Math.floor(cy - ro);
        int bottom = (int) Math.ceil(cy + ro);
        for (int y = top; y < bottom; y++) {
            double dy = y + 0.5 - cy;
            if (Math.abs(dy) >= ro) continue;
            double ow = Math.sqrt(ro * ro - dy * dy);
            int x1 = (int) Math.round(cx - ow);
            int x2 = (int) Math.round(cx + ow);
            if (Math.abs(dy) < ri) {
                double iw = Math.sqrt(ri * ri - dy * dy);
                g.fill(x1, y, (int) Math.round(cx - iw), y + 1, color);
                g.fill((int) Math.round(cx + iw), y, x2, y + 1, color);
            } else {
                g.fill(x1, y, x2, y + 1, color);
            }
        }
    }

    private void drawCode(GuiGraphicsExtractor g, String s, int cx, int y) {
        int pitch = 20;
        int x0 = cx - (CODE_LEN * pitch - 4) / 2;
        for (int i = 0; i < CODE_LEN; i++) {
            int x = x0 + i * pitch;
            g.fill(x - 1, y - 1, x + 17, y + 17, OUTLINE);
            g.blit(RenderPipelines.GUI_TEXTURED, SMOOTH, x, y, 0f, 0f, 16, 16, 16, 16);
            if (i < s.length()) {
                String ch = String.valueOf(s.charAt(i));
                g.text(this.font, ch, x + (16 - this.font.width(ch)) / 2, y + 4, 0xFFFFFFFF, true);
            }
        }
    }

    private boolean button(GuiGraphicsExtractor g, int x, int y, int w, int h, String label, int mouseX, int mouseY) {
        boolean over = mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
        GameCursor.hand(over);
        g.blitSprite(RenderPipelines.GUI_TEXTURED, over ? BUTTON_HI : BUTTON, x, y, w, h);
        g.text(this.font, label, x + (w - this.font.width(label)) / 2, y + (h - 8) / 2, over ? 0xFFFFFFA0 : 0xFFFFFFFF, true);
        return over;
    }

    private java.util.List<String> wrap(String text, int maxPx) {
        java.util.List<String> out = new java.util.ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : text.split(" ")) {
            String test = line.length() == 0 ? word : line + " " + word;
            if (this.font.width(test) > maxPx && line.length() > 0) {
                out.add(line.toString());
                line = new StringBuilder(word);
            } else {
                line = new StringBuilder(test);
            }
            while (this.font.width(line.toString()) > maxPx && line.length() > 1) {
                int cut = line.length() - 1;
                while (cut > 1 && this.font.width(line.substring(0, cut)) > maxPx) cut--;
                out.add(line.substring(0, cut));
                line = new StringBuilder(line.substring(cut));
            }
        }
        if (line.length() > 0) out.add(line.toString());
        return out;
    }

    private void center(GuiGraphicsExtractor g, String s, int cx, int y, int color) {
        g.text(this.font, s, cx - this.font.width(s) / 2, y, color, true);
    }

    private void banner(GuiGraphicsExtractor g, int cx, int cy, String a, String b, int color) {
        int w = Math.max(this.font.width(a), this.font.width(b));
        g.fill(cx - w / 2 - 6, cy - 16, cx + w / 2 + 6, cy + 16, 0xD0000000);
        g.text(this.font, a, cx - this.font.width(a) / 2, cy - 11, color, true);
        g.text(this.font, b, cx - this.font.width(b) / 2, cy + 3, 0xFFFFFFFF, true);
    }
}
