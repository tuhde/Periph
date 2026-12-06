package it.uhde.periph.chips.gyroscope;

import it.uhde.periph.connection.EdgeHandler;
import it.uhde.periph.connection.EdgeTrigger;
import it.uhde.periph.connection.InputPin;
import it.uhde.periph.connection.RegisterConnection;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;

/**
 * FXAS21002C full driver — extends {@link FXAS21002CMinimal} with ODR / full
 * scale / filter configuration, power modes, temperature, self-test, FIFO,
 * rate-threshold detection and interrupts.
 *
 * <p>Registers the chip only accepts in Standby or Ready mode are changed by
 * briefly dropping to Standby and then restoring the previous mode.
 */
public class FXAS21002CFull extends FXAS21002CMinimal {

    /** Interrupt source: new sample ready ({@code SRC_DRDY}). */
    public static final int SOURCE_DATA_READY = 0x01;
    /** Interrupt source: rate-threshold event ({@code SRC_RT}). */
    public static final int SOURCE_RATE_THRESHOLD = 0x02;
    /** Interrupt source: FIFO watermark or overflow ({@code SRC_FIFO}). */
    public static final int SOURCE_FIFO = 0x04;

    /** Power mode: Standby (register access only). */
    public static final String MODE_STANDBY = "standby";
    /** Power mode: Ready (drive circuits running, no measurement). */
    public static final String MODE_READY = "ready";
    /** Power mode: Active (measuring). */
    public static final String MODE_ACTIVE = "active";

    /** FIFO mode: disabled. */
    public static final String FIFO_OFF = "off";
    /** FIFO mode: circular buffer. */
    public static final String FIFO_CIRCULAR = "circular";
    /** FIFO mode: stop when full. */
    public static final String FIFO_STOP = "stop";

    private static final double[] ODR_TABLE = {800, 400, 200, 100, 50, 25, 12.5};

    private volatile IntConsumer callback;
    private InputPin intPinUsed;
    private volatile boolean polling = false;
    private Thread pollThread;

    /**
     * Fixed edge handler instance, reused across onEdge()/offEdge() calls. A
     * method reference is not guaranteed by the JLS to evaluate to the same
     * object each time, so offEdge() could silently fail to remove it.
     */
    private final EdgeHandler edgeHandler = this::handleEdge;

    /**
     * @param connection RegisterConnection (I²C, SMBus or SPI) bound to the device
     * @throws IOException on bus error or if {@code WHO_AM_I} is not 0xD7
     */
    public FXAS21002CFull(RegisterConnection connection) throws IOException {
        super(connection);
    }

    /** Drop to Standby; returns the previous mode bits for {@link #restore(int)}. */
    private int enterStandby() throws IOException {
        int ctrl1 = readReg(REG_CTRL_REG1);
        int prev = ctrl1 & MODE_MASK;
        if (prev != 0) {
            writeReg(REG_CTRL_REG1, ctrl1 & ~MODE_MASK & 0xFF);
        }
        return prev;
    }

    /** Return to the mode bits saved by {@link #enterStandby()}. */
    private void restore(int prev) throws IOException {
        if (prev == 0) {
            return;
        }
        int ctrl1 = readReg(REG_CTRL_REG1);
        writeReg(REG_CTRL_REG1, (ctrl1 & ~MODE_MASK & 0xFF) | prev);
        sleepMs((prev & ACTIVE) != 0 ? activeWaitMs(false) : 5);
    }

