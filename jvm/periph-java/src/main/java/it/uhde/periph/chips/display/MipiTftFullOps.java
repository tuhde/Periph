package it.uhde.periph.chips.display;

import java.io.IOException;

/**
 * Generic Full operations of a MIPI DCS colour TFT, implemented by a chip's
 * Full driver (see {@code specs/display/mipi_dcs_tft.md}). Arguments out of
 * range throw {@link IllegalArgumentException}.
 */
public interface MipiTftFullOps {

    /** @return the minimal driver these operations act on (the driver itself) */
    MipiTftMinimal tft();

    /**
     * Change the orientation; the screen is not redrawn.
     *
     * @param rotation 0..3 clockwise quarter turns
     * @throws IOException if the bus fails
     */
    default void setRotation(int rotation) throws IOException {
        MipiTftMinimal.checkRotation(rotation);
        tft().applyRotation(rotation);
        tft().sendMadctl();
    }

    /**
     * Select the panel colour filter order.
     *
     * @param bgr true for blue-green-red
     * @throws IOException if the bus fails
     */
    default void setColorOrder(boolean bgr) throws IOException {
        tft().bgr = bgr;
        tft().sendMadctl();
    }

    /**
     * Raw controller inversion state.
     *
     * @param on INVON or INVOFF
     * @throws IOException if the bus fails
     */
    default void setInversion(boolean on) throws IOException {
        tft().command(on ? MipiTftMinimal.CMD_INVON : MipiTftMinimal.CMD_INVOFF);
    }

    /**
     * Horizontal line.
     *
     * @param x      left column
     * @param y      row
     * @param length pixels
     * @param color  RGB565 colour
     * @throws IOException if the bus fails
     */
    default void drawHLine(int x, int y, int length, int color) throws IOException {
        tft().fillRect(x, y, length, 1, color);
    }

    /**
     * Vertical line.
     *
     * @param x      column
     * @param y      top row
     * @param length pixels
     * @param color  RGB565 colour
     * @throws IOException if the bus fails
     */
    default void drawVLine(int x, int y, int length, int color) throws IOException {
        tft().fillRect(x, y, 1, length, color);
    }

    /**
     * Bresenham line; horizontal and vertical runs are sent as one window.
     *
     * @param x0    start column
     * @param y0    start row
     * @param x1    end column
     * @param y1    end row
     * @param color RGB565 colour
     * @throws IOException if the bus fails
     */
    default void drawLine(int x0, int y0, int x1, int y1, int color) throws IOException {
        int dx = Math.abs(x1 - x0);
        int dy = -Math.abs(y1 - y0);
        int sx = x0 < x1 ? 1 : -1;
        int sy = y0 < y1 ? 1 : -1;
        boolean xMajor = dx >= -dy;
        int err = dx + dy;
        int x = x0;
        int y = y0;
        int runX = x0;
        int runY = y0;
        while (true) {
            boolean done = x == x1 && y == y1;
            int nx = x;
            int ny = y;
            if (!done) {
                int e2 = 2 * err;
                if (e2 >= dy) {
                    err += dy;
                    nx += sx;
                }
                if (e2 <= dx) {
                    err += dx;
                    ny += sy;
                }
            }
            if (done || (xMajor ? ny != y : nx != x)) {
                tft().fillRect(Math.min(runX, x), Math.min(runY, y), Math.abs(x - runX) + 1, Math.abs(y - runY) + 1, color);
                runX = nx;
                runY = ny;
            }
            if (done) return;
            x = nx;
            y = ny;
        }
    }

    /**
     * Rectangle outline (one pixel) or filled rectangle.
     *
     * @param x     left column
     * @param y     top row
     * @param w     width
     * @param h     height
     * @param color RGB565 colour
     * @param fill  true to fill
     * @throws IOException if the bus fails
     */
    default void drawRect(int x, int y, int w, int h, int color, boolean fill) throws IOException {
        MipiTftMinimal t = tft();
        if (fill) {
            t.fillRect(x, y, w, h, color);
            return;
        }
        if (w <= 0 || h <= 0) return;
        t.fillRect(x, y, w, 1, color);
        if (h > 1) t.fillRect(x, y + h - 1, w, 1, color);
        if (h > 2) {
            t.fillRect(x, y + 1, 1, h - 2, color);
            if (w > 1) t.fillRect(x + w - 1, y + 1, 1, h - 2, color);
        }
    }

    /**
     * Set the window and open a memory write; no other driver call is allowed
     * until {@link #endPixels}.
     *
     * @param x left column
     * @param y top row
     * @param w width
     * @param h height
     * @throws IOException              if the bus fails
     * @throws IllegalArgumentException if the window does not lie inside the screen
     */
    default void beginPixels(int x, int y, int w, int h) throws IOException {
        MipiTftMinimal t = tft();
        if (x < 0 || y < 0 || w < 1 || h < 1 || x > t.width - w || y > t.height - h) {
            throw new IllegalArgumentException("window must lie inside the screen");
        }
        t.setWindow(x, y, w, h);
        t.connection.beginWrite(MipiTftMinimal.CMD_RAMWR);
    }

    /**
     * Append big-endian RGB565 bytes to the open memory write.
     *
     * @param data pixel bytes (even length)
     * @throws IOException if the bus fails
     */
    default void writePixels(byte[] data) throws IOException {
        tft().connection.sendPixels(data, 0, data.length, tft().config.format());
    }

    /**
     * Append 16-bit RGB565 values to the open memory write.
     *
     * @param pixels pixel values
     * @throws IOException if the bus fails
     */
    default void writePixels(short[] pixels) throws IOException {
        tft().connection.sendPixels(pixels, 0, pixels.length, tft().config.format());
    }

