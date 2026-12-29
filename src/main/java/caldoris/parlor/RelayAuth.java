package caldoris.parlor;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.HexFormat;
import java.util.UUID;

final class RelayAuth {
    private static final String IDENTITY_TOOLKIT = "https://identitytoolkit.googleapis.com/v1";
    private static final String SECURE_TOKEN = "https://securetoken.googleapis.com/v1";
    private static final String MOJANG_JOIN = "https://sessionserver.mojang.com/session/minecraft/join";
    private static final String FILE = "relay-auth.txt";
    private static final long FAILURE_BACKOFF_MS = 60_000L;

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private static final SecureRandom RANDOM = new SecureRandom();

    private static boolean loaded;
    private static String uid;
    private static String idToken;
    private static String refreshToken;
    private static long expiresAt;
    private static long failedAt;
    private static long retryDelay = FAILURE_BACKOFF_MS;
    private static IOException lastFailure;

    private RelayAuth() {
    }

    static UUID localUuid() {
        return Minecraft.getInstance().getUser().getProfileId();
    }

    static synchronized String token() throws IOException, InterruptedException {
        if (!loaded) {
            loaded = true;
            loadCache();
        }
        String expected = localUuid().toString();
        if (!expected.equals(uid) || refreshToken == null) {
            signIn(expected);
            return idToken;
        }
        if (idToken != null && System.currentTimeMillis() < expiresAt - 5 * 60_000L) return idToken;
        try {
            refresh();
        } catch (IOException e) {
            signIn(expected);
        }
        return idToken;
    }

    private static void signIn(String expected) throws IOException, InterruptedException {
        if (lastFailure != null && System.currentTimeMillis() - failedAt < retryDelay) throw lastFailure;
        try {
            String custom = fetchCustomToken();
            JsonObject body = new JsonObject();
            body.addProperty("token", custom);
            body.addProperty("returnSecureToken", true);
            HttpResponse<String> r = post(IDENTITY_TOOLKIT + "/accounts:signInWithCustomToken?key=" + RelayConfig.API_KEY,
                    "application/json", body.toString());
            if (r.statusCode() / 100 != 2) throw new IOException("Firebase sign-in failed (" + r.statusCode() + ")");
            JsonObject o = JsonParser.parseString(r.body()).getAsJsonObject();
            long secs = o.has("expiresIn") ? Long.parseLong(o.get("expiresIn").getAsString()) : 3600;
            save(expected, o.get("idToken").getAsString(), o.get("refreshToken").getAsString(), System.currentTimeMillis() + secs * 1000);
            lastFailure = null;
        } catch (IOException e) {
            failedAt = System.currentTimeMillis();
            retryDelay = e.getMessage() != null && e.getMessage().contains("(429") ? 5 * 60_000L : FAILURE_BACKOFF_MS;
            lastFailure = e;
            throw e;
        } catch (RuntimeException e) {
            IOException wrapped = new IOException("Unexpected answer while signing in: " + e, e);
            failedAt = System.currentTimeMillis();
            retryDelay = FAILURE_BACKOFF_MS;
            lastFailure = wrapped;
            throw wrapped;
        }
    }

    private static String fetchCustomToken() throws IOException, InterruptedException {
        byte[] raw = new byte[16];
        RANDOM.nextBytes(raw);
        String serverId = HexFormat.of().formatHex(raw);
        var user = Minecraft.getInstance().getUser();

        JsonObject join = new JsonObject();
        join.addProperty("accessToken", user.getAccessToken());
        join.addProperty("selectedProfile", user.getProfileId().toString().replace("-", ""));
        join.addProperty("serverId", serverId);
        HttpResponse<String> joined = post(MOJANG_JOIN, "application/json", join.toString());
        if (joined.statusCode() == 429) {
            throw new IOException("Mojang is rate-limiting logins right now (429); it clears after a few minutes.");
        }
        if (joined.statusCode() / 100 != 2) {
            throw new IOException("Mojang didn't accept your Minecraft login (" + joined.statusCode() + "). Offline accounts can't play online games.");
        }

        JsonObject ask = new JsonObject();
        ask.addProperty("username", user.getName());
        ask.addProperty("serverId", serverId);
        HttpResponse<String> answer = post(loginCheckUrl(), "application/json", ask.toString());
        if (answer.statusCode() / 100 != 2) {
            throw new IOException("The login check refused (" + answer.statusCode() + "): " + explain(answer.body()));
        }
        try {
            return JsonParser.parseString(answer.body()).getAsJsonObject().get("token").getAsString();
        } catch (RuntimeException e) {
            throw new IOException("The login check answered with something unexpected.", e);
        }
    }

    private static String explain(String body) {
        if (body == null || body.isBlank()) return "(no explanation)";
        try {
            JsonObject o = JsonParser.parseString(body).getAsJsonObject();
            if (o.has("error")) return o.get("error").getAsString();
        } catch (RuntimeException ignored) {
        }
        return body.length() > 200 ? body.substring(0, 200) + "..." : body;
    }

    private static String loginCheckUrl() {
        String url = RelayConfig.AUTH_SERVICE_URL.trim();
        String path = URI.create(url).getPath();
        if (path == null || path.isEmpty() || path.equals("/")) {
            return (url.endsWith("/") ? url.substring(0, url.length() - 1) : url) + "/api/login";
        }
        return url;
    }

    private static void refresh() throws IOException, InterruptedException {
        IOException last = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                HttpResponse<String> r = post(SECURE_TOKEN + "/token?key=" + RelayConfig.API_KEY,
                        "application/x-www-form-urlencoded", "grant_type=refresh_token&refresh_token=" + refreshToken);
                if (r.statusCode() / 100 != 2) throw new IOException("Token refresh failed (" + r.statusCode() + ")");
                JsonObject o = JsonParser.parseString(r.body()).getAsJsonObject();
                long secs = Long.parseLong(o.get("expires_in").getAsString());
                save(uid, o.get("id_token").getAsString(), o.get("refresh_token").getAsString(), System.currentTimeMillis() + secs * 1000);
                return;
            } catch (IOException | RuntimeException e) {
                last = e instanceof IOException io ? io : new IOException(e);
                Thread.sleep(400L * (attempt + 1));
            }
        }
        throw last;
    }

    private static HttpResponse<String> post(String url, String contentType, String body) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15))
                .header("Content-Type", contentType).POST(HttpRequest.BodyPublishers.ofString(body)).build();
        try {
            return HTTP.send(req, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new IOException("Couldn't reach " + URI.create(url).getHost() + ".", e);
        }
    }

    private static void loadCache() {
        String t = GameStore.loadText(FILE);
        if (t == null) return;
        try {
            String[] l = t.split("\\R");
            uid = l[0].trim();
            idToken = l[1].trim();
            refreshToken = l[2].trim();
            expiresAt = Long.parseLong(l[3].trim());
        } catch (Exception e) {
            uid = idToken = refreshToken = null;
        }
    }

    private static void save(String u, String id, String refresh, long exp) {
        uid = u;
        idToken = id;
        refreshToken = refresh;
        expiresAt = exp;
        GameStore.saveText(FILE, u + "\n" + id + "\n" + refresh + "\n" + exp + "\n");
    }
}
