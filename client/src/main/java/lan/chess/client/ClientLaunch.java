package lan.chess.client;

import java.nio.file.Files;
import java.nio.file.Path;

import lan.chess.client.config.ClientConfigLoader;
import lan.chess.client.config.ConfigException;

public final class ClientLaunch {
    private ClientLaunch() {
    }

    public static LaunchPlan plan(Path path) {
        try {
            return new LaunchPlan.Ready(ClientConfigLoader.load(path));
        } catch (ConfigException e) {
            return new LaunchPlan.Refused(e.getMessage());
        }
    }

    public static Path configPath(String[] args) throws ConfigException {
        if (args == null || args.length == 0) {
            return defaultConfig();
        }
        if (args.length == 2 && "--config".equals(args[0])) {
            return Path.of(args[1]);
        }
        throw new ConfigException("Uso: chess-client [--config ruta.xml]");
    }

    private static Path defaultConfig() {
        Path direct = Path.of("config/chess-client.xml");
        if (Files.isRegularFile(direct)) {
            return direct;
        }
        Path parent = Path.of("..", "config", "chess-client.xml");
        if (Files.isRegularFile(parent)) {
            return parent;
        }
        return direct;
    }
}
