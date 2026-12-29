package caldoris.parlor;

import java.util.ArrayList;
import java.util.List;

final class ChessRules {
    static final int NORMAL = 0;
    static final int EN_PASSANT = 1;
    static final int CASTLE_KING = 2;
    static final int CASTLE_QUEEN = 3;
    static final int DOUBLE_PUSH = 4;

    private ChessRules() {
    }

    static final class Pos {
        final char[] b = new char[64];
        final boolean[] castle = new boolean[4];
        int ep = -1;
        int half;

        Pos copy() {
            Pos p = new Pos();
            System.arraycopy(b, 0, p.b, 0, 64);
            System.arraycopy(castle, 0, p.castle, 0, 4);
            p.ep = ep;
            p.half = half;
            return p;
        }
    }

    static Pos start() {
        Pos p = new Pos();
        String back = "rnbqkbnr";
        for (int c = 0; c < 8; c++) {
            p.b[c] = back.charAt(c);
            p.b[8 + c] = 'p';
            p.b[48 + c] = 'P';
            p.b[56 + c] = Character.toUpperCase(back.charAt(c));
        }
        for (int i = 16; i < 48; i++) p.b[i] = '-';
        java.util.Arrays.fill(p.castle, true);
        return p;
    }

    static boolean isWhite(char c) {
        return c >= 'A' && c <= 'Z';
    }

    static char sideOf(char c) {
        return c == '-' ? ' ' : isWhite(c) ? 'X' : 'O';
    }

    private static boolean in(int r, int c) {
        return r >= 0 && r < 8 && c >= 0 && c < 8;
    }

    private static final int[][] KNIGHT = {{-2, -1}, {-2, 1}, {-1, -2}, {-1, 2}, {1, -2}, {1, 2}, {2, -1}, {2, 1}};
    private static final int[][] KING = {{-1, -1}, {-1, 0}, {-1, 1}, {0, -1}, {0, 1}, {1, -1}, {1, 0}, {1, 1}};
    private static final int[][] ROOK = {{-1, 0}, {1, 0}, {0, -1}, {0, 1}};
    private static final int[][] BISHOP = {{-1, -1}, {-1, 1}, {1, -1}, {1, 1}};

    static boolean attacked(char[] b, int sq, char by) {
        int r = sq / 8;
        int c = sq % 8;
        boolean white = by == 'X';
        int pr = white ? r + 1 : r - 1;
        char pawn = white ? 'P' : 'p';
        for (int dc = -1; dc <= 1; dc += 2) {
            if (in(pr, c + dc) && b[pr * 8 + c + dc] == pawn) return true;
        }
        char knight = white ? 'N' : 'n';
        for (int[] d : KNIGHT) {
            if (in(r + d[0], c + d[1]) && b[(r + d[0]) * 8 + c + d[1]] == knight) return true;
        }
        char king = white ? 'K' : 'k';
        for (int[] d : KING) {
            if (in(r + d[0], c + d[1]) && b[(r + d[0]) * 8 + c + d[1]] == king) return true;
        }
        char rook = white ? 'R' : 'r';
        char bishop = white ? 'B' : 'b';
        char queen = white ? 'Q' : 'q';
        for (int[] d : ROOK) {
            for (int rr = r + d[0], cc = c + d[1]; in(rr, cc); rr += d[0], cc += d[1]) {
                char t = b[rr * 8 + cc];
                if (t == '-') continue;
                if (t == rook || t == queen) return true;
                break;
            }
        }
        for (int[] d : BISHOP) {
            for (int rr = r + d[0], cc = c + d[1]; in(rr, cc); rr += d[0], cc += d[1]) {
                char t = b[rr * 8 + cc];
                if (t == '-') continue;
                if (t == bishop || t == queen) return true;
                break;
            }
        }
        return false;
    }

    static boolean inCheck(Pos p, char side) {
        char king = side == 'X' ? 'K' : 'k';
        for (int i = 0; i < 64; i++) {
            if (p.b[i] == king) return attacked(p.b, i, side == 'X' ? 'O' : 'X');
        }
        return false;
    }

    private static void add(List<int[]> out, int from, int to, int flag) {
        out.add(new int[]{from, to, 0, flag});
    }

    private static void addPawnMove(List<int[]> out, int from, int to, boolean white, int flag) {
        int row = to / 8;
        if (row == 0 || row == 7) {
            for (char pc : new char[]{'q', 'r', 'b', 'n'}) {
                out.add(new int[]{from, to, white ? Character.toUpperCase(pc) : pc, flag});
            }
        } else {
            add(out, from, to, flag);
        }
    }

