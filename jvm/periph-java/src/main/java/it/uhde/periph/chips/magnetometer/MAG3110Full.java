package it.uhde.periph.chips.magnetometer;

import it.uhde.periph.connection.EdgeHandler;
import it.uhde.periph.connection.EdgeTrigger;
import it.uhde.periph.connection.InputPin;
import it.uhde.periph.connection.RegisterConnection;

import java.io.IOException;

/**
 * MAG3110 full interface — data rate, standby/active, triggered measurement, fast read, raw mode,
 * user offsets, die temperature, sensor reset, heading and the INT1 data-ready interrupt.
 * Extends {@link MAG3110Minimal}.
 *
 * <p>{@link #onInterrupt(TriConsumer)} uses {@code connection.intPin()} if wired (INT1 rising
 * edge), otherwise a polling thread at the ODR period; the callback receives the field in µT.
 */
public class MAG3110Full extends MAG3110Minimal {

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

    private static final int[] OVERSAMPLING = {16, 32, 64, 128};
    private static final int OFFSET_LIMIT = 10000;

    private TriConsumer callback;
    private InputPin intPin;
    private volatile boolean polling = false;
    private Thread pollThread;
    private final EdgeHandler edgeHandler = this::handleEdge;

    /**
     * Creates the driver; no bus access.
     *
     * @param connection register connection bound to 0x0E; an optional {@code intPin()} (INT1) is used by {@link #onInterrupt}
     */
    public MAG3110Full(RegisterConnection connection) {
        super(connection);
    }

    private void writeCtrl1(int value) throws IOException {
        int c = read8(REG_CTRL_REG1);
        if ((c & CTRL1_AC) != 0) write8(REG_CTRL_REG1, c & ~CTRL1_AC);
        write8(REG_CTRL_REG1, value);
    }

    private void writeCtrl2(int extra) throws IOException {
        write8(REG_CTRL_REG2, CTRL2_AUTO_MRST_EN | (rawMode ? CTRL2_RAW : 0) | extra);
    }

    private static double odrOf(int dr, int os) {
        return 80.0 / (1 << (dr + os));
    }

    /**
     * Selects the DR code whose ODR (80 / 2^(DR + OS) Hz) is nearest to {@code odrHz}; the chip
     * passes through STANDBY and its mode is restored.
     *
     * @param odrHz        requested output data rate in Hz (&gt; 0)
     * @param oversampling 16, 32, 64 or 128
     * @throws IllegalArgumentException on an invalid oversampling ratio or a rate ≤ 0
     * @throws IOException on a bus error
     */
    public synchronized void setRate(double odrHz, int oversampling) throws IOException {
        int os = -1;
        for (int i = 0; i < OVERSAMPLING.length; i++) if (OVERSAMPLING[i] == oversampling) os = i;
        if (os < 0) throw new IllegalArgumentException("oversampling must be 16, 32, 64 or 128");
        if (!(odrHz > 0)) throw new IllegalArgumentException("odrHz must be > 0");
        int best = 0;
        for (int dr = 1; dr < 8; dr++) {
            if (Math.abs(odrOf(dr, os) - odrHz) < Math.abs(odrOf(best, os) - odrHz)) best = dr;
        }
        int c = read8(REG_CTRL_REG1);
        writeCtrl1((best << 5) | (os << 3) | (c & (CTRL1_FR | CTRL1_AC)));
        timeoutMs = Math.max(TIMEOUT_MS, (long) (2000.0 / odrOf(best, os)));
    }

    /**
     * Selects the nearest ODR with 16× oversampling.
     *
     * @param odrHz requested output data rate in Hz (&gt; 0)
     * @throws IOException on a bus error
     */
    public void setRate(double odrHz) throws IOException {
        setRate(odrHz, 16);
    }

    /**
     * Reads the output data rate and oversampling ratio from CTRL_REG1.
     *
     * @return {odrHz, oversampling}
     * @throws IOException on a bus error
     */
    public synchronized double[] getRate() throws IOException {
        int c = read8(REG_CTRL_REG1);
        int os = (c >> 3) & 0x03;
        return new double[]{odrOf(c >> 5, os), 16 << os};
    }

    /**
     * Enters STANDBY (AC ← 0).
     *
     * @throws IOException on a bus error
     */
    public synchronized void standby() throws IOException {
        write8(REG_CTRL_REG1, read8(REG_CTRL_REG1) & ~(CTRL1_AC | CTRL1_TM));
    }

