package caldoris.parlor;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public final class Locks {
    private Locks() {}

    public static final List<String> ALL_KEYS = List.of(
            "game", "game.worm", "game.connect4", "game.checkers", "game.tictactoe", "game.chess", "game.minesweeper",
            "game.sudoku", "game.dino", "game.battleship", "game.crazyeights", "game.poker", "game.wordle",
            "game.blockblast", "game.blackjack", "game.garticphone");

    private static final Set<String> disabled = ConcurrentHashMap.newKeySet();

    public static boolean isDisabled(String key) {
        if (disabled.contains(key)) return true;
        int dot = key.indexOf('.');
        return dot > 0 && disabled.contains(key.substring(0, dot));
    }

    public static void set(List<String> keys) {
        disabled.clear();
        for (String k : keys) disabled.add(k.toLowerCase());
    }

    public static void clear() {
        disabled.clear();
    }
}
