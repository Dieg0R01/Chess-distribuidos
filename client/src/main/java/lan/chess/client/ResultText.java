package lan.chess.client;

import lan.chess.common.domain.Color;
import lan.chess.common.domain.GameResult;
import lan.chess.common.domain.Termination;

/**
 * Frase en español del resultado, vista desde el color de quien juega.
 */
public final class ResultText {
    private ResultText() {
    }

    public static String of(Color playing, GameResult result, Termination termination) {
        String outcome = switch (result) {
            case DRAW -> "Tablas";
            case WHITE_WIN -> playing == Color.WHITE ? "Victoria" : "Derrota";
            case BLACK_WIN -> playing == Color.BLACK ? "Victoria" : "Derrota";
        };
        String cause = switch (termination) {
            case CHECKMATE -> "jaque mate";
            case STALEMATE -> "ahogado";
            case INSUFFICIENT_MATERIAL -> "material insuficiente";
            case REPETITION -> "repetición";
            case FIFTY_MOVE -> "la regla de 50 jugadas";
            case RESIGN -> "rendición";
            case AGREED_DRAW -> "acuerdo";
            case TIMEOUT -> "tiempo";
            case ABANDON -> "abandono";
        };
        return outcome + " por " + cause;
    }
}
