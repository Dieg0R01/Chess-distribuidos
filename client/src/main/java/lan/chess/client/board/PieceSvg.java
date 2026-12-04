package lan.chess.client.board;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Lee el set Alpha (SVG) una vez y lo deja en memoria.
 */
public final class PieceSvg {
    private static final Pattern CODE = Pattern.compile("[wb][PNBRQK]");
    private static final Map<String, Picture> CACHE = new ConcurrentHashMap<>();

    private PieceSvg() {
    }

    public static Picture load(String code) {
        if (code == null || !CODE.matcher(code).matches()) {
            throw new IllegalArgumentException("pieza: " + code);
        }
        return CACHE.computeIfAbsent(code, PieceSvg::parse);
    }

    private static Picture parse(String code) {
        String svg = read("/pieces/alpha/" + code + ".svg");
        List<Path> paths = new ArrayList<>();
        int from = 0;
        while (true) {
            int start = svg.indexOf("<path", from);
            if (start < 0) {
                break;
            }
            int end = svg.indexOf('>', start);
            if (end < 0) {
                throw new IllegalStateException("pieza incompleta: " + code);
            }
            String tag = svg.substring(start, end);
            paths.add(new Path(attribute(tag, "fill"), attribute(tag, "d")));
            from = end + 1;
        }
        if (paths.isEmpty()) {
            throw new IllegalStateException("pieza sin trazos: " + code);
        }
        double[] box = viewBox(svg);
        return new Picture(box[0], box[1], List.copyOf(paths));
    }

    private static String read(String resource) {
        try (InputStream input = PieceSvg.class.getResourceAsStream(resource)) {
            if (input == null) {
                throw new IllegalStateException("falta la pieza " + resource);
            }
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("no se puede leer " + resource, e);
        }
    }

    private static String attribute(String tag, String name) {
        String key = name + "=\"";
        int start = tag.indexOf(key);
        if (start < 0) {
            throw new IllegalStateException("falta " + name);
        }
        int from = start + key.length();
        int to = tag.indexOf('"', from);
        if (to < 0 || to == from) {
            throw new IllegalStateException("falta " + name);
        }
        return tag.substring(from, to);
    }

    private static double[] viewBox(String svg) {
        String key = "viewBox=\"";
        int start = svg.indexOf(key);
        if (start < 0) {
            return new double[] {2048, 2048};
        }
        int from = start + key.length();
        int to = svg.indexOf('"', from);
        String[] parts = svg.substring(from, to).trim().split("\\s+");
        if (parts.length != 4) {
            throw new IllegalStateException("viewBox");
        }
        return new double[] {Double.parseDouble(parts[2]), Double.parseDouble(parts[3])};
    }

    public record Picture(double width, double height, List<Path> paths) {
    }

    public record Path(String fill, String data) {
    }
}
