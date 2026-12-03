package lan.chess.client.net;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import lan.chess.common.concurrent.Threads;
import lan.chess.common.protocol.Frame;
import lan.chess.common.protocol.FrameCodec;
import lan.chess.common.protocol.FrameReadException;
import lan.chess.common.protocol.Order;

/**
 * Asiento TCP del cliente. El escritor es el único que toca la salida; la interfaz solo encola.
 * El lector entrega cada marco ya analizado en {@code delivery} (en la ventana, {@code Platform.runLater}).
 */
public final class TcpSeat implements AutoCloseable {
    private static final Frame END = new Frame(0, 0, "");

    private final Socket socket;
    private final FrameCodec codec = new FrameCodec();
    private final LinkedBlockingQueue<Frame> outbox = new LinkedBlockingQueue<>();
    private final Consumer<ServerEvent> events;
    private final Executor delivery;
    private final Runnable closed;
    private final AtomicBoolean open = new AtomicBoolean(true);
    private final Thread reader;
    private final Thread writer;

    private TcpSeat(Socket socket, Consumer<ServerEvent> events, Executor delivery, Runnable closed) {
        this.socket = socket;
        this.events = events;
        this.delivery = delivery;
        this.closed = closed;
        this.reader = Thread.ofPlatform().name("chess-client-reader").unstarted(this::readLoop);
        this.writer = Thread.ofPlatform().name("chess-client-writer").unstarted(this::writeLoop);
        this.writer.start();
        this.reader.start();
    }

    public static TcpSeat connect(
            String host,
            int port,
            Consumer<ServerEvent> events,
            Executor delivery,
            Runnable closed) throws IOException {
        Objects.requireNonNull(events, "events");
        Objects.requireNonNull(delivery, "delivery");
        Objects.requireNonNull(closed, "closed");
        Socket socket = new Socket();
        socket.connect(new InetSocketAddress(host, port), 2_000);
        socket.setTcpNoDelay(true);
        return new TcpSeat(socket, events, delivery, closed);
    }

    public boolean send(Order order, String body) {
        if (!open.get()) {
            return false;
        }
        return outbox.offer(Frame.of(order, body));
    }

    @Override
    public void close() {
        if (!open.compareAndSet(true, false)) {
            return;
        }
        try {
            delivery.execute(closed);
        } catch (RuntimeException ignored) {
            // La ventana ya no acepta entregas.
        }
        outbox.offer(END);
        Threads.join(writer);
        closeSocket();
        Threads.join(reader);
    }

    private void writeLoop() {
        try {
            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
            while (true) {
                Frame frame = outbox.take();
                if (frame == END) {
                    out.flush();
                    break;
                }
                codec.write(out, frame);
                out.flush();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException ignored) {
            // El servidor cerró o la parada ya soltó el socket.
        } finally {
            close();
        }
    }

    private void readLoop() {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()))) {
            while (open.get()) {
                Frame frame = codec.read(in);
                ServerEvent event = ServerEvents.parse(frame);
                delivery.execute(() -> events.accept(event));
            }
        } catch (EOFException ignored) {
            // El servidor cerró su escritura.
        } catch (IOException | FrameReadException | RuntimeException ignored) {
            // Marco ilegible, análisis imposible o entrega rechazada.
        } finally {
            close();
        }
    }

    private void closeSocket() {
        try {
            socket.close();
        } catch (IOException ignored) {
            // El otro hilo ya cerró el socket.
        }
    }

}
