package it.uhde.periph.chips.display

import groovy.transform.CompileStatic
import it.uhde.periph.connection.DisplayConn

/**
 * IL91874 black/white e-paper controller — minimal driver.
 *
 * <p>Drives a 320 x 300 (up to 320 source x 300 gate) black/white
 * electrophoretic panel (Waveshare 2.7inch e-Paper V1 believed, unverified;
 * the IL0373 / IL0398 command family with partial-window commands; the
 * datasheet is the Good Display IL91874 specification v0.3). The driver keeps
 * the picture in a framebuffer and sends it on {@link #show()}. Every update
 * is the datasheet sequence {@code DTM1 + DTM2 -> PON -> DRF -> POF}, waiting
 * on BUSY_N (active low) after each power/refresh step; {@code show()} blocks
 * for the whole refresh (no stated duration; not yet measured).
 *
 * <p>The connection is a {@link DisplayConn}, which owns CS#, D/C#, RES# and
 * BUSY_N (see {@code specs/transport_display.md}); SIMPLEX wiring is enough.
 *
 * <p>Pixel polarity: black/white mode (PSR.BWR = 1, CDI.DDX = 01): bit 1 =
 * white, bit 0 = black. The controller drives a pixel only when its NEW and
 * OLD bits differ, so the driver sends OLD = NOT NEW and every pixel is driven
 * to its final state. PSR and CDI are written explicitly at initialisation.
 */
@CompileStatic
class Il91874Minimal {

    static final int BLACK = 0
    static final int WHITE = 1
    static final int RED = 2

    static final int MODE_KW = 0
    static final int MODE_KWR = 1

    static final int MAX_WIDTH = 320
    static final int MAX_HEIGHT = 300

    protected static final int CMD_PSR = 0x00
    protected static final int CMD_PWR = 0x01
    protected static final int CMD_POF = 0x02
    protected static final int CMD_PFS = 0x03
    protected static final int CMD_PON = 0x04
    protected static final int CMD_BTST = 0x06
    protected static final int CMD_DSLP = 0x07
    protected static final int CMD_DTM1 = 0x10
    protected static final int CMD_DRF = 0x12
    protected static final int CMD_DTM2 = 0x13
    protected static final int CMD_PDTM1 = 0x14
    protected static final int CMD_PDTM2 = 0x15
    protected static final int CMD_PDRF = 0x16
    protected static final int CMD_LUTC = 0x20
    protected static final int CMD_OSC = 0x30
    protected static final int CMD_TSC = 0x40
    protected static final int CMD_TSE = 0x41
    protected static final int CMD_CDI = 0x50
    protected static final int CMD_LPD = 0x51
    protected static final int CMD_TRES = 0x61
    protected static final int CMD_REV = 0x70
    protected static final int CMD_FLG = 0x71
    protected static final int CMD_VV = 0x81
    protected static final int CMD_VDCS = 0x82
    protected static final int CMD_ROTP = 0xA2

    protected final DisplayConn connection
    protected final int width
    protected final int height
    protected final int rowBytes
    protected final int size
    protected final long busyTimeoutMs
    protected final byte[] bw
    protected byte[] red // allocated by Il91874Full.setMode(MODE_KWR)
    protected int pixelMode = MODE_KW
    protected int psr = 0x1F
    protected int cdi = 0x97
    protected int tse = -1 // TSE value sent after PON, -1 = not set
    protected boolean powered = false
    protected boolean asleep = false

    /**
     * Construct a 320 x 300 driver with a 30 s BUSY_N timeout and run the
     * initialisation sequence.
     *
     * @param connection display connection
     */
    Il91874Minimal(DisplayConn connection) {
        this(connection, MAX_WIDTH, MAX_HEIGHT, 30000L)
    }

    /**
     * Construct the driver and run the initialisation sequence: hardware
     * reset, wait for BUSY_N, PSR {@code 0x1F} (B/W, LUT from OTP, scan up,
     * shift right, booster on), TRES, and CDI
     * {@code 0x97} (VBD = 10, DDX = 01). The panel picture is left unchanged until {@link #show()}.
     *
     * @param connection    display connection
     * @param width         pixels per row, even, 2..320
     * @param height        rows, 1..300
     * @param busyTimeoutMs limit for every BUSY_N wait in milliseconds,
     *                      {@code <= 0} for no limit
     * @throws IllegalArgumentException if width or height is out of range
     * @throws IOException if the bus fails or BUSY_N never goes high
     */
    Il91874Minimal(DisplayConn connection, int width, int height, long busyTimeoutMs) {
        if (width < 2 || width > MAX_WIDTH || width % 2 != 0) {
            throw new IllegalArgumentException("width must be even in 2..${MAX_WIDTH}".toString())
        }
        if (height < 1 || height > MAX_HEIGHT) {
            throw new IllegalArgumentException("height must be in 1..${MAX_HEIGHT}".toString())
        }
        this.connection = connection
        this.width = width
        this.height = height
        this.rowBytes = (width + 7).intdiv(8)
        this.size = rowBytes * height
        this.busyTimeoutMs = busyTimeoutMs
        this.bw = new byte[size]
        Arrays.fill(bw, (byte) 0xFF)
        initSequence()
    }

    /** @return panel width in pixels */
    int width() { width }

    /** @return panel height in pixels */
    int height() { height }

