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

public class BattleshipScreen extends Screen {
    private enum Mode { MENU, ENTER_CODE, CONNECTING, LOBBY, PLAY, ERROR }

    private static final int N = 10;
    private static final int CELL = 12;
    private static final int GRID = N * CELL;
    private static final int INNER_W = 264;
    private static final int INNER_H = 160;
    private static final String[] SHIP_NAMES = {"Carrier", "Battleship", "Cruiser", "Submarine", "Destroyer"};
    private static final int[] SHIP_LEN = {5, 4, 3, 3, 2};
    private static final int SHIPS = 5;
    private static final Identifier BUTTON = Identifier.withDefaultNamespace("widget/button");
    private static final Identifier BUTTON_HI = Identifier.withDefaultNamespace("widget/button_highlighted");

    private static final String ROOMS = "parlor-rooms/";
    private static final String STATS_FILE = "battleship-stats.txt";
    private static final String CODE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int CODE_LEN = 4;

    private static final Identifier STONE = block("stone");
    private static final Identifier SMOOTH = block("smooth_stone");
    private static final Identifier WATER = block("water_still");
    private static final Identifier BUTTON_OFF = Identifier.withDefaultNamespace("widget/button_disabled");
    private static final String BANS = "parlor-bans/";
    private static final String GAMES = "parlor-games/";
    private static final String GAME_ID = "battleship";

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

    private char turn = 'X';
    private char winner = ' ';
    private int round = 1;
    private int version;
    private boolean rx;
    private boolean ro;
    private boolean resetSent;
    private volatile boolean busy;
    private char lastRes = ' ';
    private char lastShip = ' ';
    private int countedRound;
    private final char[] shotsH = dots();
    private final char[] shotsG = dots();
    private boolean readyMine;
    private boolean readyOpp;
    private String oppFleet = "";
    private int lastIdx = -1;
    private char lastBy = ' ';
    private int shotTotal;

    private final int[] shipPos = new int[SHIPS];
    private final boolean[] shipHor = new boolean[SHIPS];
    private int holding = -1;
    private boolean horiz = true;
    private boolean prevRight;
    private int dragShip = -1;
    private boolean dragMoved;
    private int dragX0;
    private int dragY0;

    private static char[] dots() {
        char[] a = new char[N * N];
        java.util.Arrays.fill(a, '.');
        return a;
    }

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
    private static final int FORFEIT_MIN_MOVES = 10;
    private boolean inited;