    private static List<int[]> pseudo(Pos p, char side) {
        List<int[]> out = new ArrayList<>();
        char[] b = p.b;
        boolean white = side == 'X';
        for (int from = 0; from < 64; from++) {
            char pc = b[from];
            if (pc == '-' || sideOf(pc) != side) continue;
            int r = from / 8;
            int c = from % 8;
            switch (Character.toUpperCase(pc)) {
                case 'P' -> {
                    int dir = white ? -1 : 1;
                    int startRow = white ? 6 : 1;
                    int r1 = r + dir;
                    if (in(r1, c) && b[r1 * 8 + c] == '-') {
                        addPawnMove(out, from, r1 * 8 + c, white, NORMAL);
                        if (r == startRow && b[(r + 2 * dir) * 8 + c] == '-') add(out, from, (r + 2 * dir) * 8 + c, DOUBLE_PUSH);
                    }
                    for (int dc = -1; dc <= 1; dc += 2) {
                        if (!in(r1, c + dc)) continue;
                        int to = r1 * 8 + c + dc;
                        if (b[to] != '-' && sideOf(b[to]) != side) addPawnMove(out, from, to, white, NORMAL);
                        else if (to == p.ep) add(out, from, to, EN_PASSANT);
                    }
                }
                case 'N' -> {
                    for (int[] d : KNIGHT) {
                        if (!in(r + d[0], c + d[1])) continue;
                        int to = (r + d[0]) * 8 + c + d[1];
                        if (sideOf(b[to]) != side) add(out, from, to, NORMAL);
                    }
                }
                case 'K' -> {
                    for (int[] d : KING) {
                        if (!in(r + d[0], c + d[1])) continue;
                        int to = (r + d[0]) * 8 + c + d[1];
                        if (sideOf(b[to]) != side) add(out, from, to, NORMAL);
                    }
                    int home = white ? 60 : 4;
                    if (from == home && !attacked(b, home, white ? 'O' : 'X')) {
                        char enemy = white ? 'O' : 'X';
                        if (p.castle[white ? 0 : 2] && b[home + 1] == '-' && b[home + 2] == '-'
                                && b[home + 3] == (white ? 'R' : 'r')
                                && !attacked(b, home + 1, enemy) && !attacked(b, home + 2, enemy)) {
                            add(out, from, home + 2, CASTLE_KING);
                        }
                        if (p.castle[white ? 1 : 3] && b[home - 1] == '-' && b[home - 2] == '-' && b[home - 3] == '-'
                                && b[home - 4] == (white ? 'R' : 'r')
                                && !attacked(b, home - 1, enemy) && !attacked(b, home - 2, enemy)) {
                            add(out, from, home - 2, CASTLE_QUEEN);
                        }
                    }
                }
                default -> {
                    char u = Character.toUpperCase(pc);
                    for (int[][] dirs : new int[][][]{u == 'B' ? BISHOP : u == 'R' ? ROOK : null, u == 'Q' ? BISHOP : null, u == 'Q' ? ROOK : null}) {
                        if (dirs == null) continue;
                        for (int[] d : dirs) {
                            for (int rr = r + d[0], cc = c + d[1]; in(rr, cc); rr += d[0], cc += d[1]) {
                                int to = rr * 8 + cc;
                                if (b[to] == '-') {
                                    add(out, from, to, NORMAL);
                                    continue;
                                }
                                if (sideOf(b[to]) != side) add(out, from, to, NORMAL);
                                break;
                            }
                        }
                    }
                }
            }
        }
        return out;
    }

    static Pos apply(Pos p, int[] m, char side) {
        Pos n = p.copy();
        char[] b = n.b;
        char pc = b[m[0]];
        boolean capture = b[m[1]] != '-';
        b[m[1]] = m[2] != 0 ? (char) m[2] : pc;
        b[m[0]] = '-';
        if (m[3] == EN_PASSANT) {
            b[(m[0] / 8) * 8 + m[1] % 8] = '-';
            capture = true;
        } else if (m[3] == CASTLE_KING) {
            b[m[1] - 1] = b[m[1] + 1];
            b[m[1] + 1] = '-';
        } else if (m[3] == CASTLE_QUEEN) {
            b[m[1] + 1] = b[m[1] - 2];
            b[m[1] - 2] = '-';
        }
        if (pc == 'K') n.castle[0] = n.castle[1] = false;
        if (pc == 'k') n.castle[2] = n.castle[3] = false;
        for (int sq : new int[]{m[0], m[1]}) {
            if (sq == 63) n.castle[0] = false;
            if (sq == 56) n.castle[1] = false;
            if (sq == 7) n.castle[2] = false;
            if (sq == 0) n.castle[3] = false;
        }
        n.ep = m[3] == DOUBLE_PUSH ? (m[0] + m[1]) / 2 : -1;
        n.half = Character.toUpperCase(pc) == 'P' || capture ? 0 : p.half + 1;
        return n;
    }

    static List<int[]> legal(Pos p, char side) {
        List<int[]> out = new ArrayList<>();
        for (int[] m : pseudo(p, side)) {
            if (!inCheck(apply(p, m, side), side)) out.add(m);
        }
        return out;
    }

    static char status(Pos p, char toMove) {
        if (legal(p, toMove).isEmpty()) return inCheck(p, toMove) ? 'C' : 'S';
        if (p.half >= 100) return 'F';
        int minors = 0;
        for (char c : p.b) {
            char u = Character.toUpperCase(c);
            if (u == 'P' || u == 'R' || u == 'Q') return ' ';
            if (u == 'N' || u == 'B') minors++;
        }
        return minors <= 1 ? 'M' : ' ';
    }
}
