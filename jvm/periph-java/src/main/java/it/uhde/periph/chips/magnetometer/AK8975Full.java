package it.uhde.periph.chips.magnetometer;

import it.uhde.periph.connection.EdgeHandler;
import it.uhde.periph.connection.EdgeTrigger;
import it.uhde.periph.connection.InputPin;
import it.uhde.periph.connection.RegisterConnection;

import java.io.IOException;

/**
 * AK8975 full driver — raw data, status, self-test, hard-iron offset, heading, calibration and the
 * DRDY interrupt. Extends {@link AK8975Minimal}.
 *
 * <p>{@link #onInterrupt(TriConsumer)} uses {@code connection.intPin()} if wired (DRDY rising
 * edge), otherwise a 5&nbsp;ms polling thread. It starts a single measurement and another after
 * every delivery; the callback receives the offset-corrected field in µT.
 */
public class AK8975Full extends AK8975Minimal {

    /** Callback receiving the three field components. */
    @FunctionalInterface
    public interface TriConsumer {
        /**
         * @param x X field in µT
         * @param y Y field in µT
         * @param z Z field in µT
         */
        void accept(double x, double y, double z);
    }

    private final double[] offset = {0, 0, 0};
    private TriConsumer callback;
    private InputPin intPin;
    private volatile boolean polling = false;
    private Thread pollThread;
    private final EdgeHandler edgeHandler = this::handleEdge;

    /**
     * Creates the driver; no bus access.
     *
     * @param connection register connection bound to 0x0C–0x0F; an optional {@code intPin()} (DRDY) is used by {@link #onInterrupt}
     */
    public AK8975Full(RegisterConnection connection) {
        super(connection);
    }

    /**
     * Measures the field with the software offset subtracted.
     *
     * @return {x, y, z} in µT
     * @throws IOException on a bus error, timeout, HOFL or DERR
     */
    @Override
    public synchronized double[] readField() throws IOException {
        double[] f = super.readField();
        return new double[]{f[0] - offset[0], f[1] - offset[1], f[2] - offset[2]};
    }

    /**
     * Measures and returns the raw signed counts (no sensitivity adjustment).
     *
     * @return {x, y, z} counts (−4096…+4095)
     * @throws IOException on a bus error, timeout, HOFL or DERR
     */
    public synchronized int[] readRaw() throws IOException {
        return measureRaw(MODE_SINGLE);
    }

    /**
     * Decodes ST1 and ST2 (reading ST2 clears DRDY).
     *
     * @return {drdy, hofl, derr}
     * @throws IOException on a bus error
     */
    public synchronized boolean[] readStatus() throws IOException {
        int st1 = connection.read(REG_ST1, 1)[0] & 0xFF;
        int st2 = connection.read(REG_ST2, 1)[0] & 0xFF;
        return new boolean[]{(st1 & ST1_DRDY) != 0, (st2 & ST2_HOFL) != 0, (st2 & ST2_DERR) != 0};
    }

    /**
     * The fuse-ROM sensitivity-adjustment values read by {@link #init()}.
     *
     * @return {asax, asay, asaz}
     */
    public int[] readSensitivity() {
        return asa.clone();
    }

    /**
     * Compass heading from a fresh measurement (board flat).
     *
     * @param declinationDeg magnetic declination added to the heading, degrees
     * @return heading in degrees, 0–360
     * @throws IOException on a bus error, timeout, HOFL or DERR
     */
    public double heading(double declinationDeg) throws IOException {
        double[] f = readField();
        return (Math.toDegrees(Math.atan2(f[1], f[0])) + declinationDeg + 360.0) % 360.0;
    }

    /**
     * Compass heading without declination.
     *
     * @return heading in degrees, 0–360
     * @throws IOException on a bus error, timeout, HOFL or DERR
     */
    public double heading() throws IOException {
        return heading(0.0);
    }

    /**
     * Self-test with the internal magnetic source. Passes when −100 ≤ X ≤ 100, −100 ≤ Y ≤ 100 and
     * −1000 ≤ Z ≤ −300 (sensitivity-adjusted counts).
     *
     * @return {passed (1 or 0), x, y, z}
     * @throws IOException on a bus error, timeout, HOFL or DERR
     */
    public synchronized double[] selfTest() throws IOException {
        connection.write(REG_CNTL, new byte[]{MODE_POWER_DOWN});
        sleep(1);
        connection.write(REG_ASTC, new byte[]{(byte) ASTC_SELF});
        int[] raw;
        try {
            raw = measureRaw(MODE_SELF_TEST);
        } finally {
            connection.write(REG_ASTC, new byte[]{0});
        }
        double x = adjust(raw[0], 0), y = adjust(raw[1], 1), z = adjust(raw[2], 2);
        boolean ok = x >= -100 && x <= 100 && y >= -100 && y <= 100 && z >= -1000 && z <= -300;
        return new double[]{ok ? 1 : 0, x, y, z};
    }

    /**
     * Sets power-down mode ({@code CNTL} ← 0x00).
     *
     * @throws IOException on a bus error
     */
    public synchronized void powerDown() throws IOException {
        connection.write(REG_CNTL, new byte[]{MODE_POWER_DOWN});
    }

