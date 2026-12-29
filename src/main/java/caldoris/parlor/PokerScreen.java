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

public class PokerScreen extends Screen {
    private enum Mode { MENU, ENTER_CODE, CONNECTING, LOBBY, PLAY, ERROR }

    private static final int MAX = 8;
    private static final int INNER_W = 264;
    private static final int INNER_H = 204;
    private static final int START_STACK = 500;
    private static final int SB = 10;
    private static final int BB = 20;
    private static final long NEXT_HAND_MS = 7000;
    private static final int CW = 22;
    private static final int CH = 32;
    private static final Identifier BUTTON = Identifier.withDefaultNamespace("widget/button");
    private static final Identifier BUTTON_HI = Identifier.withDefaultNamespace("widget/button_highlighted");
    private static final Identifier BUTTON_OFF = Identifier.withDefaultNamespace("widget/button_disabled");

    private static final String ROOMS = "parlor-rooms/";
    private static final String BANS = "parlor-bans/";
    private static final String GAMES = "parlor-games/";
    private static final String PRIV = "parlor-priv/";
    private static final String GAME_ID = "poker";
    private static final String STATS_FILE = "poker-stats.txt";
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
    private String board = "";
    private final int[] stacks = new int[MAX];
    private final int[] bets = new int[MAX];
    private final int[] tot = new int[MAX];
    private final char[] st = new char[MAX];
    private final boolean[] acted = new boolean[MAX];
    private int dealer = -1;
    private int turn = -1;
    private int stage = 4;
    private int curBet;
    private int minRaise = BB;
    private int handNo;
    private boolean showdown;
    private String winText = "";
    private int winner = -1;
    private int moves;
    private int round = 1;
    private int version;
    private boolean resetSent;
    private volatile boolean busy;
    private int countedRound;
    private volatile int bankChips = -1;
    private volatile String bankNote = "";
    private volatile String bankErr;
    private volatile String rematchErr = "";
    private int raiseTo;
    private int raiseFor = -1;
    private long handEndSeen;
    private int prevStage = 4;
    private boolean[] keys = new boolean[Keys.LAST + 1];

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
    private int lastJoined;

