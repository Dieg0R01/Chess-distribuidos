package lan.chess.server.config;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

import lan.chess.common.domain.TimeControl;

public record ServerConfig(
        String bindHost,
        String advertisedHost,
        int tcpPort,
        int httpPort,
        int maxGames,
        int maxConnections,
        int queuePerControl,
        int outboxFrames,
        int httpThreads,
        int readyMs,
        int joinMs,
        List<TimeControl> controls,
        Path archiveDirectory) {

    public ServerConfig {
        Objects.requireNonNull(bindHost, "bindHost");
        Objects.requireNonNull(advertisedHost, "advertisedHost");
        Objects.requireNonNull(archiveDirectory, "archiveDirectory");
        controls = List.copyOf(controls);
    }

    public boolean enabled(TimeControl control) {
        return controls.contains(control);
    }
}
