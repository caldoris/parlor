package caldoris.parlor;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

public class CrazyEightsScreen extends Screen {
    private enum Mode { MENU, ENTER_CODE, CONNECTING, LOBBY, PLAY, ERROR }

    private static final int MAX = 8;
    private static final int INNER_W = 264;
    private static final int INNER_H = 164;
    private static final int CW = 22;
    private static final int CH = 32;
    private static final Identifier BUTTON = Identifier.withDefaultNamespace("widget/button");
    private static final Identifier BUTTON_HI = Identifier.withDefaultNamespace("widget/button_highlighted");
    private static final Identifier BUTTON_OFF = Identifier.withDefaultNamespace("widget/button_disabled");

    private static final String ROOMS = "parlor-rooms/";
    private static final String BANS = "parlor-bans/";
    private static final String GAMES = "parlor-games/";
    private static final String PRIV = "parlor-priv/";
    private static final String GAME_ID = "crazyeights";
    private static final String STATS_FILE = "crazyeights-stats.txt";
    private static final String CODE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int CODE_LEN = 4;
    private static final String RANKS = "A23456789TJQK";
    private static final String SUITS = "SHDC";

    private static final Identifier STONE = block("stone");
    private static final Identifier SMOOTH = block("smooth_stone");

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
    private boolean seenSelf;
    private boolean started;
    private boolean sawStarted;

    private String code = "";
    private final StringBuilder typed = new StringBuilder();
    private int mySeat;
    private int hostSeat;
    private final long[] joined = new long[MAX];

    private final String[] names = new String[MAX];
    private final String[] uuids = new String[MAX];
    private final boolean[] ready = new boolean[MAX];
    private final String[] hands = new String[MAX];

    private String ord = "";
    private String deck = "";
    private String pile = "";
    private char wantSuit = 'S';
    private int turn = -1;
    private int winner = -1;
    private int moves;
    private int round = 1;
    private int version;
    private boolean resetSent;
    private volatile boolean busy;
    private int countedRound;

    private int hbMine;
    private long lastHb;
    private long lastPoll;
    private final int[] hbSeen = new int[MAX];
    private final long[] hbChanged = new long[MAX];

    private int wins;
    private int losses;

    private final boolean[] prevKey = new boolean[Keys.LAST + 1];
    private boolean prevClick;
    private boolean inited;
    private boolean oppGone;
    private static final int FORFEIT_MIN_MOVES = 4;
    private String pickCard;
    private int lastJoined;

    public CrazyEightsScreen(String action, String joinCode) {
        super(Component.literal("Crazy Eights"));
        this.myName = Minecraft.getInstance().getUser().getName();
        this.myUuid = Minecraft.getInstance().getUser().getProfileId().toString();
        clearSeats();
        loadStats();
        this.relay = GameRelay.load();
        if (relay == null) {
            fail("The multiplayer relay isn't set up yet.", "Add parlor-firebase.properties and rebuild the mod", "");
            return;
        }
        if ("host".equals(action)) {
            startHost();
        } else if ("join".equals(action) && joinCode != null && !joinCode.isBlank()) {
            startJoin(joinCode.trim().toUpperCase(), 0);
        }
    }

    private boolean isHost() {
        return mySeat == hostSeat;
    }

    private void computeHost() {
        int best = -1;
        for (int k = 0; k < MAX; k++) {
            if (!names[k].isEmpty() && (best < 0 || joined[k] < joined[best])) best = k;
        }
        hostSeat = best < 0 ? mySeat : best;
    }

    private static long lng(JsonObject o, String key) {
        JsonElement e = o.get(key);
        try {
            return e == null || e.isJsonNull() ? 0L : e.getAsLong();
        } catch (Exception ex) {
            return 0L;
        }
    }

    private void claimHost(JsonObject o) {
        if (!isHost() || str(o, "hostUuid", "").equals(myUuid)) return;
        JsonObject p = new JsonObject();
        p.addProperty("host", myName);
        p.addProperty("hostUuid", myUuid);
        p.addProperty("hs", mySeat);
        relay.patch(path(), p);
        GameSounds.play("minecraft:entity.experience_orb.pickup", 1.2f, 0.5f);
    }

