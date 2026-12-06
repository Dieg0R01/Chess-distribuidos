package lan.chess.client;

import java.util.List;
import java.util.Optional;

import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.RadioButton;
import javafx.scene.control.TextField;
import javafx.scene.control.Toggle;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.stage.Stage;

import lan.chess.client.SalaSnapshot.Phase;
import lan.chess.client.board.BoardSnapshot;
import lan.chess.client.board.BoardSnapshot.Cell;
import lan.chess.client.board.BoardView;
import lan.chess.client.board.Promotion;
import lan.chess.client.board.PromotionDialog;
import lan.chess.client.config.ClientConfig;
import lan.chess.common.domain.TimeControl;

/**
 * Vista Sala. Pinta el estado y deja el TCP fuera del hilo de JavaFX.
 */
public final class SalaView {
    private final TextField alias = new TextField();
    private final ToggleGroup rhythms = new ToggleGroup();
    private final Button search = new Button("Buscar partida");
    private final Button leave = new Button("Salir de la cola");
    private final Button ready = new Button("Estoy listo");
    private final Button resign = new Button("Rendirse");
    private final Button offer = new Button("Ofrecer tablas");
    private final Button accept = new Button("Aceptar");
    private final Button decline = new Button("Rechazar");
    private final Button again = new Button("Nueva partida");
    private final Button back = new Button("Volver a la sala");
    private final HBox actions = new HBox(8);
    private final HBox answer = new HBox(8);
    private final HBox finishedBar = new HBox(8);
    private final TextField uci = new TextField();
    private final HBox uciRow = new HBox(8);
    private final Label status = new Label();
    private final Label moveList = new Label();
    private final Label connectionError = errorLabel();
    private final Label aliasError = errorLabel();
    private final Label controlError = errorLabel();
    private final Label notice = errorLabel();
    private final HBox rhythmRow = new HBox(8);
    private final VBox lobby = new VBox(10);
    private final BoardView board = new BoardView();
    private Stage stage;
    private SalaSession session;
    private SalaSnapshot shown;

    private SalaView() {
    }

    public static void show(Stage stage, ClientConfig config) {
        SalaView view = new SalaView();
        view.stage = stage;
        view.alias.setText(config.alias());
        view.rhythmRow.getChildren().add(new Label("Ritmo"));
        for (TimeControl control : TimeControl.values()) {
            RadioButton button = new RadioButton(control.name());
            button.setToggleGroup(view.rhythms);
            button.setUserData(control);
            button.setSelected(control == TimeControl.BLITZ_3_2);
            view.rhythmRow.getChildren().add(button);
        }
        view.search.setOnAction(event -> view.search());
        view.leave.setOnAction(event -> view.session.leave());
        view.ready.setOnAction(event -> view.session.ready());
        view.resign.setOnAction(event -> view.confirmResign());
        view.offer.setOnAction(event -> view.session.offerDraw());
        view.accept.setOnAction(event -> view.session.acceptDraw());
        view.decline.setOnAction(event -> view.session.declineDraw());
        view.again.setOnAction(event -> view.start(view.session::newGame));
        view.back.setOnAction(event -> view.start(view.session::backToLobby));
        view.actions.getChildren().addAll(view.resign, view.offer);
        view.answer.getChildren().addAll(new Label("Oferta de tablas"), view.accept, view.decline);
        view.finishedBar.getChildren().addAll(view.again, view.back);
        view.actions.setVisible(false);
        view.actions.setManaged(false);
        view.answer.setVisible(false);
        view.answer.setManaged(false);
        view.finishedBar.setVisible(false);
        view.finishedBar.setManaged(false);
        view.moveList.setWrapText(true);
        view.moveList.setMaxWidth(480);
        view.uci.setPromptText("e2e4");
        view.uci.setPrefColumnCount(6);
        view.uci.setOnAction(event -> view.submitUci());
        Button playUci = new Button("Jugar");
        playUci.setOnAction(event -> view.submitUci());
        view.uciRow.getChildren().addAll(new Label("UCI"), view.uci, playUci);
        view.uciRow.setVisible(false);
        view.uciRow.setManaged(false);
        view.lobby.getChildren().addAll(
                new HBox(8, new Label("Alias"), view.alias, view.aliasError),
                view.rhythmRow,
                view.controlError,
                new HBox(8, view.search, view.leave, view.ready));
        VBox root = new VBox(10,
                new Label("Sala"),
                new Label(config.host() + " · TCP " + config.tcpPort() + " · HTTP " + config.httpPort()),
                view.lobby,
                view.board.node(),
                view.uciRow,
                view.moveList,
                view.actions,
                view.answer,
                view.finishedBar,
                view.status,
                view.notice,
                view.connectionError);
        root.setPadding(new Insets(16));
        view.board.node().setVisible(false);
        view.board.node().setManaged(false);
        view.session = SalaSession.open(config, Platform::runLater, view::render);
        view.board.setOnSelect(view::clicked);
        view.board.setOnTick(view::tickClocks);
        view.render(view.session.current());
        stage.setTitle("Sala");
        stage.setScene(new Scene(root, 520, 680));
        stage.setOnCloseRequest(event -> Thread.ofPlatform().name("chess-client-stop").start(view.session::close));
        stage.show();
    }

