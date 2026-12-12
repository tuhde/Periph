package it.uhde.periph.connection;

/**
 * Wire format of the pixels sent by {@link DisplayConn#sendPixels} and {@link
 * DisplayConn#sendFill}. It must match what the chip driver programmed
 * (COLMOD). See {@code specs/transport_display.md}.
 */
public enum PixelFormat {
    /** 2 bytes per pixel, big-endian. */
    RGB565(2),
    /** 3 bytes per pixel: R, G, B with the 6 bits in the upper bits of each byte. */
    RGB666(3);

    private final int bytesPerPixel;

    PixelFormat(int bytesPerPixel) { this.bytesPerPixel = bytesPerPixel; }

    /** @return the number of wire bytes per pixel */
    public int bytesPerPixel() { return bytesPerPixel; }
}
