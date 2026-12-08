package lan.chess.client;

import javafx.application.Application;
import javafx.application.Platform;
import javafx.scene.control.Alert;
import javafx.stage.Stage;

import lan.chess.client.config.ConfigException;

public final class ClientMain extends Application {
    @Override
    public void start(Stage stage) {
        try {
            String[] args = getParameters().getRaw().toArray(String[]::new);
            switch (ClientLaunch.plan(ClientLaunch.configPath(args))) {
                case LaunchPlan.Refused refused -> refuse(refused.message());
                case LaunchPlan.Ready ready -> SalaView.show(stage, ready.config());
            }
        } catch (ConfigException e) {
            refuse(e.getMessage());
        }
    }

    public static void main(String[] args) {
        launch(args);
    }

    private static void refuse(String message) {
        Alert alert = new Alert(Alert.AlertType.ERROR);
        alert.setTitle("Sala de Ajedrez");
        alert.setHeaderText(null);
        alert.setContentText(message);
        alert.showAndWait();
        Platform.exit();
    }
}