    private void search() {
        Toggle selected = rhythms.getSelectedToggle();
        TimeControl control = selected == null ? TimeControl.BLITZ_3_2 : (TimeControl) selected.getUserData();
        session.search(alias.getText(), control);
    }

    private void start(Runnable action) {
        Thread.ofPlatform().name("chess-client-next").start(action);
    }

    private void confirmResign() {
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION);
        alert.setTitle("Rendirse");
        alert.setHeaderText(null);
        alert.setContentText("¿Seguro que quieres rendirte?");
        alert.getButtonTypes().setAll(ButtonType.OK, ButtonType.CANCEL);
        if (stage != null) {
            alert.initOwner(stage);
        }
        Optional<ButtonType> choice = alert.showAndWait();
        if (choice.isPresent() && choice.get() == ButtonType.OK) {
            session.resign();
        }
    }

    private void tickClocks() {
        session.tick();
        BoardSnapshot clocks = session.current().board();
        if (clocks.visible()) {
            board.showClocks(clocks.whiteClock(), clocks.blackClock());
        }
    }

    private void submitUci() {
        if (session.type(uci.getText())) {
            uci.clear();
            uci.setStyle("");
            return;
        }
        uci.setStyle("-fx-border-color: #c62828; -fx-border-width: 2;");
    }

    private void clicked(String square) {
        String from = session.choose(square);
        if (!from.isEmpty()) {
            move(from, square);
        }
    }

    private void move(String from, String to) {
        List<String> ucis = session.ucis(from, to);
        if (ucis.size() == 1) {
            session.play(ucis.get(0));
            return;
        }
        if (ucis.isEmpty()) {
            return;
        }
        boolean white = piece(shown, from).startsWith("w");
        Optional<Promotion> choice = PromotionDialog.ask(stage, white);
        if (choice.isEmpty()) {
            return;
        }
        session.play(choice.get().uci(from, to));
    }

    private void render(SalaSnapshot snap) {
        shown = snap;
        boolean playing = snap.board().visible();
        boolean finished = snap.phase() == Phase.FINISHED;
        text(moveList, snap.board().moves());
        text(status, snap.status());
        text(connectionError, snap.connectionError());
        text(aliasError, snap.aliasError());
        text(controlError, snap.controlError());
        text(notice, snap.notice());
        alias.setDisable(!snap.searchEnabled());
        search.setDisable(!snap.searchEnabled());
        leave.setDisable(!snap.leaveEnabled());
        ready.setDisable(!snap.readyEnabled());
        for (Node node : rhythmRow.getChildren()) {
            if (node instanceof RadioButton button) {
                button.setDisable(!snap.searchEnabled());
            }
        }
        lobby.setVisible(!playing);
        lobby.setManaged(!playing);
        board.node().setVisible(playing);
        board.node().setManaged(playing);
        resign.setDisable(!snap.resignEnabled());
        offer.setDisable(!snap.offerEnabled());
        actions.setVisible(playing && !finished);
        actions.setManaged(playing && !finished);
        uciRow.setVisible(playing && !finished);
        uciRow.setManaged(playing && !finished);
        if (!playing || finished) {
            uci.clear();
            uci.setStyle("");
        }
        answer.setVisible(playing && !finished && snap.drawOffered());
        answer.setManaged(playing && !finished && snap.drawOffered());
        finishedBar.setVisible(finished);
        finishedBar.setManaged(finished);
        if (playing) {
            board.render(snap.board());
        }
        if (!playing || finished) {
            board.stopClocks();
        }
        if (stage != null) {
            String title = "Sala";
            if (finished) {
                title = "Resultado";
            } else if (playing) {
                title = "Partida";
            }
            stage.setTitle(title);
        }
    }

    private static String piece(SalaSnapshot snap, String square) {
        if (snap == null) {
            return "";
        }
        for (Cell cell : snap.board().cells()) {
            if (square.equals(cell.square())) {
                return cell.piece();
            }
        }
        return "";
    }

    private static void text(Label label, String value) {
        label.setText(value);
        label.setVisible(!value.isEmpty());
        label.setManaged(!value.isEmpty());
    }

    private static Label errorLabel() {
        Label label = new Label();
        label.setTextFill(Color.DARKRED);
        label.setVisible(false);
        label.setManaged(false);
        return label;
    }
}