    /**
     * Close the memory write opened by {@link #beginPixels}.
     *
     * @throws IOException if the bus fails
     */
    default void endPixels() throws IOException {
        tft().connection.endWrite();
    }

    /**
     * Define top and bottom fixed rows; the rows between them scroll. Only in rotation 0.
     *
     * @param top    fixed rows at the top
     * @param bottom fixed rows at the bottom
     * @throws IOException if the bus fails
     */
    default void setScrollArea(int top, int bottom) throws IOException {
        MipiTftMinimal t = tft();
        if (t.rotation != 0 || top < 0 || bottom < 0 || top + bottom >= t.height) {
            throw new IllegalArgumentException("scroll area needs rotation 0 and at least one scrolling row");
        }
        t.scrollTop = top;
        t.scrollRows = t.height - top - bottom;
        int tfa = t.yOffset + top;
        t.command16(MipiTftMinimal.CMD_VSCRDEF, tfa, t.scrollRows, t.config.ramHeight() - tfa - t.scrollRows);
    }

    /**
     * Scroll the scroll area (wraps). Only in rotation 0.
     *
     * @param offset rows
     * @throws IOException if the bus fails
     */
    default void scroll(int offset) throws IOException {
        MipiTftMinimal t = tft();
        if (t.rotation != 0) throw new IllegalArgumentException("scroll needs rotation 0");
        int rows = t.scrollRows != 0 ? t.scrollRows : t.height;
        t.command16(MipiTftMinimal.CMD_VSCSAD, t.yOffset + t.scrollTop + Math.floorMod(offset, rows));
    }

    /**
     * Leave scroll mode.
     *
     * @throws IOException if the bus fails
     */
    default void scrollOff() throws IOException {
        tft().command(MipiTftMinimal.CMD_NORON);
        tft().command16(MipiTftMinimal.CMD_VSCSAD, 0);
    }

    /**
     * Show only a band of panel rows. Only in rotation 0.
     *
     * @param firstRow first visible row
     * @param lastRow  last visible row
     * @throws IOException if the bus fails
     */
    default void setPartialArea(int firstRow, int lastRow) throws IOException {
        MipiTftMinimal t = tft();
        if (t.rotation != 0 || firstRow < 0 || firstRow > lastRow || lastRow >= t.height) {
            throw new IllegalArgumentException("partial area needs rotation 0 and rows inside the panel");
        }
        t.command16(MipiTftMinimal.CMD_PTLAR, t.yOffset + firstRow, t.yOffset + lastRow);
        t.command(MipiTftMinimal.CMD_PTLON);
    }

    /**
     * Return to normal display mode.
     *
     * @throws IOException if the bus fails
     */
    default void partialOff() throws IOException {
        tft().command(MipiTftMinimal.CMD_NORON);
    }

    /**
     * Idle mode (8 colours).
     *
     * @param on true to enter
     * @throws IOException if the bus fails
     */
    default void setIdle(boolean on) throws IOException {
        tft().command(on ? MipiTftMinimal.CMD_IDMON : MipiTftMinimal.CMD_IDMOFF);
    }

    /**
     * Tearing-effect output.
     *
     * @param on     enable TE
     * @param hblank also pulse on every H-blank
     * @throws IOException if the bus fails
     */
    default void setTearing(boolean on, boolean hblank) throws IOException {
        if (on) tft().command(MipiTftMinimal.CMD_TEON, hblank ? 1 : 0);
        else tft().command(MipiTftMinimal.CMD_TEOFF);
    }

    /**
     * Select a built-in gamma curve.
     *
     * @param curve 1..4
     * @throws IOException if the bus fails
     */
    default void setGammaCurve(int curve) throws IOException {
        if (curve < 1 || curve > 4) throw new IllegalArgumentException("gamma curve must be 1..4");
        tft().command(MipiTftMinimal.CMD_GAMSET, 1 << (curve - 1));
    }

    /**
     * Backlight off, display off, sleep mode.
     *
     * @throws IOException if the bus fails
     */
    default void sleep() throws IOException {
        MipiTftMinimal t = tft();
        t.connection.setBacklight(false);
        t.command(MipiTftMinimal.CMD_DISPOFF);
        t.command(MipiTftMinimal.CMD_SLPIN);
        t.connection.delay(t.config.slpinWaitMs());
    }

    /**
     * Leave sleep mode, display on, backlight on.
     *
     * @throws IOException if the bus fails
     */
    default void wake() throws IOException {
        MipiTftMinimal t = tft();
        t.command(MipiTftMinimal.CMD_SLPOUT);
        t.connection.delay(t.config.slpoutWaitMs());
        t.command(MipiTftMinimal.CMD_DISPON);
        t.connection.setBacklight(true);
    }

    /**
     * Read the identification bytes RDID1..RDID3.
     *
     * @return three bytes as unsigned values
     * @throws IOException                   if the bus fails
     * @throws UnsupportedOperationException in SIMPLEX wire mode
     */
    default int[] readId() throws IOException {
        int[] id = new int[3];
        for (int i = 0; i < 3; i++) {
            tft().command(MipiTftMinimal.CMD_RDID1 + i);
            id[i] = tft().connection.readData(1)[0] & 0xFF;
        }
        return id;
    }

    /**
     * Send a raw command (escape hatch).
     *
     * @param cmd    command byte
     * @param params parameter bytes
     * @throws IOException if the bus fails
     */
    default void sendCommand(int cmd, byte... params) throws IOException {
        tft().connection.sendCommand(cmd, params);
    }
}
