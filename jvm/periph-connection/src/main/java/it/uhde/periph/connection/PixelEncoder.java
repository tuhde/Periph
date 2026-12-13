package it.uhde.periph.connection;

import java.io.IOException;

/** Turns RGB565 pixels into wire bytes through a caller-provided scratch buffer. */
final class PixelEncoder {

    /** Scratch buffer size: a multiple of 2 and 3. */
    static final int SCRATCH_SIZE = 480;

    /** Receives a piece of wire data: {@code buf[0 .. length-1]}, valid only during the call. */
    interface Sink {
        void write(byte[] buf, int length) throws IOException;
    }

    /** RGB565 value of the pixel at an index. */
    interface Pixels {
        int at(int index);
    }

    private PixelEncoder() {}

    static void encode(Pixels pixels, int count, PixelFormat format, byte[] scratch, Sink sink)
            throws IOException {
        int bpp = format.bytesPerPixel();
        int perChunk = scratch.length / bpp;
        for (int start = 0; start < count; start += perChunk) {
            int n = Math.min(perChunk, count - start);
            for (int i = 0; i < n; i++) put(scratch, i * bpp, pixels.at(start + i), format);
            sink.write(scratch, n * bpp);
        }
    }

    static void fill(int color, int count, PixelFormat format, byte[] scratch, Sink sink)
            throws IOException {
        if (count <= 0) return;
        int bpp = format.bytesPerPixel();
        int n = Math.min(scratch.length / bpp, count);
        for (int i = 0; i < n; i++) put(scratch, i * bpp, color, format);
        for (int left = count; left > 0; left -= n) {
            sink.write(scratch, Math.min(left, n) * bpp);
        }
    }

    private static void put(byte[] buf, int i, int v, PixelFormat format) {
        if (format == PixelFormat.RGB565) {
            buf[i] = (byte) (v >> 8);
            buf[i + 1] = (byte) v;
        } else {
            buf[i] = (byte) (((v >> 8) & 0xF8) | ((v >> 13) & 0x04));
            buf[i + 1] = (byte) ((v >> 3) & 0xFC);
            buf[i + 2] = (byte) (((v << 3) & 0xF8) | ((v >> 2) & 0x04));
        }
    }
}
