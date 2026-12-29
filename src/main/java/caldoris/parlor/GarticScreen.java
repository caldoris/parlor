package caldoris.parlor;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

public class GarticScreen extends Screen {
    private enum Mode { MENU, ENTER_CODE, CONNECTING, LOBBY, PLAY, ERROR }

    private static final int MAX = 8;
    private static final int MIN_PLAYERS = 3;
    private static final int INNER_W = 264;
    private static final int INNER_H = 196;
    private static final int TEXT_MAX = 40;
    private static final long WRITE_MS = 45000;
    private static final long DRAW_MS = 90000;
    private static final long GUESS_MS = 45000;
    private static final long GRACE_MS = 6000;

    private static final Identifier BUTTON = Identifier.withDefaultNamespace("widget/button");
    private static final Identifier BUTTON_HI = Identifier.withDefaultNamespace("widget/button_highlighted");
    private static final Identifier BUTTON_OFF = Identifier.withDefaultNamespace("widget/button_disabled");

    private static final String ROOMS = "parlor-rooms/";
    private static final String BANS = "parlor-bans/";
    private static final String ART = "parlor-art/";
    private static final String CODE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int CODE_LEN = 4;

    private static final Identifier STONE = block("stone");
    private static final Identifier SMOOTH = block("smooth_stone");

    private static final int[] PALETTE = {
            0xFFF8F8F8, 0xFF1A1A1A, 0xFF8A8A8A, 0xFFD83A3A, 0xFFF08A24, 0xFFF5D332,
            0xFF3BA84A, 0xFF57B6E8, 0xFF2F52C9, 0xFF8A3FB5, 0xFFF08CC0, 0xFF7A4B2A,
    };
    private static final String CNT = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+-";
    private static final String[] PROMPTS = {
            "a cat in a hat", "a dragon eating pizza", "a very sad potato", "a sheep riding a bike", "a haunted house",
            "two fish arguing", "a robot learning to dance", "a creeper at a party", "a snowman on the beach",
            "a cow in space", "a pirate ship in a bathtub", "a worried ghost", "a giant spoon", "an angry cloud",
            "a penguin with a jetpack", "a pig with a crown", "a spider knitting a sweater", "a sleepy volcano",
            "a flying sandwich", "a wizard stuck in traffic", "a frog on a skateboard", "a tiny castle", "a shark at school",
            "a turtle winning a race", "a lighthouse in a storm", "an octopus juggling", "a campfire singalong",
            "a llama in sunglasses", "a mushroom house", "a clumsy knight", "a duck driving a car", "a birthday for a zombie",
    };

    private final Random random = new Random();
    private final GameRelay relay;
    private final String myName;
    private final String myUuid;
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
    private final String[] gn = new String[MAX];
    private final String[] gu = new String[MAX];
    private final int[] sb = new int[MAX];

    private String ord = "";
    private String phase = "play";
    private int rd;
    private int rs;
    private int rvc;
    private int rvp;
    private int version;
    private int lastRs = -1;
    private long roundStart;
    private boolean submitted;
    private volatile String submitError = "";
    private boolean stepping;

    private int hbMine;
    private long lastHb;
    private long lastPoll;
    private int lastJoined;

    private final boolean[] prevKey = new boolean[Keys.LAST + 1];
    private boolean prevClick;
    private boolean inited;
    private long backspaceHeld;
    private long backspaceAt;

    private final StringBuilder text = new StringBuilder();
    private byte[] canvas = new byte[48 * 32];
    private final ArrayDeque<byte[]> undo = new ArrayDeque<>();
    private int color = 1;
    private int brushIdx;
    private boolean freehand;

    private int gw() {
        return freehand ? 192 : 48;
    }

    private int gh() {
        return freehand ? 128 : 32;
    }

    private int sc() {
        return freehand ? 1 : 4;
    }

    private int[] brushSizes() {
        return freehand ? new int[]{2, 4, 8} : new int[]{1, 2, 4};
    }

    private int brush() {
        return brushSizes()[brushIdx];
    }

    private void fitCanvas() {
        if (canvas.length != gw() * gh()) canvas = new byte[gw() * gh()];
        else java.util.Arrays.fill(canvas, (byte) 0);
        undo.clear();
    }
    private boolean fillMode;
    private boolean painting;
    private int lastCx = -1;
    private int lastCy = -1;

    private static final class Page {
        int author = -1;
        String text;
        byte[] px;
    }
    private final Map<String, Page> cache = new java.util.concurrent.ConcurrentHashMap<>();
    private final Set<String> fetching = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Map<String, Long> fetchedAt = new HashMap<>();

