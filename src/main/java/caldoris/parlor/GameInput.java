package caldoris.parlor;

final class GameInput {
    private static final int KEYS = Keys.LAST + 1;
    private final boolean[] prev = new boolean[KEYS + 3];
    private long deadSince = -1;

    private static boolean ignored(int k) {
        if (k == Keys.ESCAPE || k == Keys.TAB || k == Keys.PRINT_SCREEN
                || k == Keys.LEFT_ALT || k == Keys.RIGHT_ALT
                || k == Keys.LEFT_SUPER || k == Keys.RIGHT_SUPER
                || k == Keys.F2) return true;
        return k == screenshotKey();
    }

    private static int shotKey = Integer.MIN_VALUE;
    private static long shotAt;

    private static int screenshotKey() {
        long now = System.currentTimeMillis();
        if (shotKey != Integer.MIN_VALUE && now - shotAt < 2000) return shotKey;
        shotAt = now;
        shotKey = -1;
        try {
            Object opts = net.minecraft.client.Minecraft.getInstance().options;
            Object mapping = opts.getClass().getField("keyScreenshot").get(opts);
            String id = String.valueOf(mapping.getClass().getMethod("saveString").invoke(mapping));
            if (id.startsWith("key.keyboard.")) {
                String name = id.substring("key.keyboard.".length());
                if (name.matches("f\\d{1,2}")) shotKey = Keys.F1 + Integer.parseInt(name.substring(1)) - 1;
                else if (name.equals("print.screen")) shotKey = Keys.PRINT_SCREEN;
                else if (name.length() == 1) shotKey = Character.toUpperCase(name.charAt(0));
            }
        } catch (Throwable ignored) {
        }
        return shotKey;
    }

    boolean shouldRestart(boolean dead) {
        boolean fresh = false;
        for (int k = Keys.SPACE; k <= Keys.LAST; k++) {
            boolean now = !ignored(k) && Keys.down(k);
            if (now && !prev[k]) fresh = true;
            prev[k] = now;
        }
        for (int b = 0; b <= 2; b++) {
            boolean now = Keys.mouseDown(b);
            if (now && !prev[KEYS + b]) fresh = true;
            prev[KEYS + b] = now;
        }
        long t = System.currentTimeMillis();
        if (!dead) {
            deadSince = -1;
            return false;
        }
        if (deadSince < 0) deadSince = t;
        return fresh && t - deadSince >= 400;
    }
}
