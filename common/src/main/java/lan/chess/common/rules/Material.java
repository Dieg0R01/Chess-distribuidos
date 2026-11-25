package lan.chess.common.rules;

import com.github.bhlangonijr.chesslib.Bitboard;
import com.github.bhlangonijr.chesslib.Board;
import com.github.bhlangonijr.chesslib.Piece;
import com.github.bhlangonijr.chesslib.PieceType;
import com.github.bhlangonijr.chesslib.Side;

import lan.chess.common.domain.Color;

public final class Material {
    private Material() {
    }

    public static boolean hasInsufficientMaterial(Position position, Color side) {
        return hasInsufficientMaterial(position.board(), sideOf(side));
    }

    private static boolean hasInsufficientMaterial(Board board, Side side) {
        if (count(board, side, PieceType.PAWN) > 0
                || count(board, side, PieceType.ROOK) > 0
                || count(board, side, PieceType.QUEEN) > 0) {
            return false;
        }
        if (count(board, side, PieceType.KNIGHT) > 0) {
            if (Long.bitCount(board.getBitboard(side)) > 2) {
                return false;
            }
            Side other = side.flip();
            if (count(board, other, PieceType.PAWN) > 0
                    || count(board, other, PieceType.KNIGHT) > 0
                    || count(board, other, PieceType.BISHOP) > 0
                    || count(board, other, PieceType.ROOK) > 0) {
                return false;
            }
            return true;
        }
        if (count(board, side, PieceType.BISHOP) > 0) {
            if (bishopsOnBothColors(board)) {
                return false;
            }
            if (count(board, Side.WHITE, PieceType.PAWN) + count(board, Side.BLACK, PieceType.PAWN) > 0
                    || count(board, Side.WHITE, PieceType.KNIGHT) + count(board, Side.BLACK, PieceType.KNIGHT) > 0) {
                return false;
            }
            return true;
        }
        return true;
    }

    private static boolean bishopsOnBothColors(Board board) {
        long bishops = board.getBitboard(Piece.WHITE_BISHOP) | board.getBitboard(Piece.BLACK_BISHOP);
        boolean light = (bishops & Bitboard.lightSquares) != 0L;
        boolean dark = (bishops & Bitboard.darkSquares) != 0L;
        return light && dark;
    }

    private static int count(Board board, Side side, PieceType type) {
        return Long.bitCount(board.getBitboard(Piece.make(side, type)));
    }

    private static Side sideOf(Color color) {
        return switch (color) {
            case WHITE -> Side.WHITE;
            case BLACK -> Side.BLACK;
        };
    }
}