    public GarticScreen(String action, String joinCode) {
        super(Component.literal("Gartic Phone"));
        this.myName = Minecraft.getInstance().getUser().getName();
        this.myUuid = Minecraft.getInstance().getUser().getProfileId().toString();
        clearSeats();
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

    private static Identifier block(String name) {
        return Identifier.withDefaultNamespace("textures/block/" + name + ".png");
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
            gn[i] = "";
            gu[i] = "";
            sb[i] = 0;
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
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < CODE_LEN; i++) s.append(CODE_CHARS.charAt(random.nextInt(CODE_CHARS.length())));
        String candidate = s.toString();
        relay.get(ROOMS + candidate).thenAccept(el -> {
            if (el != null && !el.isJsonNull()) {
                tryHost(attempt + 1);
                return;
            }
            code = candidate;
            JsonObject doc = new JsonObject();
            doc.addProperty("game", "garticphone");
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
                doc.addProperty("sb" + k, 0);
                doc.addProperty("gn" + k, "");
                doc.addProperty("gu" + k, "");
            }
            doc.addProperty("ord", "");
            doc.addProperty("ph", "play");
            doc.addProperty("rd", 0);
            doc.addProperty("rs", 0);
            doc.addProperty("rvc", 0);
            doc.addProperty("rvp", 0);
            doc.addProperty("v", 0);
            doc.addProperty("fm", false);
            doc.addProperty("started", false);
            relay.put(path(), doc).thenRun(() -> {
                mode = Mode.LOBBY;
                relay.delete(BANS + code);
                relay.delete(ART + code);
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
                if (!"garticphone".equals(str(o, "game", ""))) {
                    fail("That room isn't a Gartic Phone game.");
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
                    adoptSeatsOnly(o);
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
        ord = "";
        phase = "play";
        rd = 0;
        rs = 0;
        rvc = 0;
        rvp = 0;
        version = 0;
        lastRs = -1;
        submitted = false;
        stepping = false;
        hbMine = 0;
        cache.clear();
        fetching.clear();
        fetchedAt.clear();
        text.setLength(0);
        java.util.Arrays.fill(canvas, (byte) 0);
        undo.clear();
    }

    private int playerCount() {
        int n = 0;
        for (int i = 0; i < MAX; i++) if (!names[i].isEmpty()) n++;
        return n;
    }

    private void adoptSeatsOnly(JsonObject o) {
        for (int k = 0; k < MAX; k++) {
            names[k] = str(o, "n" + k, "");
            uuids[k] = str(o, "u" + k, "");
            joined[k] = lng(o, "jo" + k);
        }
        freehand = bool(o, "fm");
        computeHost();
    }

    private void adopt(JsonObject o) {
        adoptSeatsOnly(o);
        for (int k = 0; k < MAX; k++) {
            sb[k] = num(o, "sb" + k, 0);
            gn[k] = str(o, "gn" + k, "");
            gu[k] = str(o, "gu" + k, "");
        }
        ord = str(o, "ord", "");
        phase = str(o, "ph", "play");
        rd = num(o, "rd", 0);
        rs = num(o, "rs", 0);
        rvc = num(o, "rvc", 0);
        rvp = num(o, "rvp", 0);
        version = num(o, "v", 0);
        noteRound();
    }

    private int n() {
        return ord.length();
    }

    private boolean inGame(int seat) {
        return ord.indexOf((char) ('0' + seat)) >= 0;
    }

    private boolean present(int seat) {
        return !names[seat].isEmpty();
    }

    private int idxOf(int seat) {
        return ord.indexOf((char) ('0' + seat));
    }

    private int chainFor(int idx, int r) {
        int n = Math.max(1, n());
        return ((idx - r) % n + n) % n;
    }

    private boolean drawRound(int r) {
        return r % 2 == 1;
    }

    private long limitFor(int r) {
        return r == 0 ? WRITE_MS : drawRound(r) ? DRAW_MS : GUESS_MS;
    }

    private void noteRound() {
        if (rs == lastRs || rs == 0) return;
        lastRs = rs;
        roundStart = System.currentTimeMillis();
        submitted = false;
        submitError = "";
        text.setLength(0);
        fitCanvas();
        painting = false;
        fillMode = false;
        brushIdx = freehand ? 1 : 0;
        if (phase.equals("play")) GameSounds.play("minecraft:item.book.page_turn", 1.0f, 1.0f);
    }

    private static String encode(byte[] px) {
        StringBuilder s = new StringBuilder();
        int i = 0;
        while (i < px.length) {
            byte c = px[i];
            int run = 1;
            while (i + run < px.length && px[i + run] == c && run < 64) run++;
            s.append(Integer.toString(c, 16)).append(CNT.charAt(run - 1));
            i += run;
        }
        return s.toString();
    }

    private byte[] decode(String s) {
        byte[] px = new byte[gw() * gh()];
        int at = 0;
        for (int i = 0; i + 1 < s.length() && at < px.length; i += 2) {
            int c = Character.digit(s.charAt(i), 16);
            int run = CNT.indexOf(s.charAt(i + 1)) + 1;
            if (c < 0 || c >= PALETTE.length || run <= 0) break;
            for (int j = 0; j < run && at < px.length; j++) px[at++] = (byte) c;
        }
        return px;
    }

    private static JsonObject pageJson(int author, String txt, byte[] px) {
        JsonObject o = new JsonObject();
        o.addProperty("a", author);
        if (px == null) {
            o.addProperty("t", txt);
        } else {
            o.addProperty("k", "d");
            String e = encode(px);
            for (int i = 0, c = 0; i < e.length(); i += 190, c++) o.addProperty("d" + c, e.substring(i, Math.min(e.length(), i + 190)));
        }
        return o;
    }

    private Page pageFrom(JsonObject o) {
        Page p = new Page();
        p.author = num(o, "a", -1);
        if (o.has("t")) {
            p.text = str(o, "t", "");
        } else {
            StringBuilder e = new StringBuilder();
            for (int c = 0; o.has("d" + c); c++) e.append(str(o, "d" + c, ""));
            p.px = decode(e.toString());
        }
        return p;
    }

    private String artPath(int chain, int round) {
        return ART + code + "/" + chain + "_" + round;
    }

    private void want(int chain, int round) {
        String key = chain + "_" + round;
        long now = System.currentTimeMillis();
        if (cache.containsKey(key) || fetching.contains(key) || now - fetchedAt.getOrDefault(key, 0L) < 800) return;
        fetching.add(key);
        fetchedAt.put(key, now);
        relay.get(artPath(chain, round)).thenAccept(el -> {
            if (el != null && el.isJsonObject()) cache.put(key, pageFrom(el.getAsJsonObject()));
            fetching.remove(key);
        }).exceptionally(t -> {
            fetching.remove(key);
            return null;
        });
    }

    private Page page(int chain, int round) {
        return cache.get(chain + "_" + round);
    }

    private void startGame() {
        if (!isHost() || mode != Mode.LOBBY || playerCount() < MIN_PLAYERS) return;
        StringBuilder o = new StringBuilder();
        for (int k = 0; k < MAX; k++) if (!names[k].isEmpty()) o.append((char) ('0' + k));
        ord = o.toString();
        phase = "play";
        rd = 0;
        rs = 1;
        rvc = 0;
        rvp = 0;
        version++;
        JsonObject p = new JsonObject();
        for (int k = 0; k < MAX; k++) {
            sb[k] = 0;
            gn[k] = names[k];
            gu[k] = uuids[k];
            p.addProperty("sb" + k, 0);
            p.addProperty("gn" + k, names[k]);
            p.addProperty("gu" + k, uuids[k]);
        }
        p.addProperty("ord", ord);
        p.addProperty("ph", phase);
        p.addProperty("rd", rd);
        p.addProperty("rs", rs);
        p.addProperty("rvc", 0);
        p.addProperty("rvp", 0);
        p.addProperty("v", version);
        p.addProperty("started", true);
        cache.clear();
        fetching.clear();
        fetchedAt.clear();
        lastRs = -1;
        started = true;
        sawStarted = false;
        relay.delete(ART + code);
        relay.patch(path(), p).exceptionally(t -> {
            failNetwork(t);
            return null;
        });
        noteRound();
        mode = Mode.PLAY;
    }

    private void toggleArt() {
        if (!isHost() || mode != Mode.LOBBY) return;
        freehand = !freehand;
        JsonObject p = new JsonObject();
        p.addProperty("fm", freehand);
        relay.patch(path(), p);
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

    private void backToLobby() {
        version++;
        JsonObject p = new JsonObject();
        p.addProperty("started", false);
        p.addProperty("ord", "");
        p.addProperty("ph", "play");
        p.addProperty("rd", 0);
        p.addProperty("rs", 0);
        p.addProperty("rvc", 0);
        p.addProperty("rvp", 0);
        p.addProperty("v", version);
        for (int k = 0; k < MAX; k++) p.addProperty("sb" + k, 0);
        relay.patch(path(), p).thenCompose(v -> relay.delete(ART + code));
        toLobbyLocal();
    }

    private void toLobbyLocal() {
        ord = "";
        phase = "play";
        rd = 0;
        rs = 0;
        lastRs = -1;
        submitted = false;
        stepping = false;
        cache.clear();
        fetching.clear();
        fetchedAt.clear();
        started = false;
        lastJoined = playerCount();
        mode = Mode.LOBBY;
    }

    private String randomPrompt() {
        return PROMPTS[random.nextInt(PROMPTS.length)];
    }

    private void submit() {
        if (submitted || mode != Mode.PLAY || !phase.equals("play") || !inGame(mySeat)) return;
        submitted = true;
        submitError = "";
        int chain = chainFor(idxOf(mySeat), rd);
        final int round = rd;
        JsonObject page;
        if (drawRound(round)) {
            page = pageJson(mySeat, null, canvas.clone());
        } else {
            String t = text.toString().trim();
            if (t.isEmpty()) t = round == 0 ? randomPrompt() : "???";
            page = pageJson(mySeat, t, null);
        }
        relay.put(artPath(chain, round), page).thenCompose(v -> {
            JsonObject p = new JsonObject();
            p.addProperty("sb" + mySeat, round + 1);
            sb[mySeat] = round + 1;
            return relay.patch(path(), p);
        }).exceptionally(t -> {
            if (rd == round) {
                submitted = false;
                submitError = "Couldn't hand in - trying again";
            }
            return null;
        });
        GameSounds.play("minecraft:entity.experience_orb.pickup", 1.0f, 1.2f);
    }

    private void hostStep(long now) {
        if (stepping || !phase.equals("play") || n() == 0) return;
        boolean all = true;
        for (int i = 0; i < n(); i++) {
            int k = ord.charAt(i) - '0';
            if (present(k) && sb[k] < rd + 1) all = false;
        }
        if (!all && now - roundStart < limitFor(rd) + GRACE_MS) return;
        stepping = true;
        final int round = rd;
        java.util.concurrent.CompletableFuture<Void> chain = java.util.concurrent.CompletableFuture.completedFuture(null);
        for (int i = 0; i < n(); i++) {
            int k = ord.charAt(i) - '0';
            if (sb[k] >= round + 1) continue;
            int c = chainFor(i, round);
            JsonObject filler = drawRound(round) ? pageJson(k, null, new byte[gw() * gh()])
                    : pageJson(k, round == 0 ? randomPrompt() : "???", null);
            chain = chain.thenCompose(v -> relay.put(artPath(c, round), filler));
        }
        chain.thenCompose(v -> {
            JsonObject p = new JsonObject();
            version++;
            if (round + 1 < n()) {
                rd = round + 1;
                rs++;
                p.addProperty("rd", rd);
                p.addProperty("rs", rs);
            } else {
                phase = "reveal";
                rvc = 0;
                rvp = 0;
                p.addProperty("ph", phase);
                p.addProperty("rvc", 0);
                p.addProperty("rvp", 0);
                GameSounds.play("minecraft:entity.player.levelup", 1f, 1f);
            }
            p.addProperty("v", version);
            noteRound();
            return relay.patch(path(), p);
        }).whenComplete((v, t) -> stepping = false);
    }

    private void revealNext() {
        if (!isHost() || !phase.equals("reveal")) return;
        if (rvc >= n()) {
            backToLobby();
            return;
        }
        if (rvp + 1 < n()) {
            rvp++;
        } else {
            rvc++;
            rvp = 0;
        }
        version++;
        JsonObject p = new JsonObject();
        p.addProperty("rvc", rvc);
        p.addProperty("rvp", rvp);
        p.addProperty("v", version);
        relay.patch(path(), p);
        GameSounds.play("minecraft:item.book.page_turn", 1.0f, 1.0f);
    }

    private int submittedCount() {
        int c = 0;
        for (int i = 0; i < n(); i++) {
            int k = ord.charAt(i) - '0';
            if (present(k) && sb[k] >= rd + 1) c++;
        }
        return c;
    }

    private int presentInGame() {
        int c = 0;
        for (int i = 0; i < n(); i++) if (present(ord.charAt(i) - '0')) c++;
        return c;
    }

    private void tick(long now) {
        if (mode != Mode.LOBBY && mode != Mode.PLAY) return;

        if (!pollInFlight && now - lastPoll >= 400) {
            lastPoll = now;
            pollInFlight = true;
            relay.get(path()).thenAccept(el -> {
                incoming = el == null || !el.isJsonObject() ? new JsonObject() : el.getAsJsonObject();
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
            fail("The game was closed.");
            return;
        }

        {
            String mine = str(o, "u" + mySeat, "");
            if (mine.equals(myUuid)) seenSelf = true;
            else if (seenSelf) {
                if (mode == Mode.LOBBY) fail("You were removed from this game.", "You can't join it again.");
                else fail("You were removed from this game.");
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
                lastRs = -1;
                adopt(o);
                started = true;
                sawStarted = true;
                mode = Mode.PLAY;
            }
            return;
        }
        if (mode != Mode.PLAY) return;

        if (bool(o, "started")) {
            sawStarted = true;
        } else if (sawStarted) {
            adoptSeatsOnly(o);
            toLobbyLocal();
            return;
        } else {
            return;
        }
        if (num(o, "v", 0) >= version) adopt(o);
        else adoptSeatsOnly(o);
        for (int k = 0; k < MAX; k++) sb[k] = Math.max(sb[k], num(o, "sb" + k, 0));
        claimHost(o);

        if (isHost() && presentInGame() <= 1) {
            backToLobby();
            return;
        }
        if (phase.equals("play")) {
            int idx = idxOf(mySeat);
            if (idx >= 0) {
                if (!submitted && now - roundStart >= limitFor(rd)) submit();
                if (rd >= 1) want(chainFor(idx, rd), rd - 1);
            }
            if (isHost()) hostStep(now);
        } else {
            if (rvc < n()) {
                want(rvc, rvp);
                if (rvp + 1 < n()) want(rvc, rvp + 1);
                else if (rvc + 1 < n()) want(rvc + 1, 0);
            }
        }
    }

    @Override
    public void onClose() {
        if (relay != null && !code.isEmpty()) {
            if (mode == Mode.CONNECTING && mySeat == 0) {
                relay.delete(BANS + code).whenComplete((v, t) -> relay.delete(path()));
            } else if (mode == Mode.LOBBY || mode == Mode.PLAY) {
                int heir = -1;
                for (int k = 0; k < MAX; k++) {
                    if (k != mySeat && !names[k].isEmpty() && (heir < 0 || joined[k] < joined[heir])) heir = k;
                }
                if (isHost() && heir < 0) {
                    relay.delete(BANS + code).whenComplete((v, t) -> relay.delete(path()).thenCompose(x -> relay.delete(ART + code)));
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
        boolean shift = Keys.down(Keys.LEFT_SHIFT)
                || Keys.down(Keys.RIGHT_SHIFT);

        tick(now);
        Mode m = mode;
        if (errorGate.shouldRestart(m == Mode.ERROR)) {
            mode = Mode.MENU;
            m = Mode.MENU;
            error = new String[]{};
        }

        String controls = switch (m) {
            case ENTER_CODE -> "Type The Room Code     Enter: Join     Esc: Quit";
            case PLAY -> "Esc: Leave";
            default -> "Esc: Quit";
        };
        g.text(this.font, controls, (this.width - this.font.width(controls)) / 2, 15, 0xFFFFFFFF, true);

        tile(g, STONE, left, top, INNER_W, INNER_H);

        switch (m) {
            case MENU -> {
                if (button(g, cx - 60, top + 50, 120, 20, "Host A Game", mouseX, mouseY) && clicked) startHost();
                if (button(g, cx - 60, top + 78, 120, 20, "Join A Game", mouseX, mouseY) && clicked) {
                    typed.setLength(0);
                    mode = Mode.ENTER_CODE;
                }
                center(g, "/parlor join CODE", cx, top + 110, 0xFFFFFFFF);
                center(g, "3 to 8 players", cx, top + 126, 0xFFAAAAAA);
            }
            case ENTER_CODE -> {
                center(g, "Enter the room code", cx, top + 30, 0xFFFFFFFF);
                for (int k = Keys.A; k <= Keys.Z && typed.length() < CODE_LEN; k++) {
                    if (keyPressed[k]) typed.append((char) ('A' + (k - Keys.A)));
                }
                for (int k = Keys.NUM_0; k <= Keys.NUM_9 && typed.length() < CODE_LEN; k++) {
                    if (keyPressed[k]) typed.append((char) ('0' + (k - Keys.NUM_0)));
                }
                if ((keyPressed[Keys.BACKSPACE] || keyPressed[Keys.DELETE]) && typed.length() > 0) typed.setLength(typed.length() - 1);
                drawCode(g, typed.toString(), cx, top + 48);
                if ((keyPressed[Keys.ENTER] || keyPressed[Keys.KP_ENTER]) && typed.length() == CODE_LEN) startJoin(typed.toString(), 0);
                if (button(g, cx - 60, top + 90, 120, 20, "Join", mouseX, mouseY) && clicked && typed.length() == CODE_LEN) startJoin(typed.toString(), 0);
                if (button(g, cx - 60, top + 116, 120, 20, "Back", mouseX, mouseY) && clicked) mode = Mode.MENU;
            }
            case CONNECTING -> center(g, "Connecting...", cx, top + 80, 0xFFFFFFFF);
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
            case PLAY -> {
                if (phase.equals("reveal")) drawReveal(g, left, top, cx, mouseX, mouseY, clicked);
                else drawRound(g, left, top, cx, now, mouseX, mouseY, click, clicked, keyPressed, shift);
            }
        }

        WormScreen.frame(g, wx, wy, ww, wh);
        g.text(this.font, "Gartic Phone", wx + 8, wy + 6, 0xFF404040, false);
    }

    private void typeInto(StringBuilder sb, boolean[] keyPressed, boolean shift, long now) {
        for (int k = Keys.A; k <= Keys.Z && sb.length() < TEXT_MAX; k++) {
            if (keyPressed[k]) sb.append((char) ((shift ? 'A' : 'a') + (k - Keys.A)));
        }
        for (int k = Keys.NUM_0; k <= Keys.NUM_9 && sb.length() < TEXT_MAX; k++) {
            if (keyPressed[k]) sb.append(shift && k == Keys.NUM_1 ? '!' : (char) ('0' + (k - Keys.NUM_0)));
        }
        if (sb.length() < TEXT_MAX) {
            if (keyPressed[Keys.SPACE] && sb.length() > 0) sb.append(' ');
            if (keyPressed[Keys.APOSTROPHE]) sb.append('\'');
            if (keyPressed[Keys.COMMA]) sb.append(',');
            if (keyPressed[Keys.PERIOD]) sb.append('.');
            if (keyPressed[Keys.MINUS]) sb.append('-');
            if (keyPressed[Keys.SLASH]) sb.append(shift ? '?' : '/');
        }
        boolean back = Keys.down(Keys.BACKSPACE);
        if (keyPressed[Keys.BACKSPACE] && sb.length() > 0) {
            sb.setLength(sb.length() - 1);
            backspaceHeld = now;
            backspaceAt = now + 350;
        } else if (back && now >= backspaceAt && sb.length() > 0) {
            sb.setLength(sb.length() - 1);
            backspaceAt = now + 45;
        }
    }

    private void textBox(GuiGraphicsExtractor g, int x, int y, int w, long now) {
        g.fill(x - 1, y - 1, x + w + 1, y + 19, OUTLINE);
        g.fill(x, y, x + w, y + 18, 0xFF101010);
        String shown = fit(text.toString(), w - 10);
        boolean cursor = (now / 450) % 2 == 0 && !submitted;
        g.text(this.font, shown + (cursor ? "_" : ""), x + 5, y + 5, 0xFFFFFFFF, true);
    }

    private void drawRound(GuiGraphicsExtractor g, int left, int top, int cx, long now, int mouseX, int mouseY, boolean click, boolean clicked, boolean[] keyPressed, boolean shift) {
        int idx = idxOf(mySeat);
        if (idx < 0) {
            center(g, "Round in progress...", cx, top + 80, 0xFFFFFFFF);
            return;
        }
        long remaining = Math.max(0, limitFor(rd) - (now - roundStart));
        String timer = (remaining / 60000) + ":" + String.format("%02d", (remaining / 1000) % 60);
        g.text(this.font, "Round " + (rd + 1) + "/" + n(), left + 6, top + 4, 0xFFAAAAAA, true);
        g.text(this.font, timer, left + INNER_W - 6 - this.font.width(timer), top + 4, remaining < 10000 ? 0xFFFF5555 : 0xFFFFFFFF, true);

        boolean drawing = drawRound(rd);
        boolean editing = !submitted;
        if (!submitted) {
            if (rd == 0 || !drawing) typeInto(text, keyPressed, shift, now);
        }

        if (rd == 0) {
            center(g, "Write something for the others to draw", cx, top + 44, 0xFFFFFFFF);
            textBox(g, left + 16, top + 64, INNER_W - 32, now);
            center(g, text.length() + "/" + TEXT_MAX, cx, top + 86, 0xFFAAAAAA);
            if (editing && (keyPressed[Keys.ENTER] || keyPressed[Keys.KP_ENTER])) submit();
            if (editing && button(g, cx - 50, top + 104, 100, 18, "Done", mouseX, mouseY) && clicked) submit();
        } else if (drawing) {
            Page prev = page(chainFor(idx, rd), rd - 1);
            String prompt = prev == null ? "Loading..." : prev.text == null ? "(nothing)" : prev.text;
            List<String> lines = wrap("Draw: " + prompt, INNER_W - 12);
            for (int i = 0; i < Math.min(2, lines.size()); i++) center(g, lines.get(i), cx, top + 16 + i * 10, 0xFFFFFF55);
            drawPainter(g, left, top + 36, mouseX, mouseY, click, clicked, editing);
            if (editing && button(g, cx - 50, top + 170, 100, 18, "Done", mouseX, mouseY) && clicked) submit();
        } else {
            Page prev = page(chainFor(idx, rd), rd - 1);
            int px = left + (INNER_W - gw() * sc()) / 2;
            if (prev != null && prev.px != null) drawPixels(g, prev.px, px, top + 18, sc());
            else center(g, prev == null ? "Loading..." : "(nothing)", cx, top + 80, 0xFFFFFFFF);
            textBox(g, left + 8, top + 156, 190, now);
            if (editing && (keyPressed[Keys.ENTER] || keyPressed[Keys.KP_ENTER])) submit();
            if (editing && button(g, left + 204, top + 156, 54, 18, "Done", mouseX, mouseY) && clicked) submit();
        }
        if (!submitError.isEmpty()) center(g, submitError, cx, top + INNER_H - 12, 0xFFFF5555);
        if (submitted) {
            List<String> waiting = new ArrayList<>();
            for (int i = 0; i < n(); i++) {
                int k = ord.charAt(i) - '0';
                if (present(k) && sb[k] < rd + 1) waiting.add(names[k]);
            }
            String a = "Done! Waiting for the others";
            String b = submittedCount() + "/" + presentInGame() + (waiting.size() <= 2 && !waiting.isEmpty() ? "   " + String.join(", ", waiting) : "");
            banner(g, cx, top + 90, a, b, 0xFF55FF55);
        }
    }

    private void drawPainter(GuiGraphicsExtractor g, int left, int y, int mouseX, int mouseY, boolean click, boolean clicked, boolean editing) {
        int cxv = left + 4;
        drawPixels(g, canvas, cxv, y, sc());
        int cellX = (mouseX - cxv) / sc();
        int cellY = (mouseY - y) / sc();
        boolean inside = mouseX >= cxv && mouseY >= y && cellX >= 0 && cellX < gw() && cellY >= 0 && cellY < gh();
        if (editing) {
            if (!click) painting = false;
            if (clicked && inside) {
                pushUndo();
                if (fillMode) {
                    flood(cellX, cellY, (byte) color);
                } else {
                    painting = true;
                    lastCx = cellX;
                    lastCy = cellY;
                    stamp(cellX, cellY);
                }
            } else if (painting && click && inside) {
                line(lastCx, lastCy, cellX, cellY);
                lastCx = cellX;
                lastCy = cellY;
            } else if (painting && click) {
                int ex = Math.max(0, Math.min(gw() - 1, cellX));
                int ey = Math.max(0, Math.min(gh() - 1, cellY));
                line(lastCx, lastCy, ex, ey);
                lastCx = ex;
                lastCy = ey;
            }
        }
        int px = left + 202;
        for (int i = 0; i < PALETTE.length; i++) {
            int sx = px + (i % 3) * 19;
            int sy = y + (i / 3) * 19;
            boolean over = mouseX >= sx && mouseX < sx + 17 && mouseY >= sy && mouseY < sy + 17;
            GameCursor.hand(over && editing);
            g.fill(sx, sy, sx + 17, sy + 17, color == i ? 0xFFFFFFFF : OUTLINE);
            g.fill(sx + 1, sy + 1, sx + 16, sy + 16, over ? 0xFF000000 : OUTLINE);
            g.fill(sx + 2, sy + 2, sx + 15, sy + 15, PALETTE[i]);
            if (over && clicked && editing) color = i;
        }
        int by = y + 80;
        int[] sizes = brushSizes();
        for (int i = 0; i < sizes.length; i++) {
            int sx = px + i * 19;
            boolean over = mouseX >= sx && mouseX < sx + 17 && mouseY >= by && mouseY < by + 17;
            GameCursor.hand(over && editing);
            g.fill(sx, by, sx + 17, by + 17, brushIdx == i && !fillMode ? 0xFFFFFFFF : OUTLINE);
            g.fill(sx + 1, by + 1, sx + 16, by + 16, over ? 0xFF555555 : 0xFF2A2A2A);
            int d = freehand ? sizes[i] + 2 : sizes[i] * 3;
            g.fill(sx + 8 - d / 2, by + 8 - d / 2, sx + 8 - d / 2 + d, by + 8 - d / 2 + d, 0xFFFFFFFF);
            if (over && clicked && editing) {
                brushIdx = i;
                fillMode = false;
            }
        }
        int ty = by + 21;
        if (toolButton(g, px, ty, 57, 12, "Fill", fillMode, mouseX, mouseY, editing) && clicked && editing) fillMode = !fillMode;
        if (toolButton(g, px, ty + 14, 57, 12, "Undo", false, mouseX, mouseY, editing) && clicked && editing && !undo.isEmpty()) canvas = undo.pop();
        if (toolButton(g, px, ty + 28, 57, 12, "Clear", false, mouseX, mouseY, editing) && clicked && editing) {
            pushUndo();
            java.util.Arrays.fill(canvas, (byte) 0);
        }
    }

    private boolean toolButton(GuiGraphicsExtractor g, int x, int y, int w, int h, String label, boolean on, int mouseX, int mouseY, boolean enabled) {
        boolean over = mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
        GameCursor.hand(over && enabled);
        g.fill(x, y, x + w, y + h, on ? 0xFFFFFFFF : OUTLINE);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, over ? 0xFF555555 : 0xFF2A2A2A);
        g.text(this.font, label, x + (w - this.font.width(label)) / 2, y + (h - 8) / 2 + 1, 0xFFFFFFFF, true);
        return over;
    }

    private void pushUndo() {
        undo.push(canvas.clone());
        while (undo.size() > 20) undo.removeLast();
    }

    private void stamp(int x, int y) {
        int b = brush();
        if (freehand) {
            int r = b / 2;
            for (int dy = -r; dy <= r; dy++) {
                for (int dx = -r; dx <= r; dx++) {
                    if (dx * dx + dy * dy > r * r + r) continue;
                    int px = x + dx;
                    int py = y + dy;
                    if (px >= 0 && px < gw() && py >= 0 && py < gh()) canvas[py * gw() + px] = (byte) color;
                }
            }
            return;
        }
        int r0 = -(b - 1) / 2;
        for (int dy = 0; dy < b; dy++) {
            for (int dx = 0; dx < b; dx++) {
                int px = x + r0 + dx;
                int py = y + r0 + dy;
                if (px >= 0 && px < gw() && py >= 0 && py < gh()) canvas[py * gw() + px] = (byte) color;
            }
        }
    }

    private void line(int x0, int y0, int x1, int y1) {
        int dx = Math.abs(x1 - x0);
        int dy = Math.abs(y1 - y0);
        int sx = x0 < x1 ? 1 : -1;
        int sy = y0 < y1 ? 1 : -1;
        int err = dx - dy;
        int x = x0;
        int y = y0;
        for (int guard = 0; guard < 600; guard++) {
            stamp(x, y);
            if (x == x1 && y == y1) break;
            int e2 = 2 * err;
            if (e2 > -dy) {
                err -= dy;
                x += sx;
            }
            if (e2 < dx) {
                err += dx;
                y += sy;
            }
        }
    }

    private void flood(int x, int y, byte to) {
        byte from = canvas[y * gw() + x];
        if (from == to) return;
        ArrayDeque<Integer> stack = new ArrayDeque<>();
        stack.push(y * gw() + x);
        while (!stack.isEmpty()) {
            int at = stack.pop();
            if (canvas[at] != from) continue;
            canvas[at] = to;
            int px = at % gw();
            int py = at / gw();
            if (px > 0) stack.push(at - 1);
            if (px < gw() - 1) stack.push(at + 1);
            if (py > 0) stack.push(at - gw());
            if (py < gh() - 1) stack.push(at + gw());
        }
    }

    private void drawPixels(GuiGraphicsExtractor g, byte[] px, int x, int y, int s) {
        g.fill(x - 1, y - 1, x + gw() * s + 1, y + gh() * s + 1, OUTLINE);
        for (int cy = 0; cy < gh(); cy++) {
            int c = 0;
            while (c < gw()) {
                byte v = px[cy * gw() + c];
                int e = c + 1;
                while (e < gw() && px[cy * gw() + e] == v) e++;
                g.fill(x + c * s, y + cy * s, x + e * s, y + (cy + 1) * s, PALETTE[v]);
                c = e;
            }
        }
    }

    private void drawReveal(GuiGraphicsExtractor g, int left, int top, int cx, int mouseX, int mouseY, boolean clicked) {
        if (rvc >= n()) {
            drawSummary(g, left, top, cx, mouseX, mouseY, clicked);
            return;
        }
        int owner = rvc < n() ? ord.charAt(rvc) - '0' : 0;
        String ownerName = gn[owner].isEmpty() ? "?" : gn[owner];
        center(g, fit(ownerName + "'s chain", INNER_W - 60), cx, top + 4, 0xFFFFFFFF);
        String pg = (rvp + 1) + "/" + n();
        g.text(this.font, pg, left + INNER_W - 6 - this.font.width(pg), top + 4, 0xFFAAAAAA, true);
        Page p = page(rvc, rvp);
        if (p != null) {
            int a = p.author >= 0 && p.author < MAX ? p.author : owner;
            PlayerHead.draw(g, gu[a], left + 8, top + 17, 12);
            String verb = rvp == 0 ? " wrote" : rvp % 2 == 1 ? " drew" : " guessed";
            g.text(this.font, fit(gn[a], 130) + verb, left + 24, top + 19, 0xFFFFFF55, true);
        }
        if (p == null) {
            center(g, "Loading...", cx, top + 90, 0xFFFFFFFF);
        } else if (p.px != null) {
            drawPixels(g, p.px, left + (INNER_W - gw() * sc()) / 2, top + 34, sc());
        } else {
            g.fill(left + 12, top + 50, left + INNER_W - 12, top + 130, 0xFF101010);
            List<String> lines = wrap(p.text, INNER_W - 36);
            int y = top + 90 - lines.size() * 5;
            for (String l : lines) {
                center(g, l, cx, y, 0xFFFFFFFF);
                y += 10;
            }
        }
        if (isHost()) {
            if (button(g, cx - 55, top + 172, 110, 18, "Next", mouseX, mouseY) && clicked) revealNext();
        } else {
            center(g, "The host flips the pages", cx, top + 177, 0xFFAAAAAA);
        }
    }

    private volatile String saveMsg = "";
    private volatile long saveMsgAt;
    private boolean saving;

    private void drawSummary(GuiGraphicsExtractor g, int left, int top, int cx, int mouseX, int mouseY, boolean clicked) {
        center(g, "That's every chain!", cx, top + 4, 0xFFFFFFFF);
        center(g, "Save the ones you want to your screenshots folder", cx, top + 16, 0xFFAAAAAA);
        for (int c = 0; c < n() && c < MAX; c++) {
            int col = c / 4;
            int row = c % 4;
            int x = left + 6 + col * 130;
            int y = top + 34 + row * 22;
            int owner = ord.charAt(c) - '0';
            PlayerHead.draw(g, gu[owner], x, y + 2, 14);
            g.text(this.font, fit(gn[owner], 52), x + 18, y + 5, 0xFFFFFFFF, true);
            if (button(g, x + 74, y, 46, 18, "Save", mouseX, mouseY) && clicked) saveChains(List.of(c));
        }
        if (n() > 1 && button(g, cx - 55, top + 126, 110, 18, "Save All", mouseX, mouseY) && clicked) {
            List<Integer> all = new ArrayList<>();
            for (int c = 0; c < n(); c++) all.add(c);
            saveChains(all);
        }
        long now = System.currentTimeMillis();
        if (!saveMsg.isEmpty() && (saving || now - saveMsgAt < 8000)) center(g, fit(saveMsg, INNER_W - 8), cx, top + 152, saving ? 0xFFFFFF55 : 0xFF55FF55);
        if (isHost()) {
            if (button(g, cx - 55, top + 172, 110, 18, "Back To Lobby", mouseX, mouseY) && clicked) revealNext();
        } else {
            center(g, "Waiting for the host to go back to the lobby", cx, top + 177, 0xFFAAAAAA);
        }
    }

    private void saveChains(List<Integer> chains) {
        if (saving) return;
        saving = true;
        saveMsg = "Saving...";
        saveMsgAt = System.currentTimeMillis();
        final int players = n();
        final boolean fh = freehand;
        java.util.concurrent.CompletableFuture<?>[] waits = new java.util.concurrent.CompletableFuture<?>[chains.size() * players];
        int w = 0;
        for (int c : chains) {
            for (int r = 0; r < players; r++) {
                final String key = c + "_" + r;
                if (cache.containsKey(key)) {
                    waits[w++] = java.util.concurrent.CompletableFuture.completedFuture(null);
                } else {
                    waits[w++] = relay.get(artPath(c, r)).thenAccept(el -> {
                        if (el != null && el.isJsonObject()) cache.put(key, pageFrom(el.getAsJsonObject()));
                    });
                }
            }
        }
        java.util.concurrent.CompletableFuture.allOf(waits).thenRun(() -> {
            try {
                java.nio.file.Path dir = net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().resolve("screenshots");
                java.nio.file.Files.createDirectories(dir);
                String stamp = new java.text.SimpleDateFormat("yyyy-MM-dd_HH.mm.ss").format(new java.util.Date());
                int saved = 0;
                for (int c : chains) {
                    List<ChainImage.Entry> pages = new ArrayList<>();
                    for (int r = 0; r < players; r++) {
                        Page pg = cache.get(c + "_" + r);
                        int a = pg != null && pg.author >= 0 && pg.author < MAX ? pg.author : -1;
                        String by = a >= 0 && !gn[a].isEmpty() ? gn[a] : "?";
                        pages.add(new ChainImage.Entry(by, pg == null ? "(missing)" : pg.text, pg == null ? null : pg.px));
                    }
                    int owner = ord.charAt(c) - '0';
                    String ownerName = gn[owner].isEmpty() ? "player" : gn[owner];
                    byte[] png = ChainImage.render(ownerName, pages, PALETTE, fh ? 192 : 48, fh ? 128 : 32);
                    String safe = ownerName.replaceAll("[^A-Za-z0-9_-]", "");
                    java.nio.file.Files.write(dir.resolve(stamp + "_gartic-phone-" + safe + ".png"), png);
                    saved++;
                }
                saveMsg = saved == 1 ? "Saved to your screenshots folder" : "Saved " + saved + " pictures to your screenshots folder";
                GameSounds.play("minecraft:entity.experience_orb.pickup", 1.0f, 1.2f);
            } catch (Throwable t) {
                System.err.println("[Parlor] Couldn't save the chain: " + t);
                saveMsg = "Couldn't save: " + t.getClass().getSimpleName();
            }
            saveMsgAt = System.currentTimeMillis();
            saving = false;
        }).exceptionally(t -> {
            saveMsg = "Couldn't fetch the pages";
            saveMsgAt = System.currentTimeMillis();
            saving = false;
            return null;
        });
    }

    private void drawLobby(GuiGraphicsExtractor g, int left, int top, int cx, int mouseX, int mouseY, boolean clicked) {
        center(g, "Room code", cx, top + 3, 0xFFFFFFFF);
        drawCode(g, code, cx, top + 14);
        boolean host = isHost();
        String artLabel = freehand ? "Art: Freehand" : "Art: Pixels";
        if (host) {
            if (button(g, left + 6, top + 14, 84, 18, artLabel, mouseX, mouseY) && clicked) toggleArt();
        } else {
            g.text(this.font, artLabel, left + 8, top + 19, 0xFFAAAAAA, true);
        }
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
            boolean ok = playerCount() >= MIN_PLAYERS;
            if (ok) {
                if (button(g, cx - 60, top + 116, 120, 18, "Start Game (" + playerCount() + ")", mouseX, mouseY) && clicked) startGame();
            } else {
                g.blitSprite(RenderPipelines.GUI_TEXTURED, BUTTON_OFF, cx - 60, top + 116, 120, 18);
                center(g, "Need 3+ players", cx, top + 121, 0xFFA0A0A0);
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
