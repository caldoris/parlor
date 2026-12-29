package caldoris.parlor;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

final class BankClient {
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
    private static final Executor THREAD = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "parlor-bank");
        t.setDaemon(true);
        return t;
    });

    private BankClient() {
    }

    static boolean available() {
        return RelayConfig.isConfigured();
    }

    private static String url(String endpoint) {
        URI u = URI.create(RelayConfig.AUTH_SERVICE_URL.trim());
        return u.getScheme() + "://" + u.getAuthority() + "/api/" + endpoint;
    }

    static CompletableFuture<JsonObject> call(String action, int bet) {
        JsonObject body = new JsonObject();
        body.addProperty("action", action);
        body.addProperty("bet", bet);
        return post("blackjack", body);
    }

    static CompletableFuture<JsonObject> poker(String action, String code) {
        JsonObject body = new JsonObject();
        body.addProperty("action", action);
        body.addProperty("code", code);
        return post("poker", body);
    }

    static CompletableFuture<JsonObject> game(String game, String action, String code, JsonObject extra) {
        JsonObject body = extra == null ? new JsonObject() : extra.deepCopy();
        body.addProperty("game", game);
        body.addProperty("action", action);
        body.addProperty("code", code);
        return post("game", body);
    }

    private static CompletableFuture<JsonObject> post(String endpoint, JsonObject body) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                HttpRequest req = HttpRequest.newBuilder(URI.create(url(endpoint))).timeout(Duration.ofSeconds(15))
                        .header("Content-Type", "application/json")
                        .header("Authorization", "Bearer " + RelayAuth.token())
                        .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build();
                HttpResponse<String> r = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
                JsonObject o;
                try {
                    o = JsonParser.parseString(r.body()).getAsJsonObject();
                } catch (RuntimeException e) {
                    throw new IOException("The bank answered with something unexpected (" + r.statusCode() + ").");
                }
                if (r.statusCode() / 100 != 2) {
                    String why = o.has("error") ? o.get("error").getAsString() : "error " + r.statusCode();
                    throw new IOException(why);
                }
                return o;
            } catch (IOException | InterruptedException e) {
                throw new CompletionException(e);
            }
        }, THREAD);
    }
}