    /**
     * Reads the device ID.
     *
     * @return WIA (0x48)
     * @throws IOException on a bus error
     */
    public synchronized int whoAmI() throws IOException {
        return connection.read(REG_WIA, 1)[0] & 0xFF;
    }

    /**
     * Reads the AKM device information register.
     *
     * @return INFO
     * @throws IOException on a bus error
     */
    public synchronized int info() throws IOException {
        return connection.read(REG_INFO, 1)[0] & 0xFF;
    }

    /**
     * Sets the software hard-iron offset subtracted by {@link #readField()}.
     *
     * @param x X offset in µT
     * @param y Y offset in µT
     * @param z Z offset in µT
     */
    public synchronized void setOffset(double x, double y, double z) {
        offset[0] = x;
        offset[1] = y;
        offset[2] = z;
    }

    /**
     * Returns the software hard-iron offset.
     *
     * @return {x, y, z} in µT
     */
    public synchronized double[] getOffset() {
        return offset.clone();
    }

    /**
     * Min/max hard-iron calibration; rotate the board while it runs. The midpoint per axis is
     * stored as the offset.
     *
     * @param seconds duration of the calibration
     * @return the stored {x, y, z} offset in µT
     * @throws IOException on a bus error
     */
    public synchronized double[] calibrate(double seconds) throws IOException {
        offset[0] = offset[1] = offset[2] = 0;
        double[] lo = null, hi = null;
        long end = elapsedMs + (long) (seconds * 1000);
        for (;;) {
            try {
                double[] f = field(measureRaw(MODE_SINGLE));
                if (lo == null) {
                    lo = f.clone();
                    hi = f.clone();
                } else {
                    for (int i = 0; i < 3; i++) {
                        lo[i] = Math.min(lo[i], f[i]);
                        hi[i] = Math.max(hi[i], f[i]);
                    }
                }
            } catch (AK8975Exception e) {
                // skip invalid samples
            }
            if (elapsedMs >= end) break;
            sleep(10);
        }
        if (lo != null) {
            for (int i = 0; i < 3; i++) offset[i] = (lo[i] + hi[i]) / 2;
        }
        return offset.clone();
    }

    /**
     * Disables the I²C interface (writes 0x1B to I2CDIS). Irreversible until VDD/VID are cycled.
     *
     * @param confirm must be {@code true}
     * @throws IllegalArgumentException unless {@code confirm} is true
     * @throws IOException on a bus error
     */
    public synchronized void disableI2c(boolean confirm) throws IOException {
        if (!confirm) throw new IllegalArgumentException("disableI2c requires confirm = true");
        connection.write(REG_I2CDIS, new byte[]{(byte) I2CDIS_KEY});
    }

    /**
     * Reports whether DRDY is set (reads ST1, does not clear it).
     *
     * @return {@code true} when a measurement has finished
     * @throws IOException on a bus error
     */
    public synchronized boolean pollInterrupt() throws IOException {
        return (connection.read(REG_ST1, 1)[0] & ST1_DRDY) != 0;
    }

    /**
     * Subscribes to DRDY using {@code connection.intPin()} or a 5 ms polling thread.
     *
     * @param callback receives the offset-corrected field in µT
     * @throws IOException on a bus error
     */
    public void onInterrupt(TriConsumer callback) throws IOException {
        onInterrupt(callback, connection.intPin());
    }

    /**
     * Subscribes to DRDY, overriding which {@link InputPin} delivers rising edges.
     *
     * @param callback receives the offset-corrected field in µT
     * @param pin      DRDY pin to arm, or {@code null} to force the polling fallback
     * @throws IOException on a bus error
     */
    public void onInterrupt(TriConsumer callback, InputPin pin) throws IOException {
        offInterrupt();
        synchronized (this) {
            this.callback = callback;
            connection.write(REG_CNTL, new byte[]{MODE_SINGLE});
        }
        if (pin != null) {
            this.intPin = pin;
            pin.onEdge(edgeHandler, EdgeTrigger.RISING);
        } else {
            polling = true;
            pollThread = new Thread(() -> {
                while (polling) {
                    try {
                        if (pollInterrupt()) handleEdge();
                    } catch (IOException e) {
                        // retry on the next tick
                    }
                    try {
                        Thread.sleep(5);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
            }, "ak8975-poll");
            pollThread.setDaemon(true);
            pollThread.start();
        }
    }

    /** Unsubscribes, stops delivery and enters power-down. */
    public void offInterrupt() {
        boolean active;
        synchronized (this) {
            active = callback != null;
            callback = null;
        }
        if (intPin != null) {
            intPin.offEdge(edgeHandler);
            intPin = null;
        }
        polling = false;
        if (pollThread != null) {
            pollThread.interrupt();
            pollThread = null;
        }
        if (active) {
            try {
                powerDown();
            } catch (IOException e) {
                // best effort
            }
        }
    }

    private synchronized void handleEdge() {
        TriConsumer cb = callback;
        if (cb == null) return;
        double[] f = null;
        try {
            f = field(readData());
        } catch (IOException e) {
            // invalid sample: restart below
        }
        try {
            connection.write(REG_CNTL, new byte[]{MODE_SINGLE});
        } catch (IOException e) {
            return;
        }
        if (f != null) cb.accept(f[0] - offset[0], f[1] - offset[1], f[2] - offset[2]);
    }
}