    private void clearSeats() {
        for (int i = 0; i < MAX; i++) {
            joined[i] = 0;
            names[i] = "";
            uuids[i] = "";
            ready[i] = false;
            hands[i] = "";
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
        mySeat = 0;
        resetState();
        mySeat = 0;
        hostSeat = 0;
        names[0] = myName;
        uuids[0] = myUuid;
        joined[0] = System.currentTimeMillis();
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
            doc.addProperty("game", "crazyeights");
            doc.addProperty("host", myName);
            doc.addProperty("hostUuid", myUuid);
            doc.addProperty("n0", myName);
            doc.addProperty("u0", myUuid);
            doc.addProperty("hs", 0);
            for (int k = 0; k < MAX; k++) doc.addProperty("jo" + k, k == 0 ? joined[0] : 0L);
            for (int k = 1; k < MAX; k++) {
                doc.addProperty("n" + k, "");
                doc.addProperty("u" + k, "");
            }
            for (int k = 0; k < MAX; k++) {
                doc.addProperty("hb" + k, 0);
                doc.addProperty("r" + k, false);
                doc.addProperty("h" + k, "");
            }
            doc.addProperty("ord", "");
            doc.addProperty("dk", "");
            doc.addProperty("dc", "");
            doc.addProperty("ws", "S");
            doc.addProperty("turn", -1);
            doc.addProperty("winner", -1);
            doc.addProperty("mv", 0);
            doc.addProperty("round", 1);
            doc.addProperty("v", 0);
            doc.addProperty("started", false);
            doc.addProperty("er", 0);
            doc.addProperty("ea", 0);
            relay.put(path(), doc).thenRun(() -> {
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

    private void startJoin(String roomCode, int attempt) {
        code = roomCode;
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
                if (!"crazyeights".equals(str(o, "game", ""))) {
                    fail("That room isn't a Crazy Eights game.");
                    return java.util.concurrent.CompletableFuture.<Void>completedFuture(null);
                }
                if (bool(o, "started")) {
                    fail("That game has already started.");
                    return java.util.concurrent.CompletableFuture.<Void>completedFuture(null);
                }
                int seat = -1;
                for (int k = 0; k < MAX; k++) {
                    if (str(o, "u" + k, "").isEmpty()) {
                        seat = k;
                        break;
                    }
                }
                if (seat < 0) {
                    fail("That game is full (8 players).");
                    return java.util.concurrent.CompletableFuture.<Void>completedFuture(null);
                }
                final int mine = seat;
                JsonObject p = new JsonObject();
                p.addProperty("n" + mine, myName);
                p.addProperty("u" + mine, myUuid);
                p.addProperty("hb" + mine, 0);
                final long stamp = System.currentTimeMillis();
                p.addProperty("jo" + mine, stamp);
                return relay.patch(path(), p).thenRun(() -> {
                    mySeat = mine;
                    adopt(o);
                    names[mine] = myName;
                    uuids[mine] = myUuid;
                    joined[mine] = stamp;
                    computeHost();
                    seenSelf = false;
                    started = false;
                    GameSounds.play("minecraft:entity.experience_orb.pickup", 1.2f, 0.5f);
                    mode = Mode.LOBBY;
                });
            });
        }).exceptionally(t -> {
            if (attempt < 3 && String.valueOf(t.getMessage()).contains("401")) {
                startJoin(roomCode, attempt + 1);
            } else {
                failNetwork(t);
            }
            return null;
        });
    }

    private void resetState() {
        clearSeats();
        myReqAt = 0;
        erN = 0;
        eaN = 0;
        answeredReq = 0;
        ord = "";
        deck = "";
        pile = "";
        wantSuit = 'S';
        turn = -1;
        winner = -1;
        moves = 0;
        round = 1;
        version = 0;
        resetSent = false;
        countedRound = 0;
        hbMine = 0;
        oppGone = false;
        pickCard = null;
        long now = System.currentTimeMillis();
        for (int i = 0; i < MAX; i++) {
            hbSeen[i] = -1;
            hbChanged[i] = now;
        }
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
        for (int k = 0; k < MAX; k++) {
            names[k] = str(o, "n" + k, "");
            uuids[k] = str(o, "u" + k, "");
            joined[k] = lng(o, "jo" + k);
        }
        computeHost();
        for (int k = 0; k < MAX; k++) {
            ready[k] = bool(o, "r" + k);
            hands[k] = k == mySeat ? str(o, "h" + k, "") : "??".repeat(Math.max(0, num(o, "hc" + k, 0)));
        }
        ord = str(o, "ord", "");
        deck = "??".repeat(Math.max(0, num(o, "dkc", 0)));
        pile = str(o, "dc", "");
        String w = str(o, "ws", "S");
        wantSuit = w.isEmpty() ? 'S' : w.charAt(0);
        turn = num(o, "turn", -1);
        winner = num(o, "winner", -1);
        moves = num(o, "mv", 0);
        int newRound = num(o, "round", 1);
        if (newRound != round) resetSent = false;
        round = newRound;
        version = num(o, "v", 0);
        erN = num(o, "er", 0);
        erBy = num(o, "erBy", -1);
        erT = num(o, "erT", -1);
        eaN = num(o, "ea", 0);
    }

    private static char rank(String card) {
        return card.charAt(0);
    }

    private static char suitOf(String card) {
        return card.charAt(1);
    }

    private static int pips(char r) {
        return RANKS.indexOf(r);
    }

    private String topCard() {
        return pile.length() >= 2 ? pile.substring(pile.length() - 2) : "";
    }

    private boolean playable(String card) {
        String top = topCard();
        if (top.isEmpty()) return false;
        if (rank(card) == '8') return true;
        if (suitOf(card) == wantSuit) return true;
        return rank(card) == rank(top) && rank(top) != '8';
    }

    private boolean hasPlayable() {
        String h = hands[mySeat];
        for (int i = 0; i + 1 < h.length(); i += 2) if (playable(h.substring(i, i + 2))) return true;
        return false;
    }