    public BattleshipScreen(String action, String joinCode) {
        super(Component.literal("Battleship"));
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
            doc.addProperty("game", "battleship");
            doc.addProperty("host", myName);
            doc.addProperty("guest", "");
            doc.addProperty("hostUuid", myUuid);
            doc.addProperty("guestUuid", "");
            doc.addProperty("fH", "");
            doc.addProperty("fG", "");
            doc.addProperty("rH", false);
            doc.addProperty("rG", false);
            doc.addProperty("sH", new String(shotsH));
            doc.addProperty("sG", new String(shotsG));
            doc.addProperty("ls", -1);
            doc.addProperty("lb", "");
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
                if (!"battleship".equals(str(o, "game", ""))) {
                    fail("That room isn't a Battleship game.");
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
        clearBattle();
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
        String t = str(o, "turn", "X");
        turn = t.isEmpty() ? 'X' : t.charAt(0);
        String w = str(o, "winner", "");
        winner = w.isEmpty() ? ' ' : w.charAt(0);
        int newRound = num(o, "round", 1);
        if (newRound != round) {
            resetSent = false;
            clearPlacement();
        }
        round = newRound;
        version = num(o, "v", 0);
        erN = num(o, "er", 0);
        erBy = str(o, "erBy", "");
        eaN = num(o, "ea", 0);
        rx = bool(o, "rx");
        ro = bool(o, "ro");
        copyShots(str(o, "sH", ""), shotsH);
        copyShots(str(o, "sG", ""), shotsG);
        boolean rh = bool(o, "rH");
        boolean rg = bool(o, "rG");
        readyOpp = me == 'X' ? rg : rh;
        if (me == 'X' ? rh : rg) readyMine = true;
        oppFleet = str(o, me == 'X' ? "vG" : "vH", "");
        String lr = str(o, "lr", "");
        lastRes = lr.isEmpty() ? ' ' : lr.charAt(0);
        String lsh = str(o, "lsh", "");
        lastShip = lsh.isEmpty() ? ' ' : lsh.charAt(0);
        lastIdx = num(o, "ls", -1);
        String lb = str(o, "lb", "");
        lastBy = lb.isEmpty() ? ' ' : lb.charAt(0);
        int total = count(shotsH) + count(shotsG);
        if (total > shotTotal && lastBy != ' ' && lastIdx >= 0) shotSound(lastBy);
        shotTotal = total;
    }

    private static void copyShots(String s, char[] out) {
        for (int i = 0; i < out.length; i++) out[i] = i < s.length() ? s.charAt(i) : '.';
    }

    private static int count(char[] a) {
        int n = 0;
        for (char c : a) if (c != '.') n++;
        return n;
    }

    private void clearPlacement() {
        java.util.Arrays.fill(shipPos, -1);
        java.util.Arrays.fill(shipHor, true);
        holding = -1;
        horiz = true;
        readyMine = false;
        readyOpp = false;
        oppFleet = "";
    }

    private void clearBattle() {
        clearPlacement();
        java.util.Arrays.fill(shotsH, '.');
        java.util.Arrays.fill(shotsG, '.');
        lastIdx = -1;
        lastBy = ' ';
        shotTotal = 0;
    }

    private char[] myShots() {
        return me == 'X' ? shotsH : shotsG;
    }

    private char[] theirShots() {
        return me == 'X' ? shotsG : shotsH;
    }

    private int current() {
        if (holding >= 0) return holding;
        for (int i = 0; i < SHIPS; i++) if (shipPos[i] < 0) return i;
        return -1;
    }

    private boolean allPlaced() {
        for (int i = 0; i < SHIPS; i++) if (shipPos[i] < 0) return false;
        return true;
    }

    private boolean fits(int ship, int idx, boolean hor) {
        int r = idx / N;
        int c = idx % N;
        int len = SHIP_LEN[ship];
        if (hor ? c + len > N : r + len > N) return false;
        String fleet = fleetString(ship);
        for (int k = 0; k < len; k++) {
            int cell = hor ? idx + k : idx + k * N;
            if (fleet.charAt(cell) != '.') return false;
        }
        return true;
    }

    private String fleetString(int skip) {
        char[] f = dots();
        for (int i = 0; i < SHIPS; i++) {
            if (i == skip || shipPos[i] < 0) continue;
            for (int k = 0; k < SHIP_LEN[i]; k++) f[shipHor[i] ? shipPos[i] + k : shipPos[i] + k * N] = (char) ('A' + i);
        }
        return new String(f);
    }

    private void randomFleet() {
        java.util.Arrays.fill(shipPos, -1);
        holding = -1;
        for (int i = 0; i < SHIPS; i++) {
            for (int tries = 0; tries < 500; tries++) {
                boolean hor = random.nextBoolean();
                int idx = random.nextInt(N * N);
                if (fits(i, idx, hor)) {
                    shipPos[i] = idx;
                    shipHor[i] = hor;
                    break;
                }
            }
        }
        if (!allPlaced()) randomFleet();
    }

    private void placeShip(int ship, int idx) {
        shipPos[ship] = idx;
        shipHor[ship] = horiz;
        holding = -1;
        GameSounds.play("minecraft:block.stone.place", 1.1f, 0.8f);
    }

    private void sendReady() {
        if (!allPlaced() || readyMine || mode != Mode.PLAY || busy) return;
        JsonObject x = new JsonObject();
        x.addProperty("fleet", fleetString(-1));
        GameSounds.play("minecraft:block.anvil.use", 0.8f, 1.2f);
        send("ready", x, () -> readyMine = true);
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
                System.err.println("[Parlor] Battleship: " + root.getMessage());
                resetSent = false;
            }
        });
    }

    private boolean battle() {
        return readyMine && readyOpp;
    }

    private static boolean sunk(String fleet, char[] shots, int ship) {
        boolean any = false;
        for (int i = 0; i < fleet.length() && i < shots.length; i++) {
            if (fleet.charAt(i) == 'A' + ship) {
                any = true;
                if (shots[i] != 'h') return false;
            }
        }
        return any;
    }

    private static boolean allSunk(String fleet, char[] shots) {
        boolean any = false;
        for (int i = 0; i < fleet.length() && i < shots.length; i++) {
            if (fleet.charAt(i) != '.') {
                any = true;
                if (shots[i] != 'h') return false;
            }
        }
        return any;
    }

    private void fire(int idx) {
        if (busy || mode != Mode.PLAY || !battle() || winner != ' ' || turn != me || oppGone || oppName.isEmpty()) return;
        if (myShots()[idx] != '.') return;
        JsonObject x = new JsonObject();
        x.addProperty("idx", idx);
        send("fire", x, null);
    }

    private void shotSound(char by) {
        if (lastIdx < 0) return;
        char res;
        if (by == me) {
            res = lastRes;
        } else {
            String fleet = fleetString(-1);
            if (fleet.charAt(lastIdx) == '.') res = 'm';
            else res = sunk(fleet, by == 'X' ? shotsH : shotsG, fleet.charAt(lastIdx) - 'A') ? 's' : 'h';
        }
        if (res == 'm' || res == ' ') {
            GameSounds.play("minecraft:entity.fishing_bobber.splash", 1f, 1f);
        } else if (res == 's') {
            GameSounds.play("minecraft:entity.generic.explode", 0.7f, 0.9f);
        } else {
            GameSounds.play("minecraft:entity.generic.explode", 0.4f, 1.6f);
        }
    }

    private String lastMessage() {
        if (lastIdx < 0 || lastBy == ' ') return "";
        boolean mineShot = lastBy == me;
        if (mineShot) {
            if (lastRes == 'm') return "You missed.";
            if (lastRes == 's' && lastShip >= 'A' && lastShip < 'A' + SHIPS) return "You sunk their " + SHIP_NAMES[lastShip - 'A'] + "!";
            return lastRes == ' ' ? "" : "You hit a ship!";
        }
        String fleet = fleetString(-1);
        char f = fleet.charAt(lastIdx);
        if (f == '.') return "They missed.";
        int ship = f - 'A';
        if (sunk(fleet, theirShots(), ship)) return "They sunk your " + SHIP_NAMES[ship] + "!";
        return "They hit your ship!";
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

    private void nextGame() {
        resetSent = true;
        myReqAt = 0;
        send("next", null, null);
    }

    private void startGame() {
        if (busy || me != 'X' || mode != Mode.LOBBY || oppName.isEmpty()) return;
        send("start", null, () -> {
            clearBattle();
            started = true;
            resetSent = false;
            oppHb = -1;
            oppHbChanged = System.currentTimeMillis();
            GameSounds.play("minecraft:block.stone.place", 1.1f, 0.7f);
            mode = Mode.PLAY;
        });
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
            relay.get(path()).thenCompose(el -> relay.get(GAMES + code).thenApply(g -> {
                if (el == null || !el.isJsonObject()) return new JsonObject();
                return merge(el.getAsJsonObject(), g != null && g.isJsonObject() ? g.getAsJsonObject() : new JsonObject());
            })).thenAccept(m -> {
                incoming = m;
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
                send("lobby", null, null);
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
        if (me == 'X' && winner != ' ' && rx && ro && !resetSent) nextGame();
    }

    private static final String[] SERVER_KEYS = {"fH", "fG", "rH", "rG", "sH", "sG", "ls", "lb", "turn", "winner", "round", "v", "started"};

    private static JsonObject merge(JsonObject room, JsonObject game) {
        JsonObject o = room.deepCopy();
        for (String k : SERVER_KEYS) o.remove(k);
        for (var e : game.entrySet()) if (!e.getKey().equals("game")) o.add(e.getKey(), e.getValue());
        return o;
    }

    private int movesMade() {
        return count(shotsH) + count(shotsG);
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
        BankClient.game(GAME_ID, "forfeit", code, null);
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
            BankClient.game(GAME_ID, "lobby", code, null);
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
        boolean rightDown = Keys.mouseDown(Keys.MOUSE_RIGHT);
        boolean rclick = inited && rightDown && !prevRight;
        prevRight = rightDown;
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
            case PLAY -> (battle() ? "Click The Enemy Waters To Fire" : "Place Your Fleet") + (movesMade() >= FORFEIT_MIN_MOVES ? "     Esc: Leave (counts as a loss)" : "     Esc: Leave");
            case ENTER_CODE -> "Type The Room Code     Enter: Join     Esc: Quit";
            default -> "Esc: Quit";
        };
        g.text(this.font, controls, (this.width - this.font.width(controls)) / 2, 15, 0xFFFFFFFF, true);

        for (int ty = 0; ty < INNER_H; ty += 16) {
            for (int tx = 0; tx < INNER_W; tx += 16) {
                g.blit(RenderPipelines.GUI_TEXTURED, STONE, left + tx, top + ty, 0f, 0f, Math.min(16, INNER_W - tx), Math.min(16, INNER_H - ty), 16, 16);
            }
        }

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
                int hx = cxMid - 64;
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
            case PLAY -> drawBoard(g, left, top, mouseX, mouseY, clicked, rclick, keyPressed);
        }

        WormScreen.frame(g, wx, wy, ww, wh);
        g.text(this.font, "Battleship", wx + 8, wy + 6, 0xFF404040, false);

        if (m == Mode.PLAY) {
            if (finished) {
                String title = winner == 'D' ? "Draw!" : winner == me ? "You win!" : "You lose!";
                int color = winner == 'D' ? 0xFFFFFF55 : winner == me ? 0xFF55FF55 : 0xFFFF5555;
                boolean asked = me == 'X' ? rx : ro;
                boolean theyAsked = me == 'X' ? ro : rx;
                String sub = asked ? "Waiting for opponent..." : theyAsked ? "Opponent wants a rematch! Press any key" : "Press any key for a rematch";
                if (oppGone) {
                    title = "Opponent left - you win!";
                    sub = "Press any key to continue";
                    color = 0xFF55FF55;
                }
                banner(g, left + INNER_W / 2, top + 14 + GRID / 2, title, sub, asked ? color : theyAsked ? 0xFF55FF55 : color);
            }
            String status;
            int sc = 0xFFFFFFFF;
            if (finished) {
                status = "Game over";
            } else if (!battle()) {
                status = readyMine ? "Waiting for opponent to place their ships..." : "Place your ships, then press Ready";
            } else if (turn == me) {
                status = "Your turn - fire!";
                sc = 0xFF55FF55;
            } else {
                status = "Opponent's turn";
            }
            if (now - oppHbChanged > 20000) {
                status = "Opponent not responding...";
                sc = 0xFFFFAA00;
            }
            g.text(this.font, status, (this.width - this.font.width(status)) / 2, wy + wh + 3, sc, true);
            String names = "You: " + myName + "   Opponent: " + oppName;
            g.text(this.font, names, (this.width - this.font.width(names)) / 2, wy + wh + 14, 0xFFAAAAAA, true);
        }
        String stats = "Wins: " + wins + "   Losses: " + losses + "   Draws: " + draws;
        g.text(this.font, stats, (this.width - this.font.width(stats)) / 2, wy + wh + (m == Mode.PLAY ? 25 : 3), 0xFFFFFFFF, true);
        drawSilent(g, mouseX, mouseY, clicked, wy + wh + 37);
    }

    private static final int SEA_LINE = 0x40000000;

    private void drawBoard(GuiGraphicsExtractor g, int left, int top, int mouseX, int mouseY, boolean clicked, boolean rclick, boolean[] keys) {
        int gy = top + 14;
        int gxL = left + 8;
        int gxR = left + INNER_W - 8 - GRID;
        boolean finished = winner != ' ';
        boolean battle = battle();
        String mine = fleetString(-1);
        center(g, "Your Fleet", gxL + GRID / 2, top + 3, 0xFFFFFFFF);
        center(g, battle || finished ? "Enemy Waters" : "Fleet Orders", gxR + GRID / 2, top + 3, 0xFFFFFFFF);

        drawSea(g, gxL, gy);
        boolean[] showMine = new boolean[N * N];
        java.util.Arrays.fill(showMine, true);
        drawShips(g, gxL, gy, mine, showMine);
        for (int i = 0; i < N * N; i++) {
            if (mine.charAt(i) != '.' && sunk(mine, theirShots(), mine.charAt(i) - 'A')) g.fill(gxL + (i % N) * CELL, gy + (i / N) * CELL, gxL + (i % N) * CELL + CELL, gy + (i / N) * CELL + CELL, 0x60C02020);
        }
        char[] theirs = theirShots();
        for (int i = 0; i < N * N; i++) {
            if (theirs[i] != '.') mark(g, gxL + (i % N) * CELL, gy + (i / N) * CELL, theirs[i]);
        }

        if (!battle && !finished) {
            int cur = readyMine ? -1 : current();
            int hover = cellAt(gxL, gy, mouseX, mouseY);
            int px = gxR;
            if (!readyMine) {
                if (keys[Keys.R] || rclick) horiz = !horiz;
                boolean overRow = false;
                for (int i = 0; i < SHIPS; i++) {
                    int y = gy + 2 + i * 13;
                    if (mouseX >= px - 2 && mouseX < px + GRID + 2 && mouseY >= y - 2 && mouseY < y + 11) overRow = true;
                }
                GameCursor.hand(overRow || dragShip >= 0 || (hover >= 0 && ((cur >= 0 && fits(cur, hover, horiz)) || mine.charAt(hover) != '.')));
                if (clicked) {
                    int row = -1;
                    for (int i = 0; i < SHIPS; i++) {
                        int y = gy + 2 + i * 13;
                        if (mouseX >= px - 2 && mouseX < px + GRID + 2 && mouseY >= y - 2 && mouseY < y + 11) row = i;
                    }
                    if (row >= 0) {
                        if (shipPos[row] >= 0) {
                            horiz = shipHor[row];
                            shipPos[row] = -1;
                        }
                        holding = row;
                        dragShip = row;
                        dragMoved = false;
                        dragX0 = mouseX;
                        dragY0 = mouseY;
                    } else if (hover >= 0) {
                        if (cur >= 0 && fits(cur, hover, horiz)) {
                            placeShip(cur, hover);
                        } else if (mine.charAt(hover) != '.') {
                            int ship = mine.charAt(hover) - 'A';
                            horiz = shipHor[ship];
                            shipPos[ship] = -1;
                            holding = ship;
                            dragShip = ship;
                            dragMoved = false;
                            dragX0 = mouseX;
                            dragY0 = mouseY;
                            cur = ship;
                        }
                    }
                }
                if (dragShip >= 0 && !dragMoved && mouseDown && (Math.abs(mouseX - dragX0) > 3 || Math.abs(mouseY - dragY0) > 3)) dragMoved = true;
                cur = current();
                if (cur >= 0 && hover >= 0) {
                    boolean ok = fits(cur, hover, horiz);
                    int r1 = Math.min(N - 1, hover / N + (horiz ? 0 : SHIP_LEN[cur] - 1));
                    int c1 = Math.min(N - 1, hover % N + (horiz ? SHIP_LEN[cur] - 1 : 0));
                    int x0 = gxL + (hover % N) * CELL;
                    int y0 = gy + (hover / N) * CELL;
                    int x1 = gxL + (c1 + 1) * CELL;
                    int y1 = gy + (r1 + 1) * CELL;
                    int border = ok ? 0xFF55FF55 : 0xFFFF5555;
                    g.fill(x0, y0, x1, y1, ok ? 0x6055FF55 : 0x60FF5555);
                    g.fill(x0, y0, x1, y0 + 1, border);
                    g.fill(x0, y1 - 1, x1, y1, border);
                    g.fill(x0, y0, x0 + 1, y1, border);
                    g.fill(x1 - 1, y0, x1, y1, border);
                }
                if (released && dragShip >= 0) {
                    if (dragMoved && cur >= 0 && hover >= 0 && fits(cur, hover, horiz)) placeShip(cur, hover);
                    dragShip = -1;
                    dragMoved = false;
                }
                if (!mouseDown && !released) dragShip = -1;
            }
            cur = readyMine ? -1 : current();
            for (int i = 0; i < SHIPS; i++) {
                int y = gy + 2 + i * 13;
                boolean isCur = i == cur;
                if (isCur) g.fill(px - 2, y - 2, px + GRID + 2, y + 11, 0x50FFD84A);
                if (shipPos[i] < 0 && !(dragMoved && dragShip == i)) {
                    shipBar(g, px, y, SHIP_LEN[i], 10, true);
                } else {
                    for (int k = 0; k < SHIP_LEN[i]; k++) g.fill(px + k * 10, y + 3, px + k * 10 + 9, y + 7, 0x60000000);
                }
                g.text(this.font, SHIP_NAMES[i], px + 54, y + 1, shipPos[i] >= 0 ? 0xFF55FF55 : 0xFFFFFFFF, true);
            }
            int by = gy + 70;
            if (!readyMine) {
                if (button(g, px, by, GRID, 16, horiz ? "Rotate (R): Horizontal" : "Rotate (R): Vertical", mouseX, mouseY) && clicked) horiz = !horiz;
                if (button(g, px, by + 18, GRID / 2 - 1, 16, "Random", mouseX, mouseY) && clicked) randomFleet();
                if (button(g, px + GRID / 2 + 1, by + 18, GRID / 2 - 1, 16, "Clear", mouseX, mouseY) && clicked) {
                    java.util.Arrays.fill(shipPos, -1);
                    holding = -1;
                }
                if (allPlaced()) {
                    if (button(g, px, by + 36, GRID, 16, "Ready!", mouseX, mouseY) && clicked) sendReady();
                } else {
                    g.blitSprite(RenderPipelines.GUI_TEXTURED, BUTTON_OFF, px, by + 36, GRID, 16);
                    center(g, "Ready!", px + GRID / 2, by + 40, 0xFFA0A0A0);
                }
                if (dragShip >= 0 && dragMoved && cur >= 0) {
                    shipBar(g, mouseX - CELL / 2, mouseY - CELL / 2, SHIP_LEN[cur], CELL, horiz);
                }
            } else {
                center(g, "Fleet ready!", px + GRID / 2, by + 8, 0xFF55FF55);
                center(g, "Waiting for opponent...", px + GRID / 2, by + 22, 0xFFFFFF55);
            }
            drawBars(g, gxL, gy + GRID + 5, mine, theirs);
            return;
        }

        drawSea(g, gxR, gy);
        char[] shots = myShots();
        boolean[] show = new boolean[N * N];
        for (int i = 0; i < N * N && oppFleet.length() == N * N; i++) {
            char f = oppFleet.charAt(i);
            if (f == '.') continue;
            show[i] = finished || sunk(oppFleet, shots, f - 'A');
        }
        drawShips(g, gxR, gy, oppFleet, show);
        for (int i = 0; i < N * N && oppFleet.length() == N * N; i++) {
            if (show[i] && sunk(oppFleet, shots, oppFleet.charAt(i) - 'A')) g.fill(gxR + (i % N) * CELL, gy + (i / N) * CELL, gxR + (i % N) * CELL + CELL, gy + (i / N) * CELL + CELL, 0x60C02020);
        }
        for (int i = 0; i < N * N; i++) {
            if (shots[i] != '.') mark(g, gxR + (i % N) * CELL, gy + (i / N) * CELL, shots[i]);
        }
        int hover = cellAt(gxR, gy, mouseX, mouseY);
        boolean canFire = !finished && turn == me && !oppGone && !oppName.isEmpty();
        if (hover >= 0 && canFire && shots[hover] == '.') {
            int x = gxR + (hover % N) * CELL;
            int y = gy + (hover / N) * CELL;
            g.fill(x, y, x + CELL, y + CELL, 0x50FFFFFF);
            GameCursor.hand(true);
            if (clicked) fire(hover);
        }
        if (lastIdx >= 0 && !finished) {
            int ox = lastBy == me ? gxR : gxL;
            int x = ox + (lastIdx % N) * CELL;
            int y = gy + (lastIdx / N) * CELL;
            g.fill(x, y, x + CELL, y + 1, 0xFFFFE066);
            g.fill(x, y + CELL - 1, x + CELL, y + CELL, 0xFFFFE066);
            g.fill(x, y, x + 1, y + CELL, 0xFFFFE066);
            g.fill(x + CELL - 1, y, x + CELL, y + CELL, 0xFFFFE066);
        }
        drawBars(g, gxL, gy + GRID + 5, mine, theirs);
        drawBars(g, gxR, gy + GRID + 5, oppFleet, shots);
        String msg = lastMessage();
        if (!msg.isEmpty() && !finished) center(g, msg, left + INNER_W / 2, gy + GRID + 14, 0xFFFFFFFF);
    }

    private static int cellAt(int gx, int gy, int mx, int my) {
        int c = Math.floorDiv(mx - gx, CELL);
        int r = Math.floorDiv(my - gy, CELL);
        return c < 0 || c >= N || r < 0 || r >= N ? -1 : r * N + c;
    }

    private static final int WATER_BASE = 0xFF3F76E4;
    private static final int WATER_EDGE = 0xFF2B55B8;
    private static final int WATER_GLINT = 0xFF6C9BF2;

    private static void drawSea(GuiGraphicsExtractor g, int gx, int gy) {
        g.fill(gx - 1, gy - 1, gx + GRID + 1, gy + GRID + 1, OUTLINE);
        for (int r = 0; r < N; r++) {
            for (int c = 0; c < N; c++) {
                int x = gx + c * CELL;
                int y = gy + r * CELL;
                int u = 2 + (c * 3 + r * 5) % 3;
                int v = 2 + (r * 7 + c * 2) % 3;
                g.blit(RenderPipelines.GUI_TEXTURED, WATER, x, y, (float) u, (float) v, CELL, CELL, 16, 512);
                g.fill(x, y, x + CELL, y + CELL, 0xA03F76E4);
                g.fill(x, y + CELL - 1, x + CELL, y + CELL, WATER_EDGE);
                g.fill(x + CELL - 1, y, x + CELL, y + CELL, WATER_EDGE);
            }
        }
    }

    private static void shipBar(GuiGraphicsExtractor g, int x, int y, int len, int size, boolean horizontal) {
        for (int k = 0; k < len; k++) {
            int bx = horizontal ? x + k * size : x;
            int by = horizontal ? y : y + k * size;
            g.blit(RenderPipelines.GUI_TEXTURED, SMOOTH, bx, by, 2f, 2f, size, size, 16, 16);
        }
        int w = horizontal ? len * size : size;
        int h = horizontal ? size : len * size;
        int edge = 0xFF3A3A3A;
        g.fill(x, y, x + w, y + 1, edge);
        g.fill(x, y + h - 1, x + w, y + h, edge);
        g.fill(x, y, x + 1, y + h, edge);
        g.fill(x + w - 1, y, x + w, y + h, edge);
    }

    private static void stoneBlock(GuiGraphicsExtractor g, int x, int y, int size, boolean left, boolean right, boolean outline) {
        g.blit(RenderPipelines.GUI_TEXTURED, SMOOTH, x, y, 2f, 2f, size, size, 16, 16);
        if (!outline) return;
        int edge = 0xFF3A3A3A;
        g.fill(x, y, x + size, y + 1, edge);
        g.fill(x, y + size - 1, x + size, y + size, edge);
        if (left) g.fill(x, y, x + 1, y + size, edge);
        if (right) g.fill(x + size - 1, y, x + size, y + size, edge);
    }

    private static void drawShips(GuiGraphicsExtractor g, int gx, int gy, String fleet, boolean[] show) {
        if (fleet.length() != N * N) return;
        for (int i = 0; i < N * N; i++) {
            char f = fleet.charAt(i);
            if (f == '.' || !show[i]) continue;
            int r = i / N;
            int c = i % N;
            int x = gx + c * CELL;
            int y = gy + r * CELL;
            g.blit(RenderPipelines.GUI_TEXTURED, SMOOTH, x, y, 2f, 2f, CELL, CELL, 16, 16);
            int edge = 0xFF3A3A3A;
            if (r == 0 || fleet.charAt(i - N) != f) g.fill(x, y, x + CELL, y + 1, edge);
            if (r == N - 1 || fleet.charAt(i + N) != f) g.fill(x, y + CELL - 1, x + CELL, y + CELL, edge);
            if (c == 0 || fleet.charAt(i - 1) != f) g.fill(x, y, x + 1, y + CELL, edge);
            if (c == N - 1 || fleet.charAt(i + 1) != f) g.fill(x + CELL - 1, y, x + CELL, y + CELL, edge);
        }
    }

    private static final String[] FLAME = {
            "...#....",
            "..##..#.",
            ".###.##.",
            ".#oo###.",
            "##ooo###",
            "#oooyoo#",
            "#ooyyoo#",
            ".#oyyo#.",
            "..####..",
    };
    private static final String[] SPLASH = {
            ".####.",
            "#....#",
            "#....#",
            "#....#",
            "#....#",
            ".####.",
    };

    private static void mark(GuiGraphicsExtractor g, int x, int y, char what) {
        String[] art = what == 'h' ? FLAME : SPLASH;
        int ox = x + (CELL - art[0].length()) / 2;
        int oy = y + (CELL - art.length) / 2;
        for (int r = 0; r < art.length; r++) {
            for (int c = 0; c < art[r].length(); c++) {
                char ch = art[r].charAt(c);
                if (ch == '.') continue;
                int color = what == 'm' ? 0xFFE6F0FF : ch == '#' ? 0xFFC8321C : ch == 'o' ? 0xFFFF8A1E : 0xFFFFE15A;
                g.fill(ox + c, oy + r, ox + c + 1, oy + r + 1, color);
            }
        }
    }

    private static void drawBars(GuiGraphicsExtractor g, int x, int y, String fleet, char[] shots) {
        int px = x;
        for (int i = 0; i < SHIPS; i++) {
            boolean dead = fleet.length() == N * N && sunk(fleet, shots, i);
            for (int k = 0; k < SHIP_LEN[i]; k++) {
                g.blit(RenderPipelines.GUI_TEXTURED, SMOOTH, px, y, 3f, 3f, 5, 5, 16, 16);
                if (dead) g.fill(px, y, px + 5, y + 5, 0xB0D02020);
                px += 6;
            }
            px += 4;
        }
    }

    private static final int OUTLINE = WormScreen.LINE;

    private static void smoothBlock(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        g.fill(x - 1, y - 1, x + w + 1, y + h + 1, OUTLINE);
        for (int ty = 1; ty < h - 1; ty += 12) {
            for (int tx = 1; tx < w - 1; tx += 12) {
                g.blit(RenderPipelines.GUI_TEXTURED, SMOOTH, x + tx, y + ty, 2f, 2f, Math.min(12, w - 1 - tx), Math.min(12, h - 1 - ty), 16, 16);
            }
        }
        for (int tx = 1; tx < w - 1; tx += 14) {
            int len = Math.min(14, w - 1 - tx);
            g.blit(RenderPipelines.GUI_TEXTURED, SMOOTH, x + tx, y, 1f, 0f, len, 1, 16, 16);
            g.blit(RenderPipelines.GUI_TEXTURED, SMOOTH, x + tx, y + h - 1, 1f, 15f, len, 1, 16, 16);
        }
        for (int ty = 1; ty < h - 1; ty += 14) {
            int len = Math.min(14, h - 1 - ty);
            g.blit(RenderPipelines.GUI_TEXTURED, SMOOTH, x, y + ty, 0f, 1f, 1, len, 16, 16);
            g.blit(RenderPipelines.GUI_TEXTURED, SMOOTH, x + w - 1, y + ty, 15f, 1f, 1, len, 16, 16);
        }
        g.blit(RenderPipelines.GUI_TEXTURED, SMOOTH, x, y, 0f, 0f, 1, 1, 16, 16);
        g.blit(RenderPipelines.GUI_TEXTURED, SMOOTH, x + w - 1, y, 15f, 0f, 1, 1, 16, 16);
        g.blit(RenderPipelines.GUI_TEXTURED, SMOOTH, x, y + h - 1, 0f, 15f, 1, 1, 16, 16);
        g.blit(RenderPipelines.GUI_TEXTURED, SMOOTH, x + w - 1, y + h - 1, 15f, 15f, 1, 1, 16, 16);
    }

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
