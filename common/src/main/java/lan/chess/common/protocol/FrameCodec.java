package lan.chess.common.protocol;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * Marco v1: versión (1), orden (1), longitud int32 big-endian, cuerpo UTF-8 de 0 a 1024 bytes.
 */
public final class FrameCodec {
    public static final int VERSION = 1;
    public static final int MAX_BODY_LENGTH = 1024;
    public static final int HEADER_LENGTH = 6;
    public void write(DataOutput out, Frame frame) throws IOException {
        byte[] body = frame.body().getBytes(StandardCharsets.UTF_8);
        if (body.length > MAX_BODY_LENGTH) {
            throw new IllegalArgumentException("cuerpo mayor que " + MAX_BODY_LENGTH);
        }
        out.writeByte(frame.version());
        out.writeByte(frame.orderCode());
        out.writeInt(body.length);
        out.write(body);
    }
}
