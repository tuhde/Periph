package it.uhde.periph.chips.magnetometer

import groovy.transform.CompileStatic
import it.uhde.periph.connection.EdgeHandler
import it.uhde.periph.connection.EdgeTrigger
import it.uhde.periph.connection.InputPin
import it.uhde.periph.connection.RegisterConnection

import java.io.IOException

/**
 * AK8975 full driver — raw data, status, self-test, hard-iron offset, heading, calibration and the
 * DRDY interrupt. Extends {@link AK8975Minimal}.
 *
 * <p>{@link #onInterrupt(Closure)} uses {@code connection.intPin()} if wired (DRDY rising edge),
 * otherwise a 5&nbsp;ms polling thread. It starts a single measurement and another after every
 * delivery; the callback receives the offset-corrected field in µT as {@code (x, y, z)}.
 */
@CompileStatic
class AK8975Full extends AK8975Minimal {

    private final double[] offset = [0d, 0d, 0d] as double[]
    private volatile Closure callback
    private InputPin intPin
    private volatile boolean polling = false
    private Thread pollThread
    private final EdgeHandler edgeHandler = { -> handleEdge() } as EdgeHandler

    /**
     * Creates the driver; no bus access.
     *
     * @param connection register connection bound to 0x0C–0x0F; an optional {@code intPin()} (DRDY) is used by {@link #onInterrupt}
     */
    AK8975Full(RegisterConnection connection) {
        super(connection)
    }

    /**
     * Measures the field with the software offset subtracted.
     *
     * @return {x, y, z} in µT
     * @throws IOException on a bus error, timeout, HOFL or DERR
     */
    @Override
    synchronized double[] readField() throws IOException {
        double[] f = super.readField()
        return [f[0] - offset[0], f[1] - offset[1], f[2] - offset[2]] as double[]
    }

    /**
     * Measures and returns the raw signed counts (no sensitivity adjustment).
     *
     * @return {x, y, z} counts (−4096…+4095)
     * @throws IOException on a bus error, timeout, HOFL or DERR
     */
    synchronized int[] readRaw() throws IOException {
        return measureRaw(MODE_SINGLE)
    }

    /**
     * Decodes ST1 and ST2 (reading ST2 clears DRDY).
     *
     * @return {drdy, hofl, derr}
     * @throws IOException on a bus error
     */
    synchronized boolean[] readStatus() throws IOException {
        int st1 = readByte(REG_ST1)
        int st2 = readByte(REG_ST2)
        return [(st1 & ST1_DRDY) != 0, (st2 & ST2_HOFL) != 0, (st2 & ST2_DERR) != 0] as boolean[]
    }

    /**
     * The fuse-ROM sensitivity-adjustment values read by {@link #init()}.
     *
     * @return {asax, asay, asaz}
     */
    int[] readSensitivity() {
        return (int[]) asa.clone()
    }

    /**
     * Compass heading from a fresh measurement (board flat).
     *
     * @param declinationDeg magnetic declination added to the heading, degrees
     * @return heading in degrees, 0–360
     * @throws IOException on a bus error, timeout, HOFL or DERR
     */
    double heading(double declinationDeg = 0.0d) throws IOException {
        double[] f = readField()
        return (Math.toDegrees(Math.atan2(f[1], f[0])) + declinationDeg + 360.0d) % 360.0d
    }

    /**
     * Self-test with the internal magnetic source. Passes when −100 ≤ X ≤ 100, −100 ≤ Y ≤ 100 and
     * −1000 ≤ Z ≤ −300 (sensitivity-adjusted counts).
     *
     * @return {passed (1 or 0), x, y, z}
     * @throws IOException on a bus error, timeout, HOFL or DERR
     */
    synchronized double[] selfTest() throws IOException {
        writeByte(REG_CNTL, MODE_POWER_DOWN)
        delayMs(1)
        writeByte(REG_ASTC, ASTC_SELF)
        int[] raw
        try {
            raw = measureRaw(MODE_SELF_TEST)
        } finally {
            writeByte(REG_ASTC, 0)
        }
        double x = adjust(raw[0], 0)
        double y = adjust(raw[1], 1)
        double z = adjust(raw[2], 2)
        boolean ok = x >= -100 && x <= 100 && y >= -100 && y <= 100 && z >= -1000 && z <= -300
        return [ok ? 1d : 0d, x, y, z] as double[]
    }

    /**
     * Sets power-down mode ({@code CNTL} ← 0x00).
     *
     * @throws IOException on a bus error
     */
    synchronized void powerDown() throws IOException {
        writeByte(REG_CNTL, MODE_POWER_DOWN)
    }

    /**
     * Reads the device ID.
     *
     * @return WIA (0x48)
     * @throws IOException on a bus error
     */
    synchronized int whoAmI() throws IOException {
        return readByte(REG_WIA)
    }

    /**
     * Reads the AKM device information register.
     *
     * @return INFO
     * @throws IOException on a bus error
     */
    synchronized int info() throws IOException {
        return readByte(REG_INFO)
    }

