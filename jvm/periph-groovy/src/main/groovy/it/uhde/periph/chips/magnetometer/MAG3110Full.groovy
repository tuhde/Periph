package it.uhde.periph.chips.magnetometer

import groovy.transform.CompileStatic
import it.uhde.periph.connection.EdgeHandler
import it.uhde.periph.connection.EdgeTrigger
import it.uhde.periph.connection.InputPin
import it.uhde.periph.connection.RegisterConnection

import java.io.IOException

/**
 * MAG3110 full interface — data rate, standby/active, triggered measurement, fast read, raw mode,
 * user offsets, die temperature, sensor reset, heading and the INT1 data-ready interrupt.
 * Extends {@link MAG3110Minimal}.
 *
 * <p>{@link #onInterrupt(Closure)} uses {@code connection.intPin()} if wired (INT1 rising edge),
 * otherwise a polling thread at the ODR period; the callback receives the field in µT as
 * {@code (x, y, z)}.
 */
@CompileStatic
class MAG3110Full extends MAG3110Minimal {

    private static final int[] OVERSAMPLING = [16, 32, 64, 128] as int[]
    private static final int OFFSET_LIMIT = 10000

    private volatile Closure callback
    private InputPin intPin
    private volatile boolean polling = false
    private Thread pollThread
    private final EdgeHandler edgeHandler = { -> handleEdge() } as EdgeHandler

    /**
     * Creates the driver; no bus access.
     *
     * @param connection register connection bound to 0x0E; an optional {@code intPin()} (INT1) is used by {@link #onInterrupt}
     */
    MAG3110Full(RegisterConnection connection) {
        super(connection)
    }

    private void writeCtrl1(int value) throws IOException {
        int c = readByte(REG_CTRL_REG1)
        if ((c & CTRL1_AC) != 0) writeByte(REG_CTRL_REG1, c & ~CTRL1_AC)
        writeByte(REG_CTRL_REG1, value)
    }

    private void writeCtrl2(int extra) throws IOException {
        writeByte(REG_CTRL_REG2, CTRL2_AUTO_MRST_EN | (rawMode ? CTRL2_RAW : 0) | extra)
    }