    /**
     * Enters ACTIVE: continuous measurements at the programmed ODR (AC ← 1).
     *
     * @throws IOException on a bus error
     */
    public synchronized void active() throws IOException {
        write8(REG_CTRL_REG1, (read8(REG_CTRL_REG1) & ~CTRL1_TM) | CTRL1_AC);
    }

    /**
     * Triggered single measurement from STANDBY (TM ← 1); the chip stays in STANDBY.
     *
     * @return {x, y, z} in µT
     * @throws IOException on a bus error or a timeout
     */
    public synchronized double[] trigger() throws IOException {
        standby();
        readData(); // clear a stale ZYXDR
        write8(REG_CTRL_REG1, (read8(REG_CTRL_REG1) & ~CTRL1_AC) | CTRL1_TM);
        return readField();
    }

    /**
     * Enables or disables Fast Read (FR): only the MSB registers are read, so the resolution is
     * 256 counts (25.6 µT). The chip passes through STANDBY and its mode is restored.
     *
     * @param on {@code true} for 8-bit reads
     * @throws IOException on a bus error
     */
    public synchronized void setFastRead(boolean on) throws IOException {
        int c = read8(REG_CTRL_REG1) & ~(CTRL1_TM | CTRL1_FR);
        if (on) c |= CTRL1_FR;
        writeCtrl1(c);
        fast = on;
    }

    /**
     * Selects raw data (no user offset; the factory calibration stays applied) or
     * offset-corrected data (RAW bit).
     *
     * @param raw {@code true} sets RAW
     * @throws IOException on a bus error
     */
    public synchronized void setRawMode(boolean raw) throws IOException {
        rawMode = raw;
        writeCtrl2(0);
    }

    /**
     * Writes the user offset registers (applied when RAW = 0).
     *
     * @param x X offset in counts (±10000)
     * @param y Y offset in counts (±10000)
     * @param z Z offset in counts (±10000)
     * @throws IllegalArgumentException if an offset is outside ±10000
     * @throws IOException on a bus error
     */
    public synchronized void setOffsets(int x, int y, int z) throws IOException {
        int[] off = {x, y, z};
        byte[] d = new byte[6];
        for (int i = 0; i < 3; i++) {
            if (off[i] < -OFFSET_LIMIT || off[i] > OFFSET_LIMIT) {
                throw new IllegalArgumentException("offset must be within ±10000 counts");
            }
            int w = (off[i] << 1) & 0xFFFF;
            d[2 * i] = (byte) (w >> 8);
            d[2 * i + 1] = (byte) w;
        }
        connection.write(REG_OFF_X_MSB, d);
    }

    /**
     * Reads the user offset registers.
     *
     * @return {x, y, z} offsets in counts
     * @throws IOException on a bus error
     */
    public synchronized int[] getOffsets() throws IOException {
        byte[] d = connection.read(REG_OFF_X_MSB, 6);
        int[] o = new int[3];
        for (int i = 0; i < 3; i++) o[i] = (short) (((d[2 * i] & 0xFF) << 8) | (d[2 * i + 1] & 0xFF)) >> 1;
        return o;
    }

    /**
     * Hard-iron calibration: rotate the board through all orientations while it samples raw
     * readings (RAW = 1); (max + min) / 2 per axis is stored in the offset registers and the
     * previous RAW setting restored.
     *
     * @param samples number of readings (at 80 Hz, 100 samples take 1.25 s)
     * @return the stored {x, y, z} offsets in counts
     * @throws IllegalArgumentException if {@code samples} &lt; 1
     * @throws IOException on a bus error or a timeout
     */
    public synchronized int[] calibrateOffsets(int samples) throws IOException {
        if (samples < 1) throw new IllegalArgumentException("samples must be >= 1");
        boolean wasRaw = rawMode;
        setRawMode(true);
        int[] lo = {32767, 32767, 32767};
        int[] hi = {-32768, -32768, -32768};
        try {
            for (int n = 0; n < samples; n++) {
                int[] r = readRaw();
                for (int i = 0; i < 3; i++) {
                    lo[i] = Math.min(lo[i], r[i]);
                    hi[i] = Math.max(hi[i], r[i]);
                }
            }
        } finally {
            setRawMode(wasRaw);
        }
        int[] off = new int[3];
        for (int i = 0; i < 3; i++) off[i] = Math.max(-OFFSET_LIMIT, Math.min(OFFSET_LIMIT, (lo[i] + hi[i]) / 2));
        setOffsets(off[0], off[1], off[2]);
        return off;
    }

