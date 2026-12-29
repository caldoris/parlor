package caldoris.parlor;

import net.minecraft.client.Minecraft;

public final class JoinRouter {
    private JoinRouter() {
    }

    public static void open(String rawCode) {
        String code = rawCode.trim().toUpperCase();
        GameRelay relay = GameRelay.load();
        if (relay == null) {
            ParlorClient.pendingScreen = new TicTacToeScreen("join", code);
            return;
        }
        relay.get("parlor-rooms/" + code + "/game").thenAccept(el -> {
            String game = el != null && el.isJsonPrimitive() ? el.getAsString() : "";
            Minecraft.getInstance().execute(() -> ParlorClient.pendingScreen = switch (game) {
                case "checkers" -> new CheckersScreen("join", code);
                case "chess" -> new ChessScreen("join", code);
                case "connect4" -> new ConnectFourScreen("join", code);
                case "crazyeights" -> new CrazyEightsScreen("join", code);
                case "poker" -> new PokerScreen("join", code);
                case "garticphone" -> new GarticScreen("join", code);
                case "battleship" -> new BattleshipScreen("join", code);
                default -> new TicTacToeScreen("join", code);
            });
        }).exceptionally(t -> {
            Minecraft.getInstance().execute(() -> ParlorClient.pendingScreen = new TicTacToeScreen("join", code));
            return null;
        });
    }
}