    /**
     * Configure ODR, full scale, low-pass bandwidth and range doubling. Goes
     * to Standby, writes {@code CTRL_REG0} / {@code CTRL_REG3} / {@code DR} and
     * returns to the previous mode.
     *
     * @param odr output data rate in Hz: 12.5, 25, 50, 100, 200, 400 or 800
     * @param fullScale full scale in dps: 250, 500, 1000 or 2000
     * @param bandwidth low-pass cutoff code 0-2 ({@code BW}; 0 = widest)
     * @param doubleRange true to double every full scale ({@code FS_DOUBLE})
     * @throws IOException on bus error
     * @throws IllegalArgumentException if an argument is out of range
     */
    public void configure(double odr, int fullScale, int bandwidth, boolean doubleRange) throws IOException {
        int dr = -1;
        for (int i = 0; i < ODR_TABLE.length; i++) {
            if (Math.abs(ODR_TABLE[i] - odr) < 0.01) {
                dr = i;
            }
        }
        if (dr < 0) {
            throw new IllegalArgumentException("odr must be 12.5, 25, 50, 100, 200, 400 or 800");
        }
        int fs;
        switch (fullScale) {
            case 250:  fs = 3; break;
            case 500:  fs = 2; break;
            case 1000: fs = 1; break;
            case 2000: fs = 0; break;
            default: throw new IllegalArgumentException("fullScale must be 250, 500, 1000 or 2000");
        }
        if (bandwidth < 0 || bandwidth > 2) {
            throw new IllegalArgumentException("bandwidth must be 0..2");
        }
        int prev = enterStandby();
        modify(REG_CTRL_REG0, 0xC3, (bandwidth << 6) | fs);
        modify(REG_CTRL_REG3, 0x01, doubleRange ? 1 : 0);
        modify(REG_CTRL_REG1, 0x1C, dr << 2);
        this.fullScale = fullScale;
        this.doubleRange = doubleRange;
        this.odr = odr;
        restore(prev);
    }

    /**
     * Set the power mode, waiting the datasheet transition time when entering
     * Active (1/ODR + 60 ms from Standby, 1/ODR + 5 ms from Ready).
     *
     * @param mode {@link #MODE_STANDBY}, {@link #MODE_READY} or {@link #MODE_ACTIVE}
     * @throws IOException on bus error
     * @throws IllegalArgumentException if the mode name is invalid
     */
    public void setMode(String mode) throws IOException {
        int bits;
        if (MODE_STANDBY.equals(mode)) {
            bits = 0;
        } else if (MODE_READY.equals(mode)) {
            bits = READY;
        } else if (MODE_ACTIVE.equals(mode)) {
            bits = ACTIVE;
        } else {
            throw new IllegalArgumentException("mode must be 'standby', 'ready' or 'active'");
        }
        int ctrl1 = readReg(REG_CTRL_REG1);
        int was = ctrl1 & MODE_MASK;
        writeReg(REG_CTRL_REG1, (ctrl1 & ~MODE_MASK & 0xFF) | bits);
        if ((bits & ACTIVE) != 0) {
            sleepMs(activeWaitMs((was & READY) != 0 && (was & ACTIVE) == 0));
        } else if (bits != 0) {
            sleepMs(5);
        }
    }

    /**
     * Software-reset the chip and re-apply the Minimal defaults. The device
     * does not acknowledge the {@code RST} write, so the resulting error is
     * ignored; the boot is awaited by polling {@code WHO_AM_I}. The chip is
     * left in Standby; call {@code setMode(MODE_ACTIVE)} to resume measurement.
     *
     * @throws IOException on bus error after the reset
     */
    public void reset() throws IOException {
        try {
            writeReg(REG_CTRL_REG1, 0x40);
        } catch (IOException e) {
            // The chip resets immediately and does not ACK the write.
        }
        for (int i = 0; i < 20; i++) {
            sleepMs(5);
            try {
                if (readReg(REG_WHO_AM_I) == WHO_AM_I_VALUE) {
                    break;
                }
            } catch (IOException e) {
                // still booting
            }
        }
        fullScale = 250;
        doubleRange = false;
        odr = 100.0;
        writeReg(REG_CTRL_REG0, CTRL_REG0_DEFAULT);
        writeReg(REG_CTRL_REG1, CTRL_REG1_DEFAULT);
    }

    /**
     * Read the device ID register.
     *
     * @return {@code WHO_AM_I} (0xD7)
     * @throws IOException on bus error
     */
    public int whoAmI() throws IOException {
        return readReg(REG_WHO_AM_I);
    }

    /**
     * Read the raw signed 16-bit counts.
     *
     * @return {@code {x, y, z}} raw counts
     * @throws IOException on bus error
     */
    public int[] gyroRaw() throws IOException {
        return readCounts();
    }

    /**
     * Read the angular rate in degrees per second.
     *
     * @return {@code {x, y, z}} in °/s
     * @throws IOException on bus error
     */
    public double[] gyroDps() throws IOException {
        int[] raw = readCounts();
        double s = sensitivityMdps() * 1e-3;
        return new double[] {raw[0] * s, raw[1] * s, raw[2] * s};
    }