    public PokerScreen(String action, String joinCode) {
        super(Component.literal("Poker"));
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

    private static String rootMessage(Throwable t) {
        Throwable root = t;
        while (root.getCause() != null) root = root.getCause();
        return String.valueOf(root.getMessage());
    }

    private java.util.concurrent.CompletableFuture<JsonObject> buyIn(String room) {
        return BankClient.poker("buyin", room).thenApply(r -> {
            bankChips = num(r, "chips", bankChips);
            return r;
        }).exceptionally(t -> {
            bankErr = rootMessage(t);
            throw new java.util.concurrent.CompletionException(t);
        });
    }

    private java.util.concurrent.CompletableFuture<Void> cashOut(boolean announce) {
        if (code.isEmpty()) return java.util.concurrent.CompletableFuture.completedFuture(null);
        return BankClient.poker("cashout", code).handle((r, t) -> {
            if (r != null) {
                bankChips = num(r, "chips", bankChips);
                int paid = num(r, "paid", 0);
                if (announce && paid > 0) bankNote = "Banked " + paid + " chips";
            }
            return null;
        });
    }

    private void startHost() {
        bankErr = null;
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
            buyIn(candidate).thenRun(() -> createRoom()).exceptionally(t -> {
                fail("Couldn't sit at the table.", bankErr == null ? rootMessage(t) : bankErr);
                return null;
            });
        }).exceptionally(t -> {
            failNetwork(t);
            return null;
        });
    }

    private void createRoom() {
        {
            JsonObject doc = new JsonObject();
            doc.addProperty("game", "poker");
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
                cashOut(false);
                failNetwork(t);
                return null;
            });
        }
    }

    private void startJoin(String roomCode, int attempt) {
        code = roomCode;
        bankErr = null;
        resetState();
        mode = Mode.CONNECTING;
        relay.get(BANS + roomCode + "/" + myUuid).thenCompose(ban -> {
            if (ban != null && !ban.isJsonNull()) {
                cashOut(false);
                fail("You were removed from this game", "and can't join it again.");
                return java.util.concurrent.CompletableFuture.<Void>completedFuture(null);
            }
            return relay.get(path()).thenCompose(el -> {
                if (el == null || !el.isJsonObject()) {
                    fail("No game found with code " + roomCode + ".", "Check the code and try again.");
                    return java.util.concurrent.CompletableFuture.<Void>completedFuture(null);
                }
                JsonObject o = el.getAsJsonObject();
                if (!"poker".equals(str(o, "game", ""))) {
                    fail("That room isn't a Poker game.");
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
                return buyIn(roomCode).thenCompose(r -> relay.patch(path(), p)).thenRun(() -> {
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
            if (bankErr != null) {
                fail("Couldn't sit at the table.", bankErr);
            } else if (attempt < 3 && rootMessage(t).contains("401")) {
                startJoin(roomCode, attempt + 1);
            } else {
                cashOut(false);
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
        board = "";
        turn = -1;
        winner = -1;
        moves = 0;
        round = 1;
        version = 0;
        resetSent = false;
        countedRound = 0;
        hbMine = 0;
        oppGone = false;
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
        String sts = str(o, "st", "");
        String acs = str(o, "ac", "");
        for (int k = 0; k < MAX; k++) {
            ready[k] = bool(o, "r" + k);
            hands[k] = str(o, "h" + k, "");
            stacks[k] = num(o, "s" + k, 0);
            bets[k] = num(o, "b" + k, 0);
            tot[k] = num(o, "t" + k, 0);
            st[k] = k < sts.length() ? sts.charAt(k) : 'o';
            acted[k] = k < acs.length() && acs.charAt(k) == '1';
        }
        ord = str(o, "ord", "");
        board = str(o, "bd", "");
        dealer = num(o, "dl", -1);
        turn = num(o, "turn", -1);
        stage = num(o, "stg", 4);
        curBet = num(o, "cb", 0);
        minRaise = num(o, "mr", BB);
        handNo = num(o, "hn", 0);
        showdown = bool(o, "sd");
        winText = str(o, "win", "");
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

    private void send(String action, JsonObject extra, Runnable onOk) {
        if (busy) return;
        busy = true;
        BankClient.game(GAME_ID, action, code, extra).whenComplete((r, t) -> {
            busy = false;
            lastPoll = 0;
            if (t == null) {
                if (onOk != null) onOk.run();
            } else {
                System.err.println("[Parlor] Poker: " + rootMessage(t));
                resetSent = false;
            }
        });
    }

    private static char rank(String card) {
        return card.charAt(0);
    }

    private static char suitOf(String card) {
        return card.charAt(1);
    }

    private static int val(char r) {
        return r == 'A' ? 14 : r == 'K' ? 13 : r == 'Q' ? 12 : r == 'J' ? 11 : r == 'T' ? 10 : r - '0';
    }

    private static long score5(String[] c) {
        int[] r = new int[5];
        boolean flush = true;
        for (int i = 0; i < 5; i++) {
            r[i] = val(rank(c[i]));
            if (suitOf(c[i]) != suitOf(c[0])) flush = false;
        }
        int[] cnt = new int[15];
        for (int x : r) cnt[x]++;
        List<int[]> groups = new ArrayList<>();
        for (int x = 14; x >= 2; x--) if (cnt[x] > 0) groups.add(new int[]{cnt[x], x});
        groups.sort((a, b) -> a[0] != b[0] ? b[0] - a[0] : b[1] - a[1]);
        int high = 0;
        boolean straight = false;
        if (groups.size() == 5) {
            int max = groups.get(0)[1];
            int min = groups.get(4)[1];
            if (max - min == 4) {
                straight = true;
                high = max;
            } else if (max == 14 && groups.get(1)[1] == 5 && min == 2) {
                straight = true;
                high = 5;
            }
        }
        int cat;
        if (straight && flush) cat = 8;
        else if (groups.get(0)[0] == 4) cat = 7;
        else if (groups.get(0)[0] == 3 && groups.get(1)[0] == 2) cat = 6;
        else if (flush) cat = 5;
        else if (straight) cat = 4;
        else if (groups.get(0)[0] == 3) cat = 3;
        else if (groups.get(0)[0] == 2 && groups.get(1)[0] == 2) cat = 2;
        else if (groups.get(0)[0] == 2) cat = 1;
        else cat = 0;
        long tb = 0;
        if (straight) {
            tb = high;
        } else {
            for (int[] gr : groups) tb = tb * 15 + gr[1];
        }
        return ((long) cat << 40) | tb;
    }

    private static long bestScore(String cards) {
        int n = cards.length() / 2;
        if (n < 5) return -1;
        String[] c = new String[n];
        for (int i = 0; i < n; i++) c[i] = cards.substring(2 * i, 2 * i + 2);
        long best = -1;
        for (int mask = 0; mask < (1 << n); mask++) {
            if (Integer.bitCount(mask) != 5) continue;
            String[] pick = new String[5];
            int k = 0;
            for (int i = 0; i < n; i++) if ((mask >> i & 1) != 0) pick[k++] = c[i];
            best = Math.max(best, score5(pick));
        }
        return best;
    }

    private static String handName(long score) {
        int cat = (int) (score >> 40);
        long tb = score & ((1L << 40) - 1);
        return switch (cat) {
            case 8 -> tb == 14 ? "Royal flush" : "Straight flush";
            case 7 -> "Four of a kind";
            case 6 -> "Full house";
            case 5 -> "Flush";
            case 4 -> "Straight";
            case 3 -> "Three of a kind";
            case 2 -> "Two pair";
            case 1 -> "Pair";
            default -> "High card";
        };
    }

    private boolean inGame(int seat) {
        return ord.indexOf((char) ('0' + seat)) >= 0;
    }

    private int ordNext(int seat) {
        int idx = ord.indexOf((char) ('0' + seat));
        if (idx < 0 || ord.isEmpty()) return -1;
        return ord.charAt((idx + 1) % ord.length()) - '0';
    }

    private int ordPrev(int seat) {
        int idx = ord.indexOf((char) ('0' + seat));
        if (idx < 0 || ord.isEmpty()) return -1;
        return ord.charAt((idx - 1 + ord.length()) % ord.length()) - '0';
    }

    private int playerCount() {
        int n = 0;
        for (int i = 0; i < MAX; i++) if (!names[i].isEmpty()) n++;
        return n;
    }

    private int playersWithChips() {
        int n = 0;
        for (int i = 0; i < ord.length(); i++) if (stacks[ord.charAt(i) - '0'] > 0) n++;
        return n;
    }

    private boolean live(int seat) {
        return st[seat] == 'a' || st[seat] == 'A';
    }

    private int pot() {
        int p = 0;
        for (int k = 0; k < MAX; k++) p += tot[k];
        return p;
    }

    private boolean myTurn() {
        return mode == Mode.PLAY && winner < 0 && stage < 4 && turn == mySeat && inGame(mySeat) && st[mySeat] == 'a' && !oppGone;
    }

    private int callAmount(int seat) {
        return Math.max(0, curBet - bets[seat]);
    }

    private int maxRaiseTo(int seat) {
        return bets[seat] + stacks[seat];
    }

    private int minRaiseTo(int seat) {
        int base = curBet == 0 ? BB : curBet + minRaise;
        return Math.min(base, maxRaiseTo(seat));
    }

    private void act(char kind, int to) {
        if (busy || !myTurn()) return;
        JsonObject x = new JsonObject();
        x.addProperty("kind", String.valueOf(kind));
        x.addProperty("to", to);
        if (kind == 'F') GameSounds.play("minecraft:item.book.page_turn", 0.8f, 0.8f);
        else if (kind == 'C') GameSounds.play("minecraft:block.stone_button.click_on", 1.5f, 0.6f);
        else GameSounds.play("minecraft:entity.experience_orb.pickup", 1.4f, 0.5f);
        send("act", x, null);
    }

    private void afterRound() {
        if (winner < 0 || countedRound == round) return;
        countedRound = round;
        bankNote = "";
        cashOut(true);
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
        if (rematchBusy) return;
        rematchBusy = true;
        rematchErr = "";
        bankErr = null;
        buyIn(code).thenCompose(r -> {
            JsonObject p = new JsonObject();
            p.addProperty("r" + mySeat, true);
            ready[mySeat] = true;
            bankNote = "";
            return relay.patch(path(), p);
        }).whenComplete((v, t) -> {
            rematchBusy = false;
            if (t != null) rematchErr = bankErr != null ? bankErr : "Couldn't reach the bank.";
        });
    }

    private volatile boolean rematchBusy;

    private void nextMatch() {
        resetSent = true;
        myReqAt = 0;
        send("next", null, null);
    }

    private void nextHand() {
        GameSounds.play("minecraft:item.book.page_turn", 1.0f, 1.0f);
        send("nexthand", null, null);
    }

    private void startGame() {
        if (busy || !isHost() || mode != Mode.LOBBY || playerCount() < 2) return;
        send("start", null, () -> {
            started = true;
            sawStarted = false;
            resetSent = false;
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

    private void sitBackDown() {
        if (code.isEmpty() || mode != Mode.LOBBY) return;
        bankErr = null;
        buyIn(code).exceptionally(t -> {
            fail("Couldn't sit back down.", bankErr == null ? rootMessage(t) : bankErr);
            return null;
        });
    }

    private void toLobbyLocal() {
        ord = "";
        deck = "";
        board = "";
        for (int k = 0; k < MAX; k++) {
            hands[k] = "";
            ready[k] = false;
        }
        turn = -1;
        winner = -1;
        moves = 0;
        myReqAt = 0;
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
            cashOut(false);
            fail("The game was closed.");
            return;
        }

        {
            String mine = str(o, "u" + mySeat, "");
            if (mine.equals(myUuid)) seenSelf = true;
            else if (seenSelf && mode == Mode.LOBBY) {
                cashOut(false);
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
            cashOut(false);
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
            sitBackDown();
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
            cashOut(false);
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
        if (stage == 4 && prevStage != 4) handEndSeen = now;
        prevStage = stage;
        if (isHost() && winner < 0 && stage == 4 && handNo > 0) {
            if (playersWithChips() <= 1) {
                send("finish", null, null);
                return;
            }
            if (now - handEndSeen > NEXT_HAND_MS) {
                nextHand();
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
            if (all) nextMatch();
        }
    }

    private static final String[] SERVER_KEYS = {"ord", "dk", "dc", "bd", "dl", "turn", "stg", "cb", "mr", "hn", "sd", "win", "winner", "mv", "round", "v", "started", "st", "ac",
            "h0", "h1", "h2", "h3", "h4", "h5", "h6", "h7", "s0", "s1", "s2", "s3", "s4", "s5", "s6", "s7",
            "b0", "b1", "b2", "b3", "b4", "b5", "b6", "b7", "t0", "t1", "t2", "t3", "t4", "t5", "t6", "t7"};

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
            final String room = code;
            final int seat = mySeat;
            final Mode leaving = mode;
            final boolean wasHost = isHost();
            int heirSeat = -1;
            for (int k = 0; k < MAX; k++) {
                if (k != seat && !names[k].isEmpty() && (heirSeat < 0 || joined[k] < joined[heirSeat])) heirSeat = k;
            }
            final int heir = heirSeat;
            final String heirName = heir >= 0 ? names[heir] : "";
            final String heirUuid = heir >= 0 ? uuids[heir] : "";
            cashOut(false).whenComplete((v0, t0) -> {
                if (leaving == Mode.CONNECTING && seat == 0) {
                    relay.delete(BANS + room).whenComplete((v, t) -> relay.delete(ROOMS + room));
                } else if (leaving == Mode.LOBBY || leaving == Mode.PLAY) {
                    if (wasHost && heir < 0) {
                        relay.delete(BANS + room).whenComplete((v, t) -> relay.delete(ROOMS + room));
                    } else {
                        JsonObject p = new JsonObject();
                        p.addProperty("n" + seat, "");
                        p.addProperty("u" + seat, "");
                        if (wasHost) {
                            p.addProperty("host", heirName);
                            p.addProperty("hostUuid", heirUuid);
                            p.addProperty("hs", heir);
                        }
                        relay.patch(ROOMS + room, p);
                    }
                }
            });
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
        g.text(this.font, "Poker", wx + 8, wy + 6, 0xFF404040, false);
        if (bankChips >= 0) {
            String bank = "Bank: " + bankChips;
            g.text(this.font, bank, wx + ww - 8 - this.font.width(bank), wy + 6, 0xFF404040, false);
        }

        if (m == Mode.PLAY) {
            if (finished) {
                boolean mineWon = winner == mySeat;
                String title = oppGone ? "Host left - you win!" : mineWon ? "You win!" : names[winner] + " wins!";
                int color = mineWon || oppGone ? 0xFF55FF55 : 0xFFFF5555;
                String sub = oppGone ? "Press any key to continue" : ready[mySeat] ? "Waiting for the others..." : "Press any key for a rematch";
                banner(g, cx, top + 86, title, sub, color);
                if (!rematchErr.isEmpty()) center(g, fit(rematchErr, INNER_W - 8), cx, top + 118, 0xFFFF5555);
                else if (!bankNote.isEmpty()) center(g, bankNote, cx, top + 118, 0xFFFFD34D);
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
            String info = "Hand " + handNo + "   Blinds " + SB + "/" + BB;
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
            center(g, "Buy-in: " + START_STACK + " chips", cx, top + 140, 0xFFAAAAAA);
        }
    }

    private String fit(String s, int px) {
        if (this.font.width(s) <= px) return s;
        while (s.length() > 1 && this.font.width(s + "..") > px) s = s.substring(0, s.length() - 1);
        return s + "..";
    }

    private void dealerChip(GuiGraphicsExtractor g, int x, int y) {
        g.fill(x, y, x + 9, y + 9, 0xFF111111);
        g.fill(x + 1, y + 1, x + 8, y + 8, 0xFFF5F2E8);
        g.text(this.font, "D", x + 2, y + 1, 0xFF1A1A1A, false);
    }

    private void miniCard(GuiGraphicsExtractor g, int x, int y, String c) {
        g.fill(x - 1, y - 1, x + 14, y + 17, 0xFF111111);
        g.fill(x, y, x + 13, y + 16, 0xFFF5F2E8);
        int col = suitOf(c) == 'H' || suitOf(c) == 'D' ? 0xFFC62828 : 0xFF1A1A1A;
        g.text(this.font, rank(c) == 'T' ? "10" : String.valueOf(rank(c)), x + 1, y + 1, col, false);
        suit(g, x + 3, y + 9, suitOf(c), col, 1);
    }

    private void buttonOff(GuiGraphicsExtractor g, int x, int y, int w, int h, String label) {
        g.blitSprite(RenderPipelines.GUI_TEXTURED, BUTTON_OFF, x, y, w, h);
        g.text(this.font, label, x + (w - this.font.width(label)) / 2, y + (h - 8) / 2, 0xFFA0A0A0, true);
    }

    private int wonAmount(int seat) {
        if (winText.isEmpty()) return 0;
        for (String e : winText.split("\\|")) {
            String[] p = e.split(":", 3);
            try {
                if (Integer.parseInt(p[0]) == seat) return Integer.parseInt(p[1]);
            } catch (RuntimeException ignored) {
            }
        }
        return 0;
    }

    private void drawTable(GuiGraphicsExtractor g, int left, int top, int cx, int mouseX, int mouseY, boolean clicked) {
        long now = System.currentTimeMillis();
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
            int y = top + 4 + row * 32;
            boolean active = seat == turn && stage < 4 && winner < 0;
            boolean won = stage == 4 && wonAmount(seat) > 0;
            boolean out = st[seat] == 'o' || (stage == 4 && stacks[seat] == 0);
            boolean folded = st[seat] == 'f';
            g.fill(x, y, x + pw, y + 30, won ? 0xFF55FF55 : active ? 0xFFFFD34D : 0xFF0A2A17);
            g.fill(x + 1, y + 1, x + pw - 1, y + 29, out ? 0xFF0F3320 : 0xFF14502B);
            PlayerHead.draw(g, uuids[seat], x + 3, y + 3, 12);
            g.text(this.font, fit(names[seat], pw - 32), x + 18, y + 4, out || folded ? 0xFF8AA595 : 0xFFFFFFFF, true);
            if (seat == dealer && !out) dealerChip(g, x + pw - 12, y + 3);
            String stackText = String.valueOf(stacks[seat]);
            boolean reveal = showdown && stage == 4 && live(seat) && hands[seat].length() == 4;
            if (reveal) {
                miniCard(g, x + 4, y + 12, hands[seat].substring(0, 2));
                miniCard(g, x + 20, y + 12, hands[seat].substring(2, 4));
                g.text(this.font, stackText, x + pw - 3 - this.font.width(stackText), y + 18, 0xFFFFD34D, true);
            } else {
                g.text(this.font, stackText, x + 4, y + 18, out ? 0xFF8AA595 : 0xFFFFD34D, true);
                String status = "";
                int sc = 0xFFFFFFFF;
                if (out) {
                    status = "Out";
                    sc = 0xFF8AA595;
                } else if (folded) {
                    status = "Fold";
                    sc = 0xFF8AA595;
                } else if (st[seat] == 'A') {
                    status = "All-in";
                    sc = 0xFFFF6B6B;
                } else if (bets[seat] > 0) {
                    status = "+" + bets[seat];
                }
                g.text(this.font, status, x + pw - 3 - this.font.width(status), y + 18, sc, true);
            }
        }

        for (int i = 0; i < 5; i++) {
            int x = cx - 63 + i * 26;
            card(g, x, top + 70, 2 * i + 1 < board.length() ? board.substring(2 * i, 2 * i + 2) : "");
        }
        int ty = top + 104;
        if (stage < 4) {
            center(g, "Pot: " + pot(), cx, ty, 0xFFFFD34D);
        } else if (!winText.isEmpty()) {
            int shown = 0;
            for (String e : winText.split("\\|")) {
                if (shown >= 3) break;
                String[] p = e.split(":", 3);
                try {
                    int seat = Integer.parseInt(p[0]);
                    String who = seat == mySeat ? "You win " : names[seat] + " wins ";
                    String text = who + p[1] + (p.length > 2 && !p[2].isEmpty() ? " (" + p[2] + ")" : "");
                    center(g, fit(text, INNER_W - 8), cx, ty, seat == mySeat ? 0xFF55FF55 : 0xFFFFFFFF);
                    ty += 9;
                    shown++;
                } catch (RuntimeException ignored) {
                }
            }
        }
        if (stage == 4 && winner < 0 && handNo > 0) {
            long left2 = Math.max(0, (NEXT_HAND_MS - (now - handEndSeen) + 999) / 1000);
            center(g, "Next hand in " + left2, cx, Math.min(ty, top + 122), 0xFFAACCBB);
        }

        int cy = top + 130;
        String mine = hands[mySeat];
        boolean inHand = stage < 4 && st[mySeat] != 'o';
        boolean folded = st[mySeat] == 'f';
        if (mine.length() == 4 && st[mySeat] != 'o') {
            card(g, left + 8, cy, mine.substring(0, 2));
            card(g, left + 34, cy, mine.substring(2, 4));
            if (folded) {
                g.fill(left + 8, cy, left + 30, cy + CH, 0x80000000);
                g.fill(left + 34, cy, left + 56, cy + CH, 0x80000000);
            }
        }
        if (mySeat == dealer && st[mySeat] != 'o') dealerChip(g, left + 58, cy + 1);
        g.text(this.font, "Stack: " + stacks[mySeat], left + 72, cy + 1, 0xFFFFD34D, true);
        if (bets[mySeat] > 0) g.text(this.font, "Bet: " + bets[mySeat], left + 72, cy + 12, 0xFFFFFFFF, true);
        String info = "";
        int ic = 0xFFFFFFFF;
        if (st[mySeat] == 'o' || (stage == 4 && stacks[mySeat] == 0 && winner < 0)) {
            info = "You're out - watching";
            ic = 0xFF8AA595;
        } else if (folded) {
            info = "Folded";
            ic = 0xFF8AA595;
        } else if (mine.length() == 4 && board.length() >= 6) {
            info = handName(bestScore(mine + board));
            ic = 0xFFFFE066;
        } else if (st[mySeat] == 'A') {
            info = "All-in";
            ic = 0xFFFF6B6B;
        }
        g.text(this.font, info, left + 72, cy + 23, ic, true);

        if (inHand && winner < 0 && stage < 4 && !folded) {
            boolean can = myTurn();
            int me = mySeat;
            int call = callAmount(me);
            int maxTo = maxRaiseTo(me);
            int minTo = minRaiseTo(me);
            if (can && raiseFor != version) {
                raiseTo = minTo;
                raiseFor = version;
            }
            raiseTo = Math.max(minTo, Math.min(maxTo, raiseTo));
            int by = top + 168;
            if (can) {
                if (button(g, left + 8, by, 60, 16, "Fold", mouseX, mouseY) && clicked) act('F', 0);
                String callLabel = call == 0 ? "Check" : call >= stacks[me] ? "All-in " + stacks[me] : "Call " + call;
                if (button(g, left + 72, by, 88, 16, callLabel, mouseX, mouseY) && clicked) act('C', 0);
                boolean canRaise = maxTo > curBet && stacks[me] > call;
                String raiseLabel = raiseTo >= maxTo ? "All-in " + maxTo : (curBet == 0 ? "Bet " : "Raise to ") + raiseTo;
                if (canRaise) {
                    if (button(g, left + 164, by, 92, 16, raiseLabel, mouseX, mouseY) && clicked) act('R', raiseTo);
                } else {
                    buttonOff(g, left + 164, by, 92, 16, "Raise");
                }
                int ry = top + 186;
                if (canRaise) {
                    if (button(g, left + 8, ry, 18, 14, "-", mouseX, mouseY) && clicked) raiseTo = Math.max(minTo, raiseTo - BB);
                    if (button(g, left + 28, ry, 18, 14, "+", mouseX, mouseY) && clicked) raiseTo = Math.min(maxTo, raiseTo + BB);
                    if (button(g, left + 50, ry, 34, 14, "Min", mouseX, mouseY) && clicked) raiseTo = minTo;
                    if (button(g, left + 88, ry, 40, 14, "1/2 Pot", mouseX, mouseY) && clicked) raiseTo = Math.max(minTo, Math.min(maxTo, curBet + (pot() + call) / 2));
                    if (button(g, left + 132, ry, 30, 14, "Pot", mouseX, mouseY) && clicked) raiseTo = Math.max(minTo, Math.min(maxTo, curBet + pot() + call));
                    if (button(g, left + 166, ry, 44, 14, "All-in", mouseX, mouseY) && clicked) raiseTo = maxTo;
                }
            } else {
                buttonOff(g, left + 8, by, 60, 16, "Fold");
                buttonOff(g, left + 72, by, 88, 16, "Check");
                buttonOff(g, left + 164, by, 92, 16, "Raise");
            }
        }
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
