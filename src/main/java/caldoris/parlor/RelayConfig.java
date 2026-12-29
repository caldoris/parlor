package caldoris.parlor;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

final class RelayConfig {
    private static final Properties PROPS = load();

    static final String API_KEY = PROPS.getProperty("apiKey", "").trim();
    static final String AUTH_SERVICE_URL = PROPS.getProperty("authServiceUrl", "").trim();
    static final String DATABASE_URL = PROPS.getProperty("databaseUrl", "").trim();

    static boolean isConfigured() {
        return !API_KEY.isEmpty() && !AUTH_SERVICE_URL.isEmpty() && !DATABASE_URL.isEmpty();
    }

    private static Properties load() {
        Properties props = new Properties();
        try (InputStream in = RelayConfig.class.getResourceAsStream("/parlor-firebase.properties")) {
            if (in != null) props.load(in);
        } catch (IOException e) {
            System.err.println("[Parlor] Could not read parlor-firebase.properties: " + e);
        }
        return props;
    }

    private RelayConfig() {
    }
}