    private static double odrOf(int dr, int os) {
        return 80.0d / (1 << (dr + os))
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
    synchronized void setRate(double odrHz, int oversampling = 16) throws IOException {
        int os = -1
        for (int i = 0; i < OVERSAMPLING.length; i++) {
            if (OVERSAMPLING[i] == oversampling) os = i
        }
        if (os < 0) throw new IllegalArgumentException("oversampling must be 16, 32, 64 or 128")
        if (!(odrHz > 0)) throw new IllegalArgumentException("odrHz must be > 0")
        int best = 0
        for (int dr = 1; dr < 8; dr++) {
            if (Math.abs(odrOf(dr, os) - odrHz) < Math.abs(odrOf(best, os) - odrHz)) best = dr
        }
        int c = readByte(REG_CTRL_REG1)
        writeCtrl1((best << 5) | (os << 3) | (c & (CTRL1_FR | CTRL1_AC)))
        timeoutMs = Math.max(TIMEOUT_MS, (long) (2000.0d / odrOf(best, os)))
    }

    /**
     * Reads the output data rate and oversampling ratio from CTRL_REG1.
     *
     * @return {odrHz, oversampling}
     * @throws IOException on a bus error
     */
    synchronized double[] getRate() throws IOException {
        int c = readByte(REG_CTRL_REG1)
        int os = (c >> 3) & 0x03
        return [odrOf(c >> 5, os), (double) (16 << os)] as double[]
    }

    /**
     * Enters STANDBY (AC ← 0).
     *
     * @throws IOException on a bus error
     */
    synchronized void standby() throws IOException {
        writeByte(REG_CTRL_REG1, readByte(REG_CTRL_REG1) & ~(CTRL1_AC | CTRL1_TM))
    }

    /**
     * Enters ACTIVE: continuous measurements at the programmed ODR (AC ← 1).
     *
     * @throws IOException on a bus error
     */
    synchronized void active() throws IOException {
        writeByte(REG_CTRL_REG1, (readByte(REG_CTRL_REG1) & ~CTRL1_TM) | CTRL1_AC)
    }

    /**
     * Triggered single measurement from STANDBY (TM ← 1); the chip stays in STANDBY.
     *
     * @return {x, y, z} in µT
     * @throws IOException on a bus error or a timeout
     */
    synchronized double[] trigger() throws IOException {
        standby()
        readData() // clear a stale ZYXDR
        writeByte(REG_CTRL_REG1, (readByte(REG_CTRL_REG1) & ~CTRL1_AC) | CTRL1_TM)
        return readField()
    }

    /**
     * Enables or disables Fast Read (FR): only the MSB registers are read, so the resolution is
     * 256 counts (25.6 µT). The chip passes through STANDBY and its mode is restored.
     *
     * @param on {@code true} for 8-bit reads
     * @throws IOException on a bus error
     */
    synchronized void setFastRead(boolean on) throws IOException {
        int c = readByte(REG_CTRL_REG1) & ~(CTRL1_TM | CTRL1_FR)
        if (on) c |= CTRL1_FR
        writeCtrl1(c)
        fast = on
    }

    /**
     * Selects raw data (no user offset; the factory calibration stays applied) or
     * offset-corrected data (RAW bit).
     *
     * @param raw {@code true} sets RAW
     * @throws IOException on a bus error
     */
    synchronized void setRawMode(boolean raw) throws IOException {
        this.@rawMode = raw
        writeCtrl2(0)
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
    synchronized void setOffsets(int x, int y, int z) throws IOException {
        int[] off = [x, y, z] as int[]
        byte[] d = new byte[6]
        for (int i = 0; i < 3; i++) {
            if (off[i] < -OFFSET_LIMIT || off[i] > OFFSET_LIMIT) {
                throw new IllegalArgumentException("offset must be within ±10000 counts")
            }
            int w = (off[i] << 1) & 0xFFFF
            d[2 * i] = (byte) (w >> 8)
            d[2 * i + 1] = (byte) (w & 0xFF)
        }
        connection.write(REG_OFF_X_MSB, d)
    }

    /**
     * Reads the user offset registers.
     *
     * @return {x, y, z} offsets in counts
     * @throws IOException on a bus error
     */
    synchronized int[] getOffsets() throws IOException {
        byte[] d = connection.read(REG_OFF_X_MSB, 6)
        int[] o = new int[3]
        for (int i = 0; i < 3; i++) {
            o[i] = ((int) (short) (((d[2 * i] & 0xFF) << 8) | (d[2 * i + 1] & 0xFF))) >> 1
        }
        return o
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
    synchronized int[] calibrateOffsets(int samples = 100) throws IOException {
        if (samples < 1) throw new IllegalArgumentException("samples must be >= 1")
        boolean wasRaw = rawMode
        setRawMode(true)
        int[] lo = [32767, 32767, 32767] as int[]
        int[] hi = [-32768, -32768, -32768] as int[]
        try {
            for (int n = 0; n < samples; n++) {
                int[] r = readRaw()
                for (int i = 0; i < 3; i++) {
                    lo[i] = Math.min(lo[i], r[i])
                    hi[i] = Math.max(hi[i], r[i])
                }
            }
        } finally {
            setRawMode(wasRaw)
        }
        int[] off = new int[3]
        for (int i = 0; i < 3; i++) {
            int mid = (lo[i] + hi[i]).intdiv(2)   // truncates toward zero
            off[i] = Math.max(-OFFSET_LIMIT, Math.min(OFFSET_LIMIT, mid))
        }
        setOffsets(off[0], off[1], off[2])
        return off
    }

    /**
     * Reads the die temperature (1 °C/LSB, offset not trimmed).
     *
     * @return temperature in °C
     * @throws IOException on a bus error
     */
    synchronized double readTemperature() throws IOException {
        return (double) connection.read(REG_DIE_TEMP, 1)[0]
    }

    /**
     * Reads DR_STATUS (ZYXOW … XDR flags).
     *
     * @return DR_STATUS
     * @throws IOException on a bus error
     */
    synchronized int readStatus() throws IOException {
        return readByte(REG_DR_STATUS)
    }

    /**
     * One-shot magnetic sensor reset (Mag_RST); waits until it self-clears.
     *
     * @throws MAG3110Exception if Mag_RST does not clear within 100 ms
     * @throws IOException on a bus error
     */
    synchronized void sensorReset() throws IOException {
        writeCtrl2(CTRL2_MAG_RST)
        long waited = 0
        while ((readByte(REG_CTRL_REG2) & CTRL2_MAG_RST) != 0) {
            if (waited >= TIMEOUT_MS) throw new MAG3110Exception("MAG3110 sensor reset timeout")
            delayMs(1)
            waited++
        }
    }

    /**
     * Reads the device ID.
     *
     * @return WHO_AM_I (0xC4)
     * @throws IOException on a bus error
     */
    synchronized int whoAmI() throws IOException {
        return readByte(REG_WHO_AM_I)
    }

    /**
     * Compass heading from atan2(y, x) of a fresh reading (board level, no tilt compensation).
     *
     * @return heading in degrees, 0–360
     * @throws IOException on a bus error or a timeout
     */
    synchronized double heading() throws IOException {
        double[] f = readField()
        return (Math.toDegrees(Math.atan2(f[1], f[0])) + 360.0d) % 360.0d
    }

    /**
     * Reports whether ZYXDR is set (reads DR_STATUS only; does not clear INT1).
     *
     * @return {@code true} when new data is available
     * @throws IOException on a bus error
     */
    synchronized boolean pollInterrupt() throws IOException {
        return (readByte(REG_DR_STATUS) & DR_ZYXDR) != 0
    }

    /**
     * Subscribes to INT1 using {@code connection.intPin()} or a polling thread at the ODR period.
     *
     * @param callback closure called with {@code (x, y, z)} in µT for every new sample
     * @throws IOException on a bus error
     */
    void onInterrupt(Closure callback) throws IOException {
        onInterrupt(callback, connection.intPin())
    }

    /**
     * Subscribes to INT1, overriding which {@link InputPin} delivers rising edges.
     *
     * @param callback closure called with {@code (x, y, z)} in µT for every new sample
     * @param pin      INT1 pin to arm, or {@code null} to force the polling fallback
     * @throws IOException on a bus error
     */
    void onInterrupt(Closure callback, InputPin pin) throws IOException {
        offInterrupt()
        long periodMs = Math.max(1L, Math.round(1000.0d / getRate()[0]))
        synchronized (this) {
            this.callback = callback
        }
        if (pin != null) {
            this.intPin = pin
            pin.onEdge(edgeHandler, EdgeTrigger.RISING)
            synchronized (this) {
                readData() // clear a pending INT1
            }
        } else {
            polling = true
            pollThread = new Thread({ ->
                while (polling) {
                    try {
                        if (pollInterrupt()) handleEdge()
                    } catch (IOException ignored) {
                        // retry on the next period
                    }
                    try {
                        Thread.sleep(periodMs)
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt()
                        break
                    }
                }
            } as Runnable, 'mag3110-poll')
            pollThread.setDaemon(true)
            pollThread.start()
        }
    }

    /** Unsubscribes and stops the polling thread. */
    void offInterrupt() {
        synchronized (this) {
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
    }

    private synchronized void handleEdge() {
        Closure cb = callback
        if (cb == null) return
        double[] f
        try {
            f = toUt(readData())
        } catch (IOException ignored) {
            return
        }
        cb.call(f[0], f[1], f[2])
    }
}