    /**
     * Hard-iron calibration with 100 samples.
     *
     * @return the stored {x, y, z} offsets in counts
     * @throws IOException on a bus error or a timeout
     */
    public int[] calibrateOffsets() throws IOException {
        return calibrateOffsets(100);
    }

    /**
     * Reads the die temperature (1 °C/LSB, offset not trimmed).
     *
     * @return temperature in °C
     * @throws IOException on a bus error
     */
    public synchronized double readTemperature() throws IOException {
        return connection.read(REG_DIE_TEMP, 1)[0];
    }

    /**
     * Reads DR_STATUS (ZYXOW … XDR flags).
     *
     * @return DR_STATUS
     * @throws IOException on a bus error
     */
    public synchronized int readStatus() throws IOException {
        return read8(REG_DR_STATUS);
    }

    /**
     * One-shot magnetic sensor reset (Mag_RST); waits until it self-clears.
     *
     * @throws MAG3110Exception if Mag_RST does not clear within 100 ms
     * @throws IOException on a bus error
     */
    public synchronized void sensorReset() throws IOException {
        writeCtrl2(CTRL2_MAG_RST);
        for (long waited = 0; ; waited++) {
            if ((read8(REG_CTRL_REG2) & CTRL2_MAG_RST) == 0) return;
            if (waited >= TIMEOUT_MS) throw new MAG3110Exception("MAG3110 sensor reset timeout");
            sleep(1);
        }
    }

    /**
     * Reads the device ID.
     *
     * @return WHO_AM_I (0xC4)
     * @throws IOException on a bus error
     */
    public synchronized int whoAmI() throws IOException {
        return read8(REG_WHO_AM_I);
    }

    /**
     * Compass heading from atan2(y, x) of a fresh reading (board level, no tilt compensation).
     *
     * @return heading in degrees, 0–360
     * @throws IOException on a bus error or a timeout
     */
    public synchronized double heading() throws IOException {
        double[] f = readField();
        return (Math.toDegrees(Math.atan2(f[1], f[0])) + 360.0) % 360.0;
    }

    /**
     * Reports whether ZYXDR is set (reads DR_STATUS only; does not clear INT1).
     *
     * @return {@code true} when new data is available
     * @throws IOException on a bus error
     */
    public synchronized boolean pollInterrupt() throws IOException {
        return (read8(REG_DR_STATUS) & DR_ZYXDR) != 0;
    }

    /**
     * Subscribes to INT1 using {@code connection.intPin()} or a polling thread at the ODR period.
     *
     * @param callback receives the field in µT for every new sample
     * @throws IOException on a bus error
     */
    public void onInterrupt(TriConsumer callback) throws IOException {
        onInterrupt(callback, connection.intPin());
    }

    /**
     * Subscribes to INT1, overriding which {@link InputPin} delivers rising edges.
     *
     * @param callback receives the field in µT for every new sample
     * @param pin      INT1 pin to arm, or {@code null} to force the polling fallback
     * @throws IOException on a bus error
     */
    public void onInterrupt(TriConsumer callback, InputPin pin) throws IOException {
        offInterrupt();
        long periodMs = Math.max(1, Math.round(1000.0 / getRate()[0]));
        synchronized (this) {
            this.callback = callback;
        }
        if (pin != null) {
            this.intPin = pin;
            pin.onEdge(edgeHandler, EdgeTrigger.RISING);
            synchronized (this) {
                readData(); // clear a pending INT1
            }
        } else {
            polling = true;
            pollThread = new Thread(() -> {
                while (polling) {
                    try {
                        if (pollInterrupt()) handleEdge();
                    } catch (IOException e) {
                        // retry on the next period
                    }
                    try {
                        Thread.sleep(periodMs);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
            }, "mag3110-poll");
            pollThread.setDaemon(true);
            pollThread.start();
        }
    }

    /** Unsubscribes and stops the polling thread. */
    public void offInterrupt() {
        synchronized (this) {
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
    }

    private synchronized void handleEdge() {
        TriConsumer cb = callback;
        if (cb == null) return;
        try {
            double[] f = toUt(readData());
            cb.accept(f[0], f[1], f[2]);
        } catch (IOException e) {
            // skip this sample
        }
    }
}