    private boolean inGame(int seat) {
        return ord.indexOf((char) ('0' + seat)) >= 0;
    }

    private int nextSeat(int seat) {
        int idx = ord.indexOf((char) ('0' + seat));
        if (idx < 0 || ord.isEmpty()) return -1;
        return ord.charAt((idx + 1) % ord.length()) - '0';
    }

    private int playerCount() {
        int n = 0;
        for (int i = 0; i < MAX; i++) if (!names[i].isEmpty()) n++;
        return n;
    }

    private boolean myTurn() {
        return mode == Mode.PLAY && winner < 0 && turn == mySeat && inGame(mySeat) && !oppGone;
    }

    private List<String> sortedHand() {
        List<String> list = new ArrayList<>();
        String h = hands[mySeat];
        for (int i = 0; i + 1 < h.length(); i += 2) list.add(h.substring(i, i + 2));
        list.sort((a, b) -> {
            int s = SUITS.indexOf(suitOf(a)) - SUITS.indexOf(suitOf(b));
            return s != 0 ? s : pips(rank(a)) - pips(rank(b));
        });
        return list;
    }

    private void send(String action, JsonObject extra, Runnable onOk) {
        if (busy) return;
        busy = true;
        BankClient.game(GAME_ID, action, code, extra).whenComplete((r, t) -> {
            busy = false;
            lastPoll = 0;
            if (t == null) {
                if (onOk != null) onOk.run();
            } else {
                Throwable root = t;
                while (root.getCause() != null) root = root.getCause();
                System.err.println("[Parlor] Crazy Eights: " + root.getMessage());
                resetSent = false;
            }
        });
    }

    private void playCard(String card, char suit) {
        if (busy || !myTurn() || !hands[mySeat].contains(card) || !playable(card)) return;
        JsonObject x = new JsonObject();
        x.addProperty("card", card);
        x.addProperty("suit", String.valueOf(suit));
        GameSounds.play("minecraft:item.book.page_turn", 1.1f, 0.9f);
        send("play", x, null);
    }

    private boolean canDraw() {
        return !busy && myTurn() && !hasPlayable() && (deck.length() >= 2 || pile.length() > 2);
    }

    private boolean mustPass() {
        return !busy && myTurn() && !hasPlayable() && deck.length() < 2 && pile.length() <= 2;
    }

    private void drawCard() {
        if (!canDraw()) return;
        GameSounds.play("minecraft:item.book.page_turn", 1.3f, 0.8f);
        send("draw", null, null);
    }

    private void pass() {
        if (!mustPass()) return;
        send("pass", null, null);
    }