    /**
     * Fill the framebuffer with one colour. The panel is unchanged until
     * {@link #show()}.
     *
     * @param color {@link #WHITE} or {@link #BLACK}; {@link #RED} in
     *              {@link #MODE_KWR} (black in {@link #MODE_KW})
     */
    void clear(int color = WHITE) {
        Arrays.fill(bw, color == WHITE ? (byte) 0xFF : (byte) 0x00)
        if (red != null) {
            Arrays.fill(red, color == RED && pixelMode == MODE_KWR ? (byte) 0xFF : (byte) 0x00)
        }
    }

    /**
     * Set one pixel in the framebuffer. Out-of-range coordinates are ignored.
     * {@link #RED} is drawn as black in {@link #MODE_KW}.
     *
     * @param x     column, 0 &lt;= x &lt; width
     * @param y     row, 0 &lt;= y &lt; height
     * @param color {@link #BLACK}, {@link #WHITE} or {@link #RED}
     */
    void setPixel(int x, int y, int color = BLACK) {
        if (x < 0 || y < 0 || x >= width || y >= height) return
        int index = y * rowBytes + (x >> 3)
        int mask = 0x80 >> (x & 7)
        if (color == WHITE) {
            bw[index] = (byte) (bw[index] | mask)
        } else {
            bw[index] = (byte) (bw[index] & ~mask)
        }
        if (red != null) {
            if (color == RED && pixelMode == MODE_KWR) {
                red[index] = (byte) (red[index] | mask)
            } else {
                red[index] = (byte) (red[index] & ~mask)
            }
        }
    }

    /**
     * Write the planes to the controller and run a full display update:
     * DTM1, DTM2, PON, wait BUSY_N, DRF, wait BUSY_N, POF, wait BUSY_N. A
     * sleeping controller is woken (hardware reset + initialisation) first.
     *
     * @throws IOException on a bus error or when a BUSY_N wait exceeds the timeout
     */
    void show() {
        if (asleep) wake()
        writePlanes()
        powerCycleRefresh()
    }

    /**
     * Put the controller into deep sleep ({@code POF} if powered, then
     * {@code DSLP} with check code {@code 0xA5}). Only a hardware reset restores communication; {@link
     * #show()} and {@code Il91874Full.wake()} do that. The panel keeps its image.
     *
     * @throws IOException on a bus error
     */
    void sleep() {
        if (powered) {
            connection.sendCommand(CMD_POF, new byte[0])
            powered = false
            waitReady()
        }
        connection.sendCommand(CMD_DSLP, [(byte) 0xA5] as byte[])
        asleep = true
    }

    protected void waitReady() {
        if (!connection.waitBusy(false, busyTimeoutMs)) {
            throw new IOException("IL91874: BUSY_N did not go high within ${busyTimeoutMs} ms".toString())
        }
    }

    protected void initSequence() {
        powered = false
        connection.reset()
        waitReady()
        connection.sendCommand(CMD_PSR, [(byte) psr] as byte[])
        connection.sendCommand(CMD_TRES, [
            (byte) ((width >> 8) & 1), (byte) (width & 0xFE),
            (byte) ((height >> 8) & 1), (byte) (height & 0xFF)] as byte[])
        // KW: VBD = 10, DDX = 01 (0x97); KWR: VBD = 11, DDX = 01 (0xD7)
        connection.sendCommand(CMD_CDI, [(byte) cdi] as byte[])
    }

    protected void wake() {
        asleep = false
        initSequence()
    }

    protected void sendZeros(int total) {
        int left = total
        byte[] zeros = new byte[512]
        while (left > 0) {
            int n = Math.min(left, zeros.length)
            connection.sendData(n == zeros.length ? zeros : Arrays.copyOf(zeros, n))
            left -= n
        }
    }

    protected void sendPlane(int cmd, byte[] plane) {
        connection.sendCommand(cmd, new byte[0])
        if (plane == null) sendZeros(size) else connection.sendData(plane)
    }

    protected void sendInverted(byte[] plane, int from, int to) {
        byte[] block = new byte[64]
        int i = from
        while (i < to) {
            int n = Math.min(block.length, to - i)
            for (int k = 0; k < n; k++) block[k] = (byte) ~plane[i + k]
            connection.sendData(n == block.length ? block : Arrays.copyOf(block, n))
            i += n
        }
    }

    protected void writePlanes() {
        if (pixelMode == MODE_KW) {
            connection.sendCommand(CMD_DTM1, new byte[0])
            sendInverted(bw, 0, size) // OLD = NOT NEW
            sendPlane(CMD_DTM2, bw)   // NEW
        } else {
            sendPlane(CMD_DTM1, bw)
            sendPlane(CMD_DTM2, red)
        }
    }

    protected void powerCycleRefresh() {
        powerOn()
        connection.sendCommand(CMD_DRF, new byte[0])
        waitReady()
        powerOff()
    }

    /** PON, wait BUSY_N, then the stored TSE (only active after PON). */
    protected void powerOn() {
        connection.sendCommand(CMD_PON, new byte[0])
        powered = true
        waitReady()
        if (tse >= 0) connection.sendCommand(CMD_TSE, [(byte) tse] as byte[])
    }

    protected void powerOff() {
        connection.sendCommand(CMD_POF, new byte[0])
        powered = false
        waitReady()
    }
}
