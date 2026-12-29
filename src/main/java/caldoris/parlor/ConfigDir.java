package caldoris.parlor;

import net.fabricmc.loader.api.FabricLoader;

import java.nio.file.Path;

public final class ConfigDir {
    private ConfigDir() {}

    public static final String NAME = "parlor";

    public static Path get() {
        return FabricLoader.getInstance().getConfigDir().resolve(NAME);
    }
}
