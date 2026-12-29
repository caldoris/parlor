package caldoris.parlor;

import caldoris.parlor.ConfigDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

final class GameStore {
    private GameStore() {
    }

    static int load(String file) {
        try {
            return Math.max(0, Integer.parseInt(Files.readString(ConfigDir.get().resolve(file)).trim()));
        } catch (Exception e) {
            return 0;
        }
    }

    static void save(String file, int value) {
        try {
            Path p = ConfigDir.get().resolve(file);
            Files.createDirectories(p.getParent());
            Files.writeString(p, Integer.toString(value));
        } catch (IOException ignored) {
        }
    }

    static String loadText(String file) {
        try {
            return Files.readString(ConfigDir.get().resolve(file));
        } catch (Exception e) {
            return null;
        }
    }

    static void saveText(String file, String text) {
        try {
            Path p = ConfigDir.get().resolve(file);
            Files.createDirectories(p.getParent());
            Files.writeString(p, text);
        } catch (IOException ignored) {
        }
    }

    static void delete(String file) {
        try {
            Files.deleteIfExists(ConfigDir.get().resolve(file));
        } catch (IOException ignored) {
        }
    }
}