    /**
     * Read the die temperature ({@code TEMP}, 1 °C/LSB, factory compensated
     * only in Active mode).
     *
     * @return temperature in °C
     * @throws IOException on bus error
     */
    public int temperature() throws IOException {
        return (byte) readReg(REG_TEMP);
    }

    /**
     * Check whether a new X/Y/Z sample set is ready.
     *
     * @return true if {@code DR_STATUS[ZYXDR]} is set
     * @throws IOException on bus error
     */
    public boolean dataReady() throws IOException {
        return (readReg(REG_DR_STATUS) & 0x08) != 0;
    }

    /**
     * Read {@code DR_STATUS} (data-ready and overwrite flags).
     *
     * @return the raw byte
     * @throws IOException on bus error
     */
    public int readStatus() throws IOException {
        return readReg(REG_DR_STATUS);
    }

    /**
     * Run the built-in self-test: measure at ±2000 dps with {@code ST} = 0 and
     * {@code ST} = 1 and return the per-axis difference. The datasheet expects
     * an absolute delta of 7000-25000 counts; the device must be stationary.
     * The configuration and mode are restored afterwards.
     *
     * @return {@code {dx, dy, dz}} raw count deltas
     * @throws IOException on bus error
     */
    public int[] selfTest() throws IOException {
        int wasMode = enterStandby();
        int reg0 = readReg(REG_CTRL_REG0);
        int reg3 = readReg(REG_CTRL_REG3);
        int base = readReg(REG_CTRL_REG1) & ~MODE_MASK & ~0x20 & 0xFF;
        writeReg(REG_CTRL_REG0, reg0 & 0xFC);
        writeReg(REG_CTRL_REG3, reg3 & 0xFE);
        int[][] samples = new int[2][];
        int[] st = {0x00, 0x20};
        for (int i = 0; i < 2; i++) {
            writeReg(REG_CTRL_REG1, base | st[i]);
            writeReg(REG_CTRL_REG1, base | st[i] | ACTIVE);
            sleepMs(activeWaitMs(false));
            samples[i] = readCounts();
            writeReg(REG_CTRL_REG1, base | st[i]);
        }
        writeReg(REG_CTRL_REG1, base);
        writeReg(REG_CTRL_REG0, reg0);
        writeReg(REG_CTRL_REG3, reg3);
        restore(wasMode);
        return new int[] {
            samples[1][0] - samples[0][0],
            samples[1][1] - samples[0][1],
            samples[1][2] - samples[0][2],
        };
    }

    /**
     * Enable or disable the high-pass filter and select its cutoff.
     *
     * @param enable true to enable ({@code HPF_EN})
     * @param cutoff {@code SEL} code 0-3 (0 = highest cutoff)
     * @throws IOException on bus error
     * @throws IllegalArgumentException if {@code cutoff} is not 0..3
     */
    public void setHighPass(boolean enable, int cutoff) throws IOException {
        if (cutoff < 0 || cutoff > 3) {
            throw new IllegalArgumentException("cutoff must be 0..3");
        }
        int prev = enterStandby();
        modify(REG_CTRL_REG0, 0x1C, (cutoff << 3) | (enable ? 0x04 : 0));
        restore(prev);
    }

    /**
     * Configure the 32-sample FIFO.
     *
     * @param mode {@link #FIFO_OFF}, {@link #FIFO_CIRCULAR} or {@link #FIFO_STOP}
     * @param watermark watermark 0-32 (0 = no watermark flag)
     * @throws IOException on bus error
     * @throws IllegalArgumentException if an argument is out of range
     */
    public void setFifo(String mode, int watermark) throws IOException {
        int code;
        if (FIFO_OFF.equals(mode)) {
            code = 0;
        } else if (FIFO_CIRCULAR.equals(mode)) {
            code = 1;
        } else if (FIFO_STOP.equals(mode)) {
            code = 2;
        } else {
            throw new IllegalArgumentException("mode must be 'off', 'circular' or 'stop'");
        }
        if (watermark < 0 || watermark > 32) {
            throw new IllegalArgumentException("watermark must be 0..32");
        }
        int prev = enterStandby();
        // Stop mode may only be left via the disabled state.
        writeReg(REG_F_SETUP, 0x00);
        if (code != 0) {
            writeReg(REG_F_SETUP, (code << 6) | (watermark & 0x3F));
        }
        restore(prev);
    }

