package lan.chess.client.board;

import javafx.scene.Node;
import javafx.scene.layout.Pane;
import javafx.scene.paint.Color;
import javafx.scene.shape.Rectangle;
import javafx.scene.shape.SVGPath;
import javafx.scene.transform.Scale;

import lan.chess.client.board.PieceSvg.Path;
import lan.chess.client.board.PieceSvg.Picture;

/**
 * Dibuja una pieza Alpha a un tamaño dado.
 */
public final class PieceNode {
    private PieceNode() {
    }

    public static Node glyph(String code, double size) {
        Picture picture = PieceSvg.load(code);
        Pane pane = new Pane();
        pane.setPrefSize(size, size);
        pane.setMinSize(size, size);
        pane.setMaxSize(size, size);
        double scale = size / picture.width();
        for (Path path : picture.paths()) {
            SVGPath shape = new SVGPath();
            shape.setContent(path.data());
            shape.setFill(Color.web(path.fill()));
            shape.setManaged(false);
            shape.getTransforms().add(new Scale(scale, scale, 0, 0));
            pane.getChildren().add(shape);
        }
        pane.setClip(new Rectangle(size, size));
        pane.setMouseTransparent(true);
        return pane;
    }
}