    private void afterRound() {
        if (winner < 0 || countedRound == round) return;
        countedRound = round;
        if (winner == mySeat) {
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
        p.addProperty("r" + mySeat, true);
        ready[mySeat] = true;
        relay.patch(path(), p);
    }

    private void nextRound() {
        resetSent = true;
        pickCard = null;
        myReqAt = 0;
        send("next", null, null);
    }

    private void startGame() {
        if (busy || !isHost() || mode != Mode.LOBBY || playerCount() < 2) return;
        send("start", null, () -> {
            started = true;
            sawStarted = false;
            resetSent = false;
            pickCard = null;
            long now = System.currentTimeMillis();
            for (int i = 0; i < MAX; i++) {
                hbSeen[i] = -1;
                hbChanged[i] = now;
            }
            GameSounds.play("minecraft:item.book.page_turn", 1.0f, 1.0f);
            mode = Mode.PLAY;
        });
    }

    private void kick(int seat) {
        if (!isHost() || seat == mySeat || mode != Mode.LOBBY || uuids[seat].isEmpty()) return;
        String uuid = uuids[seat];
        names[seat] = "";
        uuids[seat] = "";
        JsonObject ban = new JsonObject();
        ban.addProperty(uuid, true);
        JsonObject clear = new JsonObject();
        clear.addProperty("n" + seat, "");
        clear.addProperty("u" + seat, "");
        relay.patch(BANS + code, ban).thenCompose(v -> relay.patch(path(), clear)).exceptionally(t -> {
            failNetwork(t);
            return null;
        });
        GameSounds.play("minecraft:entity.villager.no", 1f, 0.9f);
    }

    private void removeSeat(int seat) {
        if (!inGame(seat) || busy) return;
        if (ord.length() <= 2 && moves >= FORFEIT_MIN_MOVES && winner < 0 && seat != mySeat && inGame(mySeat)) {
            wins++;
            saveStats();
        }
        myReqAt = 0;
        JsonObject x = new JsonObject();
        x.addProperty("seat", seat);
        send("remove", x, null);
    }

    private void backToLobby(int clearSeat) {
        resetSent = true;
        send("lobby", null, null);
    }

    private void toLobbyLocal() {
        ord = "";
        deck = "";
        pile = "";
        for (int k = 0; k < MAX; k++) {
            hands[k] = "";
            ready[k] = false;
        }
        turn = -1;
        winner = -1;
        moves = 0;
        myReqAt = 0;
        pickCard = null;
        oppGone = false;
        started = false;
        lastJoined = playerCount();
        mode = Mode.LOBBY;
    }

    private void tick(long now) {
        if (mode != Mode.LOBBY && mode != Mode.PLAY) return;

        if (!pollInFlight && now - lastPoll >= 400) {
            lastPoll = now;
            pollInFlight = true;
            relay.get(path()).thenCompose(el -> relay.get(GAMES + code).thenCompose(g -> {
                JsonObject room = el == null || !el.isJsonObject() ? new JsonObject() : el.getAsJsonObject();
                JsonObject game = g == null || !g.isJsonObject() ? new JsonObject() : g.getAsJsonObject();
                if (!bool(game, "started")) return java.util.concurrent.CompletableFuture.completedFuture(merge(room, game, null));
                return relay.get(PRIV + code + "/" + myUuid).thenApply(p -> merge(room, game, p != null && p.isJsonObject() ? p.getAsJsonObject() : null));
            })).thenAccept(m -> {
                if (m != null) incoming = m;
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
            p.addProperty("hb" + mySeat, hbMine);
            relay.patch(path(), p);
        }

        JsonObject o = incoming;
        incoming = null;
        if (o == null) return;
        if (!o.has("game")) {
            if (oppGone) return;
            fail("The game was closed.");
            return;
        }

        {
            String mine = str(o, "u" + mySeat, "");
            if (mine.equals(myUuid)) seenSelf = true;
            else if (seenSelf && mode == Mode.LOBBY) {
                fail("You were removed from this game.", "You can't join it again.");
                return;
            }
        }

        if (mode == Mode.LOBBY) {
            adoptSeatsOnly(o);
            int count = playerCount();
            if (count > lastJoined && lastJoined > 0) GameSounds.play("minecraft:entity.experience_orb.pickup", 1.2f, 0.5f);
            lastJoined = count;
            claimHost(o);
            if (!isHost() && bool(o, "started")) {
                adopt(o);
                for (int i = 0; i < MAX; i++) {
                    hbSeen[i] = -1;
                    hbChanged[i] = now;
                }
                started = true;
                sawStarted = true;
                GameSounds.play("minecraft:item.book.page_turn", 1.0f, 1.0f);
                mode = Mode.PLAY;
            }
            return;
        }
        if (mode != Mode.PLAY || oppGone) return;

        if (!str(o, "u" + mySeat, "").equals(myUuid)) {
            if (winner < 0 && moves >= FORFEIT_MIN_MOVES && inGame(mySeat)) {
                losses++;
                saveStats();
            }
            fail("You were removed from the game", "because you went silent.");
            return;
        }
        if (bool(o, "started")) {
            sawStarted = true;
        } else if (!sawStarted) {
            return;
        } else {
            adoptSeatsOnly(o);
            toLobbyLocal();
            return;
        }
        int v = num(o, "v", 0);
        if (v >= version) {
            adopt(o);
            afterRound();
        }
        for (int k = 0; k < MAX; k++) {
            int hb = num(o, "hb" + k, 0);
            if (hb != hbSeen[k]) {
                hbSeen[k] = hb;
                hbChanged[k] = now;
            }
        }
        claimHost(o);
        if (!ord.isEmpty() && !inGame(mySeat) && winner < 0) {
            if (moves >= FORFEIT_MIN_MOVES) {
                losses++;
                saveStats();
            }
            fail("You were removed from the game", "because you went silent.");
            return;
        }
        if (isHost() && winner < 0) {
            for (int k = 0; k < MAX; k++) {
                if (k != mySeat && inGame(k) && str(o, "u" + k, "").isEmpty()) {
                    removeSeat(k);
                    return;
                }
            }
        }
        if (winner >= 0) myReqAt = 0;
        if (myReqAt > 0) {
            if (turn != myReqTarget || winner >= 0) {
                myReqAt = 0;
            } else if (eaN == myReq) {
                myReqAt = 0;
                hbChanged[myReqTarget] = now;
                JsonObject c = new JsonObject();
                c.addProperty("er", 0);
                relay.patch(path(), c);
            } else if (now - myReqAt > SILENT_ANSWER_MS) {
                int target = myReqTarget;
                removeSeat(target);
                return;
            }
        }
        if (winner < 0) resetSent = false;
        if (isHost() && winner >= 0 && !resetSent && playerCount() < 2) {
            backToLobby(-1);
            return;
        }
        if (isHost() && winner >= 0 && !resetSent) {
            boolean all = true;
            for (int k = 0; k < MAX; k++) if (!names[k].isEmpty() && !ready[k]) all = false;
            if (all) nextRound();
        }
    }

    private static final String[] SERVER_KEYS = {"ord", "dk", "dc", "ws", "turn", "winner", "mv", "v", "round", "started", "h0", "h1", "h2", "h3", "h4", "h5", "h6", "h7"};

    private JsonObject merge(JsonObject room, JsonObject game, JsonObject priv) {
        JsonObject o = room.deepCopy();
        for (String k : SERVER_KEYS) o.remove(k);
        for (var e : game.entrySet()) if (!e.getKey().equals("game")) o.add(e.getKey(), e.getValue());
        if (bool(game, "started")) {
            if (priv == null || num(priv, "v", 0) < num(game, "v", 0)) return null;
            o.addProperty("h" + mySeat, str(priv, "h", ""));
        }
        return o;
    }

    private void adoptSeatsOnly(JsonObject o) {
        for (int k = 0; k < MAX; k++) {
            names[k] = str(o, "n" + k, "");
            uuids[k] = str(o, "u" + k, "");
            joined[k] = lng(o, "jo" + k);
        }
        computeHost();
    }

    private static final long SILENT_AFTER_MS = 45000;
    private static final long SILENT_ANSWER_MS = 20000;
    private int erN;
    private int erBy = -1;
    private int erT = -1;
    private int eaN;
    private int myReq;
    private int myReqTarget = -1;
    private long myReqAt;
    private int answeredReq;

    private void drawSilent(GuiGraphicsExtractor g, int mouseX, int mouseY, boolean clicked, int y) {
        if (mode != Mode.PLAY || winner >= 0 || oppGone || !inGame(mySeat)) return;
        long now = System.currentTimeMillis();
        if (erN != 0 && erT == mySeat && erN != answeredReq) {
            String label = "Others want to remove you - I'm here!";
            int w = this.font.width(label) + 16;
            if (button(g, (this.width - w) / 2, y, w, 16, label, mouseX, mouseY) && clicked) {
                answeredReq = erN;
                JsonObject p = new JsonObject();
                p.addProperty("ea", erN);
                relay.patch(path(), p);
            }
        } else if (myReqAt > 0) {
            long left = Math.max(0, (SILENT_ANSWER_MS - (now - myReqAt) + 999) / 1000);
            String t = "Waiting for " + names[myReqTarget] + " to respond... " + left + "s";
            g.text(this.font, t, (this.width - this.font.width(t)) / 2, y + 4, 0xFFFFAA00, true);
        } else if (turn >= 0 && turn != mySeat && inGame(turn) && now - hbChanged[turn] > SILENT_AFTER_MS && moves >= FORFEIT_MIN_MOVES) {
            String label = names[turn] + " is silent. Remove them?";
            int w = this.font.width(label) + 16;
            if (button(g, (this.width - w) / 2, y, w, 16, label, mouseX, mouseY) && clicked) {
                myReq = 1 + (int) (now % 1000000);
                myReqAt = now;
                myReqTarget = turn;
                JsonObject p = new JsonObject();
                p.addProperty("er", myReq);
                p.addProperty("erBy", mySeat);
                p.addProperty("erT", turn);
                relay.patch(path(), p);
            }
        }
    }

    private void declareForfeitWin() {
        oppGone = true;
        winner = mySeat;
        afterRound();
    }

    private void leaveAfterForfeit() {
        oppGone = false;
        code = "";
        mode = Mode.MENU;
    }

    private void loadStats() {
        String t = GameStore.loadText(STATS_FILE);
        if (t == null) return;
        try {
            String[] p = t.trim().split("\\s+");
            wins = Integer.parseInt(p[0]);
            losses = Integer.parseInt(p[1]);
        } catch (Exception e) {
            wins = losses = 0;
        }
    }

    private void saveStats() {
        GameStore.saveText(STATS_FILE, wins + " " + losses + " 0\n");
    }

    @Override
    public void onClose() {
        if (relay != null && mode == Mode.PLAY && winner < 0 && !oppGone && inGame(mySeat) && moves >= FORFEIT_MIN_MOVES) {
            losses++;
            saveStats();
        }
        if (relay != null && !code.isEmpty()) {
            if (mode == Mode.CONNECTING && mySeat == 0) {
                relay.delete(BANS + code).whenComplete((v, t) -> relay.delete(path()));
            } else if (mode == Mode.LOBBY || mode == Mode.PLAY) {
                int heir = -1;
                for (int k = 0; k < MAX; k++) {
                    if (k != mySeat && !names[k].isEmpty() && (heir < 0 || joined[k] < joined[heir])) heir = k;
                }
                if (isHost() && heir < 0) {
                    relay.delete(BANS + code).whenComplete((v, t) -> relay.delete(path()));
                } else {
                    JsonObject p = new JsonObject();
                    p.addProperty("n" + mySeat, "");
                    p.addProperty("u" + mySeat, "");
                    if (isHost()) {
                        p.addProperty("host", names[heir]);
                        p.addProperty("hostUuid", uuids[heir]);
                        p.addProperty("hs", heir);
                    }
                    relay.patch(path(), p);
                }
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
        int cx = left + INNER_W / 2;

        boolean click = Keys.mouseDown(Keys.MOUSE_LEFT);
        boolean clicked = inited && click && !prevClick;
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
        boolean finished = m == Mode.PLAY && winner >= 0;
        boolean wantRematch = rematchGate.shouldRestart(finished);
        if (errorGate.shouldRestart(m == Mode.ERROR)) {
            mode = Mode.MENU;
            m = Mode.MENU;
            error = new String[]{};
        }
        if (wantRematch && oppGone) leaveAfterForfeit();
        else if (wantRematch && !ready[mySeat]) sendRematch();

        String controls = switch (m) {
            case PLAY -> moves >= FORFEIT_MIN_MOVES ? "Esc: Leave (counts as a loss)" : "Esc: Leave";
            case ENTER_CODE -> "Type The Room Code     Enter: Join     Esc: Quit";
            default -> "Esc: Quit";
        };
        g.text(this.font, controls, (this.width - this.font.width(controls)) / 2, 15, 0xFFFFFFFF, true);

        if (m != Mode.PLAY) tile(g, STONE, left, top, INNER_W, INNER_H);

        switch (m) {
            case MENU -> {
                if (button(g, cx - 60, top + 46, 120, 20, "Host A Game", mouseX, mouseY) && clicked) startHost();
                if (button(g, cx - 60, top + 74, 120, 20, "Join A Game", mouseX, mouseY) && clicked) {
                    typed.setLength(0);
                    mode = Mode.ENTER_CODE;
                }
                center(g, "/parlor join CODE", cx, top + 106, 0xFFFFFFFF);
                center(g, "2 to 8 players", cx, top + 122, 0xFFAAAAAA);
            }
            case ENTER_CODE -> {
                center(g, "Enter the room code", cx, top + 26, 0xFFFFFFFF);
                for (int k = Keys.A; k <= Keys.Z && typed.length() < CODE_LEN; k++) {
                    if (keyPressed[k]) typed.append((char) ('A' + (k - Keys.A)));
                }
                for (int k = Keys.NUM_0; k <= Keys.NUM_9 && typed.length() < CODE_LEN; k++) {
                    if (keyPressed[k]) typed.append((char) ('0' + (k - Keys.NUM_0)));
                }
                if ((keyPressed[Keys.BACKSPACE] || keyPressed[Keys.DELETE]) && typed.length() > 0) typed.setLength(typed.length() - 1);
                drawCode(g, typed.toString(), cx, top + 44);
                if ((keyPressed[Keys.ENTER] || keyPressed[Keys.KP_ENTER]) && typed.length() == CODE_LEN) startJoin(typed.toString(), 0);
                if (button(g, cx - 60, top + 84, 120, 20, "Join", mouseX, mouseY) && clicked && typed.length() == CODE_LEN) startJoin(typed.toString(), 0);
                if (button(g, cx - 60, top + 110, 120, 20, "Back", mouseX, mouseY) && clicked) mode = Mode.MENU;
            }
            case CONNECTING -> center(g, "Connecting...", cx, top + 70, 0xFFFFFFFF);
            case LOBBY -> drawLobby(g, left, top, cx, mouseX, mouseY, clicked);
            case ERROR -> {
                List<String> lines = new ArrayList<>();
                for (String l : error) lines.addAll(wrap(l, INNER_W - 12));
                int y = top + 20;
                for (String l : lines) {
                    center(g, l, cx, y, 0xFFFF5555);
                    y += 11;
                }
                center(g, "Click or press any key to go back", cx, Math.max(y + 12, top + INNER_H - 24), 0xFFFFFFFF);
            }
            case PLAY -> drawTable(g, left, top, cx, mouseX, mouseY, clicked);
        }

        WormScreen.frame(g, wx, wy, ww, wh);
        g.text(this.font, "Crazy Eights", wx + 8, wy + 6, 0xFF404040, false);

        if (m == Mode.PLAY) {
            if (finished) {
                boolean mineWon = winner == mySeat;
                String title = oppGone ? "Host left - you win!" : mineWon ? "You win!" : names[winner] + " wins!";
                int color = mineWon || oppGone ? 0xFF55FF55 : 0xFFFF5555;
                String sub = oppGone ? "Press any key to continue" : ready[mySeat] ? "Waiting for the others..." : "Press any key for a rematch";
                banner(g, cx, top + 76, title, sub, color);
            }
            String status;
            int sc = 0xFFFFFFFF;
            if (finished) {
                status = "Round over";
            } else if (turn == mySeat) {
                status = "Your turn";
                sc = 0xFF55FF55;
            } else if (turn >= 0) {
                status = names[turn] + "'s turn";
            } else {
                status = "";
            }
            if (!finished && turn >= 0 && turn != mySeat && now - hbChanged[turn] > 20000) {
                status = names[turn] + " not responding...";
                sc = 0xFFFFAA00;
            }
            g.text(this.font, status, (this.width - this.font.width(status)) / 2, wy + wh + 3, sc, true);
            String info = "Players: " + ord.length() + "   Round " + round;
            g.text(this.font, info, (this.width - this.font.width(info)) / 2, wy + wh + 14, 0xFFAAAAAA, true);
        }
        String stats = "Wins: " + wins + "   Losses: " + losses;
        g.text(this.font, stats, (this.width - this.font.width(stats)) / 2, wy + wh + (m == Mode.PLAY ? 25 : 3), 0xFFFFFFFF, true);
        drawSilent(g, mouseX, mouseY, clicked, wy + wh + 37);
    }

    private void drawLobby(GuiGraphicsExtractor g, int left, int top, int cx, int mouseX, int mouseY, boolean clicked) {
        center(g, "Room code", cx, top + 3, 0xFFFFFFFF);
        drawCode(g, code, cx, top + 14);
        boolean host = isHost();
        String hoverKick = null;
        for (int k = 0; k < MAX; k++) {
            int col = k / 4;
            int row = k % 4;
            int x = left + 6 + col * 130;
            int y = top + 38 + row * 16;
            boolean taken = !names[k].isEmpty();
            PlayerHead.draw(g, taken ? uuids[k] : "", x, y, 14);
            if (taken) {
                String label = names[k] + (k == hostSeat ? " (Host)" : "");
                g.text(this.font, fit(label, 100), x + 18, y + 3, k == mySeat ? 0xFFFFFF55 : 0xFFFFFFFF, true);
                boolean over = host && k != mySeat && mouseX >= x && mouseX < x + 14 && mouseY >= y && mouseY < y + 14;
                GameCursor.hand(over);
                if (over) {
                    g.fill(x, y, x + 14, y + 14, 0x70FF2020);
                    hoverKick = names[k];
                    if (clicked) kick(k);
                }
            } else {
                g.text(this.font, "Waiting...", x + 18, y + 3, 0xFF8A8A8A, true);
            }
        }
        if (host) {
            center(g, hoverKick != null ? "Click the head to kick " + hoverKick : "Click a head to kick that player", cx, top + 104, hoverKick != null ? 0xFFFF5555 : 0xFFAAAAAA);
            boolean ok = playerCount() >= 2;
            if (ok) {
                if (button(g, cx - 60, top + 116, 120, 18, "Start Game (" + playerCount() + ")", mouseX, mouseY) && clicked) startGame();
            } else {
                g.blitSprite(RenderPipelines.GUI_TEXTURED, BUTTON_OFF, cx - 60, top + 116, 120, 18);
                center(g, "Need 2+ players", cx, top + 121, 0xFFA0A0A0);
            }
            JoinHint.draw(g, code, cx, top + 150, mouseX, mouseY, clicked);
        } else {
            center(g, "Waiting for the host to start...", cx, top + 124, 0xFFFFFF55);
        }
    }

    private String fit(String s, int px) {
        if (this.font.width(s) <= px) return s;
        while (s.length() > 1 && this.font.width(s + "..") > px) s = s.substring(0, s.length() - 1);
        return s + "..";
    }

    private void drawTable(GuiGraphicsExtractor g, int left, int top, int cx, int mouseX, int mouseY, boolean clicked) {
        g.fill(left, top, left + INNER_W, top + INNER_H, 0xFF1D6B3C);

        List<Integer> opp = new ArrayList<>();
        int idx = ord.indexOf((char) ('0' + mySeat));
        for (int i = 1; i < ord.length(); i++) opp.add(ord.charAt(((idx < 0 ? 0 : idx) + i) % ord.length()) - '0');
        int perRow = opp.size() <= 4 ? Math.max(1, opp.size()) : 4;
        for (int i = 0; i < opp.size(); i++) {
            int seat = opp.get(i);
            int row = i / perRow;
            int inRow = Math.min(perRow, opp.size() - row * perRow);
            int pw = 62;
            int x = cx - (inRow * (pw + 2) - 2) / 2 + (i % perRow) * (pw + 2);
            int y = top + 5 + row * 26;
            boolean active = seat == turn && winner < 0;
            boolean won = seat == winner;
            g.fill(x, y, x + pw, y + 23, won ? 0xFF55FF55 : active ? 0xFFFFD34D : 0xFF0A2A17);
            g.fill(x + 1, y + 1, x + pw - 1, y + 22, 0xFF14502B);
            PlayerHead.draw(g, uuids[seat], x + 3, y + 3, 12);
            g.text(this.font, fit(names[seat], pw - 20), x + 18, y + 3, 0xFFFFFFFF, true);
            int n = hands[seat].length() / 2;
            g.text(this.font, n + (n == 1 ? " card" : " cards"), x + 18, y + 13, n == 1 ? 0xFFFF5555 : 0xFFDDDDDD, true);
        }

        int py = top + 60;
        int dx = cx - 40;
        int tx = cx + 6;
        boolean canDraw = canDraw() && pickCard == null;
        boolean overDeck = mouseX >= dx && mouseX < dx + CW && mouseY >= py && mouseY < py + CH;
        card(g, dx, py, deck.length() >= 2 || pile.length() > 2 ? null : "");
        if (canDraw && overDeck) g.fill(dx, py, dx + CW, py + CH, 0x40FFFFFF);
        if (canDraw) g.fill(dx - 1, py - 1, dx + CW + 1, py, 0xFFFFD34D);
        GameCursor.hand(canDraw && overDeck);
        if (canDraw && overDeck && clicked) drawCard();
        int deckCount = deck.length() / 2;
        center(g, deckCount + "", dx + CW / 2, py + CH + 3, 0xFFDDDDDD);
        String top8 = topCard();
        if (!top8.isEmpty()) card(g, tx, py, top8);
        if (!top8.isEmpty() && suitOf(top8) != wantSuit) {
            suit(g, cx + 40, py + 9, wantSuit, wantSuit == 'H' || wantSuit == 'D' ? 0xFFFF6B6B : 0xFFFFFFFF, 2);
        }
        if (mustPass() && pickCard == null) {
            if (button(g, cx + 62, py + 8, 44, 16, "Pass", mouseX, mouseY) && clicked) pass();
        }

        List<String> sh = sortedHand();
        int n = sh.size();
        int step = n <= 1 ? 0 : Math.min(18, (INNER_W - 8 - CW) / (n - 1));
        int total = CW + step * Math.max(0, n - 1);
        int x0 = left + (INNER_W - total) / 2;
        int baseY = top + 122;
        boolean mine = myTurn() && pickCard == null;
        int hover = -1;
        for (int i = n - 1; i >= 0 && hover < 0; i--) {
            int cxI = x0 + i * step;
            int w = i == n - 1 ? CW : step;
            boolean raised = mine && playable(sh.get(i));
            int cy = baseY - (raised ? 8 : 0);
            if (mouseX >= cxI && mouseX < cxI + w && mouseY >= cy && mouseY < cy + CH + (raised ? 8 : 0)) hover = i;
        }
        for (int i = 0; i < n; i++) {
            String c = sh.get(i);
            boolean ok = playable(c);
            boolean raised = mine && ok;
            int cy = baseY - (raised ? 8 : 0) - (i == hover && raised ? 3 : 0);
            card(g, x0 + i * step, cy, c);
            if (myTurn() && !ok) g.fill(x0 + i * step, cy, x0 + i * step + CW, cy + CH, 0x70000000);
        }
        boolean justPicked = false;
        GameCursor.hand(hover >= 0 && mine && playable(sh.get(hover)));
        if (hover >= 0 && mine && clicked) {
            String c = sh.get(hover);
            if (playable(c)) {
                if (rank(c) == '8') {
                    pickCard = c;
                    justPicked = true;
                } else {
                    playCard(c, suitOf(c));
                }
            }
        }

        if (pickCard != null) {
            g.fill(cx - 78, top + 54, cx + 78, top + 98, 0xF0000000);
            center(g, "Choose a suit", cx, top + 58, 0xFFFFFFFF);
            for (int i = 0; i < 4; i++) {
                int bx = cx - 70 + i * 36;
                int by = top + 70;
                boolean over = mouseX >= bx && mouseX < bx + 32 && mouseY >= by && mouseY < by + 20;
                GameCursor.hand(over);
                char su = SUITS.charAt(i);
                g.fill(bx, by, bx + 32, by + 20, over ? 0xFFEEEEEE : 0xFFCCCCCC);
                suit(g, bx + 9, by + 3, su, su == 'H' || su == 'D' ? 0xFFC62828 : 0xFF1A1A1A, 2);
                if (over && clicked) {
                    String c = pickCard;
                    pickCard = null;
                    playCard(c, su);
                }
            }
            if (clicked && !justPicked && !(mouseX >= cx - 78 && mouseX < cx + 78 && mouseY >= top + 54 && mouseY < top + 98)) pickCard = null;
        }
        if (!myTurn()) pickCard = null;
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
        if (c != null && c.isEmpty()) {
            g.fill(x - 1, y - 1, x + CW + 1, y + CH + 1, 0xFF0F3A20);
            g.fill(x, y, x + CW, y + CH, 0xFF1A5C34);
            return;
        }
        g.fill(x - 1, y - 1, x + CW + 1, y + CH + 1, 0xFF111111);
        if (c == null) {
            g.fill(x, y, x + CW, y + CH, 0xFF2B3F9E);
            g.fill(x + 2, y + 2, x + CW - 2, y + CH - 2, 0xFF6E86E8);
            g.fill(x + 3, y + 3, x + CW - 3, y + CH - 3, 0xFF2B3F9E);
            g.fill(x + 6, y + 10, x + CW - 6, y + CH - 10, 0xFF6E86E8);
            return;
        }
        g.fill(x, y, x + CW, y + CH, 0xFFF5F2E8);
        char su = suitOf(c);
        int col = su == 'H' || su == 'D' ? 0xFFC62828 : 0xFF1A1A1A;
        g.text(this.font, rank(c) == 'T' ? "10" : String.valueOf(rank(c)), x + 2, y + 2, col, false);
        suit(g, x + (CW - 14) / 2, y + 15, su, col, 2);
    }

    private static void tile(GuiGraphicsExtractor g, Identifier tex, int x, int y, int w, int h) {
        for (int ty = 0; ty < h; ty += 16) {
            for (int tx = 0; tx < w; tx += 16) {
                g.blit(RenderPipelines.GUI_TEXTURED, tex, x + tx, y + ty, 0f, 0f, Math.min(16, w - tx), Math.min(16, h - ty), 16, 16);
            }
        }
    }

    private static final int OUTLINE = WormScreen.LINE;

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