    /**
     * Read the number of samples in the FIFO ({@code F_STATUS[F_CNT]}).
     *
     * @return sample count 0-32
     * @throws IOException on bus error
     */
    public int fifoCount() throws IOException {
        return readReg(REG_F_STATUS) & 0x3F;
    }

    /**
     * Drain the FIFO, one 6-byte burst per sample (each burst starts at
     * {@code OUT_X_MSB}, so the head sample is exposed and then advances).
     *
     * @return samples in rad/s, oldest first; each entry is {@code {x, y, z}}
     * @throws IOException on bus error
     */
    public List<double[]> readFifo() throws IOException {
        int n = fifoCount();
        List<double[]> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            out.add(gyro());
        }
        return out;
    }

    /**
     * Select where the register auto-increment wraps after {@code OUT_Z_LSB}.
     *
     * @param enable true to wrap to {@code OUT_X_MSB} (0x01), false to wrap to {@code STATUS}
     * @throws IOException on bus error
     */
    public void setWrapToOne(boolean enable) throws IOException {
        int prev = enterStandby();
        modify(REG_CTRL_REG3, 0x08, enable ? 0x08 : 0);
        restore(prev);
    }

    /**
     * Configure rate-threshold detection. {@code THS} = round(threshold /
     * (256 × sensitivity)) − 1, clamped 0-127.
     *
     * @param thresholdDps threshold in °/s (absolute value)
     * @param axes subset of {@code "xyz"}
     * @param count debounce count in ODR periods, 0-255
     * @param latch true to latch events until {@link #readRateThreshold()} ({@code ELE})
     * @param clearOnBelow true to reset the debounce counter when the rate falls below the threshold ({@code DBCNTM})
     * @throws IOException on bus error
     * @throws IllegalArgumentException if an argument is out of range
     */
    public void setRateThreshold(double thresholdDps, String axes, int count, boolean latch,
                                 boolean clearOnBelow) throws IOException {
        if (count < 0 || count > 255) {
            throw new IllegalArgumentException("count must be 0..255");
        }
        int mask = 0;
        for (char ch : axes.toCharArray()) {
            switch (ch) {
                case 'x': mask |= 0x01; break;
                case 'y': mask |= 0x02; break;
                case 'z': mask |= 0x04; break;
                default: throw new IllegalArgumentException("axes must be a subset of 'xyz'");
            }
        }
        int ths = (int) Math.round(Math.abs(thresholdDps) / (256 * sensitivityMdps() * 1e-3)) - 1;
        ths = Math.max(0, Math.min(127, ths));
        int prev = enterStandby();
        writeReg(REG_RT_CFG, mask | (latch ? 0x08 : 0));
        writeReg(REG_RT_THS, (clearOnBelow ? 0x80 : 0) | ths);
        writeReg(REG_RT_COUNT, count);
        restore(prev);
    }

    /**
     * Read {@code RT_SRC}; this clears latched events.
     *
     * @return the raw byte (bit 6 EA, per-axis event and polarity bits)
     * @throws IOException on bus error
     */
    public int readRateThreshold() throws IOException {
        return readReg(REG_RT_SRC);
    }

    /**
     * Configure the INT1/INT2 polarity and driver ({@code IPOL}, {@code PP_OD}).
     *
     * @param activeHigh true for active-high (default active-low)
     * @param openDrain true for open-drain (open-source when active-high)
     * @throws IOException on bus error
     */
    public void setInterruptPin(boolean activeHigh, boolean openDrain) throws IOException {
        modify(REG_CTRL_REG2, 0x03, (activeHigh ? 0x02 : 0) | (openDrain ? 0x01 : 0));
    }

    private static int[] sourceBits(int source) {
        switch (source) {
            case SOURCE_DATA_READY:     return new int[] {0x04, 0x08};
            case SOURCE_RATE_THRESHOLD: return new int[] {0x10, 0x20};
            case SOURCE_FIFO:           return new int[] {0x40, 0x80};
            default:
                throw new IllegalArgumentException("source must be a single SOURCE_* constant");
        }
    }

    /**
     * Enable one interrupt source and route it to INT1 or INT2.
     *
     * @param source one {@code SOURCE_*} constant
     * @param pin 1 for INT1, 2 for INT2
     * @throws IOException on bus error
     * @throws IllegalArgumentException if the source or pin is invalid
     */
    public void enableInterrupt(int source, int pin) throws IOException {
        if (pin != 1 && pin != 2) {
            throw new IllegalArgumentException("pin must be 1 or 2");
        }
        int[] b = sourceBits(source);
        modify(REG_CTRL_REG2, b[0] | b[1], b[0] | (pin == 1 ? b[1] : 0));
    }

    /**
     * Disable one interrupt source.
     *
     * @param source one {@code SOURCE_*} constant
     * @throws IOException on bus error
     * @throws IllegalArgumentException if the source is invalid
     */
    public void disableInterrupt(int source) throws IOException {
        modify(REG_CTRL_REG2, sourceBits(source)[0], 0);
    }

    /**
     * Read {@code INT_SRC_FLAG} and return the source bits. Data-ready clears
     * by reading the output registers; a latched rate threshold by
     * {@link #readRateThreshold()}.
     *
     * @return a mask of {@code SOURCE_*} constants
     * @throws IOException on bus error
     */
    public int pollInterrupt() throws IOException {
        return readReg(REG_INT_SRC_FLAG) & 0x07;
    }

    /**
     * Subscribe to the INT1 line (delivery via {@code connection.intPin()} when
     * wired, otherwise a 5 ms polling thread).
     *
     * @param callback receives the {@link #pollInterrupt()} mask
     * @throws IOException on bus error
     */
    public void onInterrupt(IntConsumer callback) throws IOException {
        onInterrupt(callback, 1);
    }

    /**
     * Subscribe to the INT1 or INT2 line. The edge follows the configured
     * polarity. Without an INT pin on the connection a 5 ms polling thread
     * takes over.
     *
     * @param callback receives the {@link #pollInterrupt()} mask
     * @param pin 1 for INT1, 2 for INT2 (the line wired as the connection's INT pin)
     * @throws IOException on bus error
     * @throws IllegalArgumentException if the pin is not 1 or 2
     */
    public void onInterrupt(IntConsumer callback, int pin) throws IOException {
        if (pin != 1 && pin != 2) {
            throw new IllegalArgumentException("pin must be 1 or 2");
        }
        offInterrupt();
        this.callback = callback;
        InputPin in = connection.intPin();
        if (in != null) {
            boolean activeHigh = (readReg(REG_CTRL_REG2) & 0x02) != 0;
            intPinUsed = in;
            in.onEdge(edgeHandler, activeHigh ? EdgeTrigger.RISING : EdgeTrigger.FALLING);
        } else {
            startPolling();
        }
    }

    /** Unsubscribe and stop delivery. */
    public void offInterrupt() {
        callback = null;
        if (intPinUsed != null) {
            intPinUsed.offEdge(edgeHandler);
            intPinUsed = null;
        }
        stopPolling();
    }

    private void startPolling() throws IOException {
        final int[] last = {pollInterrupt()};
        polling = true;
        pollThread = new Thread(() -> {
            while (polling) {
                try {
                    int status = pollInterrupt();
                    if (status != last[0]) {
                        last[0] = status;
                        IntConsumer cb = callback;
                        if (cb != null) {
                            cb.accept(status);
                        }
                    }
                    Thread.sleep(5);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (IOException e) {
                    // bus error; wait for the next tick rather than propagating
                }
            }
        }, "fxas21002c-poll");
        pollThread.setDaemon(true);
        pollThread.start();
    }

    private void stopPolling() {
        polling = false;
        if (pollThread != null) {
            pollThread.interrupt();
            pollThread = null;
        }
    }

    private void handleEdge() {
        try {
            int status = pollInterrupt();
            IntConsumer cb = callback;
            if (status != 0 && cb != null) {
                cb.accept(status);
            }
        } catch (IOException ignored) {
            // bus error; wait for the next edge rather than propagating
        }
    }
}