    /**
     * Sets the software hard-iron offset subtracted by {@link #readField()}.
     *
     * @param x X offset in µT
     * @param y Y offset in µT
     * @param z Z offset in µT
     */
    synchronized void setOffset(double x, double y, double z) {
        offset[0] = x
        offset[1] = y
        offset[2] = z
    }

    /**
     * Returns the software hard-iron offset.
     *
     * @return {x, y, z} in µT
     */
    synchronized double[] getOffset() {
        return (double[]) offset.clone()
    }

    /**
     * Min/max hard-iron calibration; rotate the board while it runs. The midpoint per axis is
     * stored as the offset.
     *
     * @param seconds duration of the calibration
     * @return the stored {x, y, z} offset in µT
     * @throws IOException on a bus error
     */
    synchronized double[] calibrate(double seconds = 10.0d) throws IOException {
        offset[0] = 0d
        offset[1] = 0d
        offset[2] = 0d
        double[] lo = null
        double[] hi = null
        long end = elapsedMs + (long) (seconds * 1000)
        while (true) {
            try {
                double[] f = field(measureRaw(MODE_SINGLE))
                if (lo == null || hi == null) {
                    lo = (double[]) f.clone()
                    hi = (double[]) f.clone()
                } else {
                    for (int i = 0; i < 3; i++) {
                        lo[i] = Math.min(lo[i], f[i])
                        hi[i] = Math.max(hi[i], f[i])
                    }
                }
            } catch (AK8975Exception ignored) {
                // skip invalid samples
            }
            if (elapsedMs >= end) break
            delayMs(10)
        }
        if (lo != null && hi != null) {
            for (int i = 0; i < 3; i++) offset[i] = (lo[i] + hi[i]) / 2
        }
        return (double[]) offset.clone()
    }

    /**
     * Disables the I²C interface (writes 0x1B to I2CDIS). Irreversible until VDD/VID are cycled.
     *
     * @param confirm must be {@code true}
     * @throws IllegalArgumentException unless {@code confirm} is true
     * @throws IOException on a bus error
     */
    synchronized void disableI2c(boolean confirm) throws IOException {
        if (!confirm) throw new IllegalArgumentException("disableI2c requires confirm = true")
        writeByte(REG_I2CDIS, I2CDIS_KEY)
    }

    /**
     * Reports whether DRDY is set (reads ST1, does not clear it).
     *
     * @return {@code true} when a measurement has finished
     * @throws IOException on a bus error
     */
    synchronized boolean pollInterrupt() throws IOException {
        return (readByte(REG_ST1) & ST1_DRDY) != 0
    }

    /**
     * Subscribes to DRDY using {@code connection.intPin()} or a 5 ms polling thread.
     *
     * @param callback closure called with {@code (x, y, z)} in µT
     * @throws IOException on a bus error
     */
    void onInterrupt(Closure callback) throws IOException {
        onInterrupt(callback, connection.intPin())
    }

    /**
     * Subscribes to DRDY, overriding which {@link InputPin} delivers rising edges.
     *
     * @param callback closure called with {@code (x, y, z)} in µT
     * @param pin      DRDY pin to arm, or {@code null} to force the polling fallback
     * @throws IOException on a bus error
     */
    void onInterrupt(Closure callback, InputPin pin) throws IOException {
        offInterrupt()
        synchronized (this) {
            this.callback = callback
            writeByte(REG_CNTL, MODE_SINGLE)
        }
        if (pin != null) {
            this.intPin = pin
            pin.onEdge(edgeHandler, EdgeTrigger.RISING)
        } else {
            polling = true
            pollThread = new Thread({ ->
                while (polling) {
                    try {
                        if (pollInterrupt()) handleEdge()
                    } catch (IOException ignored) {
                        // retry on the next tick
                    }
                    try {
                        Thread.sleep(5)
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt()
                        break
                    }
                }
            } as Runnable, 'ak8975-poll')
            pollThread.setDaemon(true)
            pollThread.start()
        }
    }

    /** Unsubscribes, stops delivery and enters power-down. */
    void offInterrupt() {
        boolean active
        synchronized (this) {
            active = callback != null
            callback = null
        }
        if (intPin != null) {
            intPin.offEdge(edgeHandler)
            intPin = null
        }
        polling = false
        if (pollThread != null) {
            pollThread.interrupt()
            pollThread = null
        }
        if (active) {
            try {
                powerDown()
            } catch (IOException ignored) {
                // best effort
            }
        }
    }

    private synchronized void handleEdge() {
        Closure cb = callback
        if (cb == null) return
        double[] f = null
        try {
            f = field(readData())
        } catch (IOException ignored) {
            // invalid sample: restart below
        }
        try {
            writeByte(REG_CNTL, MODE_SINGLE)
        } catch (IOException ignored) {
            return
        }
        if (f != null) cb.call(f[0] - offset[0], f[1] - offset[1], f[2] - offset[2])
    }
}
