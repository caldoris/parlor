package caldoris.parlor;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

final class GameRelay {
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private static final Executor AUTH_THREAD = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "parlor-relay");
        t.setDaemon(true);
        return t;
    });

    private final String base;

    private GameRelay(String base) {
        this.base = base;
    }

    static GameRelay load() {
        if (!RelayConfig.isConfigured()) return null;
        String url = RelayConfig.DATABASE_URL.trim();
        while (url.endsWith("/")) url = url.substring(0, url.length() - 1);
        return new GameRelay(url);
    }

    private static String shorten(String s) {
        if (s == null) return "";
        return s.length() > 120 ? s.substring(0, 120) + "..." : s;
    }

    private CompletableFuture<String> token() {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return RelayAuth.token();
            } catch (Exception e) {
                throw new CompletionException(e);
            }
        }, AUTH_THREAD);
    }

    private URI uri(String path, String token) {
        return URI.create(base + "/" + path + ".json?auth=" + URLEncoder.encode(token, StandardCharsets.UTF_8));
    }

    CompletableFuture<JsonElement> get(String path) {
        return token().thenCompose(tok -> {
            HttpRequest r = HttpRequest.newBuilder(uri(path, tok)).timeout(Duration.ofSeconds(6)).GET().build();
            return HTTP.sendAsync(r, HttpResponse.BodyHandlers.ofString());
        }).thenApply(resp -> {
            if (resp.statusCode() / 100 != 2) throw new IllegalStateException("The database answered " + resp.statusCode() + ": " + shorten(resp.body()));
            return JsonParser.parseString(resp.body());
        });
    }

    CompletableFuture<Void> put(String path, JsonObject body) {
        return send("PUT", path, body.toString());
    }

    CompletableFuture<Void> patch(String path, JsonObject body) {
        return send("PATCH", path, body.toString());
    }

    CompletableFuture<Void> delete(String path) {
        return send("DELETE", path, null);
    }

    private CompletableFuture<Void> send(String method, String path, String json) {
        return token().thenCompose(tok -> {
            HttpRequest.Builder b = HttpRequest.newBuilder(uri(path, tok)).timeout(Duration.ofSeconds(6));
            b.method(method, json == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json));
            if (json != null) b.header("Content-Type", "application/json");
            return HTTP.sendAsync(b.build(), HttpResponse.BodyHandlers.ofString());
        }).thenApply(resp -> {
            if (resp.statusCode() / 100 != 2) throw new IllegalStateException("The database answered " + resp.statusCode() + ": " + shorten(resp.body()));
            return null;
        });
    }
}
