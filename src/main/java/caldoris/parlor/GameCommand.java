package caldoris.parlor;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;

public final class GameCommand {
    private GameCommand() {}

    static LiteralArgumentBuilder<FabricClientCommandSource> literal(String name) {
        return LiteralArgumentBuilder.literal(name);
    }

    static <T> RequiredArgumentBuilder<FabricClientCommandSource, T> argument(String name, com.mojang.brigadier.arguments.ArgumentType<T> type) {
        return RequiredArgumentBuilder.argument(name, type);
    }

    static Command<FabricClientCommandSource> gated(String key, Command<FabricClientCommandSource> inner) {
        return ctx -> {
            if (Locks.isDisabled(key)) {
                GameChat.send(ctx.getSource(), GameChat.white("This feature (" + key + ") is disabled by the server."));
                return 0;
            }
            return inner.run(ctx);
        };
    }

    private static final String[][] GAME_LIST = {
            {"Battleship", "battleship"}, {"Blackjack", "blackjack"}, {"Block Blast", "blockblast"},
            {"Checkers", "checkers"}, {"Chess", "chess"}, {"Connect 4", "connect4"},
            {"Crazy Eights", "crazyeights"}, {"Dino", "dino"}, {"Gartic Phone", "garticphone"},
            {"Minesweeper", "minesweeper"}, {"Poker", "poker"}, {"Sudoku", "sudoku"},
            {"Tic Tac Toe", "tictactoe"}, {"Wordle", "wordle"}, {"Worm", "worm"}};

    static void sendGameList(FabricClientCommandSource source) {
        GameChat.send(source, GameChat.aqua("=== Parlor ==="));
        for (String[] g : GAME_LIST) {
            String command = "/parlor " + g[1];
            GameChat.send(source, Component.literal(g[0]).withStyle(style -> style
                    .withColor(ChatFormatting.WHITE)
                    .withClickEvent(new ClickEvent.RunCommand(command))
                    .withHoverEvent(new HoverEvent.ShowText(Component.literal("Click to play " + g[0])))));
        }
    }

    static LiteralArgumentBuilder<FabricClientCommandSource> build() {
        LiteralArgumentBuilder<FabricClientCommandSource> root = literal("parlor");
        root.executes(gated("game", ctx -> {
            sendGameList(ctx.getSource());
            return 1;
        }));
        root.then(literal("worm").executes(gated("game.worm", ctx -> {
            ParlorClient.pendingScreen = new WormScreen();
            return 1;
        })));
        root.then(literal("blockblast").executes(gated("game.blockblast", ctx -> {
            ParlorClient.pendingScreen = new BlockBlastScreen();
            return 1;
        })));
        root.then(literal("minesweeper").executes(gated("game.minesweeper", ctx -> {
            ParlorClient.pendingScreen = new MinesweeperScreen();
            return 1;
        })));
        root.then(literal("sudoku").executes(gated("game.sudoku", ctx -> {
            ParlorClient.pendingScreen = new SudokuScreen();
            return 1;
        })));
        root.then(literal("dino").executes(gated("game.dino", ctx -> {
            ParlorClient.pendingScreen = new DinoScreen();
            return 1;
        })));
        root.then(literal("wordle").executes(gated("game.wordle", ctx -> {
            ParlorClient.pendingScreen = new WordleScreen();
            return 1;
        })));
        root.then(literal("tictactoe")
                .executes(gated("game.tictactoe", ctx -> {
                    ParlorClient.pendingScreen = new TicTacToeScreen(null, null);
                    return 1;
                }))
                .then(literal("host").executes(gated("game.tictactoe", ctx -> {
                    ParlorClient.pendingScreen = new TicTacToeScreen("host", null);
                    return 1;
                })))
                );
        root.then(literal("checkers")
                .executes(gated("game.checkers", ctx -> {
                    ParlorClient.pendingScreen = new CheckersScreen(null, null);
                    return 1;
                }))
                .then(literal("host").executes(gated("game.checkers", ctx -> {
                    ParlorClient.pendingScreen = new CheckersScreen("host", null);
                    return 1;
                })))
                );
        root.then(literal("chess")
                .executes(gated("game.chess", ctx -> {
                    ParlorClient.pendingScreen = new ChessScreen(null, null);
                    return 1;
                }))
                .then(literal("host").executes(gated("game.chess", ctx -> {
                    ParlorClient.pendingScreen = new ChessScreen("host", null);
                    return 1;
                })))
                );
        root.then(literal("battleship")
                .executes(gated("game.battleship", ctx -> {
                    ParlorClient.pendingScreen = new BattleshipScreen(null, null);
                    return 1;
                }))
                .then(literal("host").executes(gated("game.battleship", ctx -> {
                    ParlorClient.pendingScreen = new BattleshipScreen("host", null);
                    return 1;
                })))
                );
        root.then(literal("connect4")
                .executes(gated("game.connect4", ctx -> {
                    ParlorClient.pendingScreen = new ConnectFourScreen(null, null);
                    return 1;
                }))
                .then(literal("host").executes(gated("game.connect4", ctx -> {
                    ParlorClient.pendingScreen = new ConnectFourScreen("host", null);
                    return 1;
                })))
                );
        root.then(literal("blackjack").executes(gated("game.blackjack", ctx -> {
            ParlorClient.pendingScreen = new BlackjackScreen();
            return 1;
        })));
        root.then(literal("crazyeights")
                .executes(gated("game.crazyeights", ctx -> {
                    ParlorClient.pendingScreen = new CrazyEightsScreen(null, null);
                    return 1;
                }))
                .then(literal("host").executes(gated("game.crazyeights", ctx -> {
                    ParlorClient.pendingScreen = new CrazyEightsScreen("host", null);
                    return 1;
                })))
                );
        root.then(literal("poker")
                .executes(gated("game.poker", ctx -> {
                    ParlorClient.pendingScreen = new PokerScreen(null, null);
                    return 1;
                }))
                .then(literal("host").executes(gated("game.poker", ctx -> {
                    ParlorClient.pendingScreen = new PokerScreen("host", null);
                    return 1;
                })))
                );
        root.then(literal("garticphone")
                .executes(gated("game.garticphone", ctx -> {
                    ParlorClient.pendingScreen = new GarticScreen(null, null);
                    return 1;
                }))
                .then(literal("host").executes(gated("game.garticphone", ctx -> {
                    ParlorClient.pendingScreen = new GarticScreen("host", null);
                    return 1;
                })))
                );
        root.then(literal("join").then(argument("code", StringArgumentType.word()).executes(gated("game", ctx -> {
            JoinRouter.open(StringArgumentType.getString(ctx, "code"));
            return 1;
        }))));
        return root;
    }
}
