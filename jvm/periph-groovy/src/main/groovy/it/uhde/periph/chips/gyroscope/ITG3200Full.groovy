package it.uhde.periph.chips.gyroscope

import groovy.transform.CompileStatic

import it.uhde.periph.connection.EdgeHandler
import it.uhde.periph.connection.EdgeTrigger
import it.uhde.periph.connection.InputPin
import it.uhde.periph.connection.RegisterConnection

import java.io.IOException
import java.util.function.IntConsumer

/**
 * ITG3200 full interface — extends {@link ITG3200Minimal} with raw values, the temperature, sample
 * rate, low-pass filter, clock source, axis standby, sleep/reset, a software zero-rate zeroOffset and
 * the INT interrupt API.
 *
 * <p>{@link #onInterrupt(IntConsumer)} configures INT (push-pull, active high, latched, any-read
 * clear), enables the data-ready source and uses {@code connection.intPin()} on the rising edge if
 * wired, otherwise a polling thread (one sample period per poll).
 */
@CompileStatic
class ITG3200Full extends ITG3200Minimal {

    /** Interrupt source: new data available ({@code RAW_RDY}). */
    public static final int SOURCE_DATA_READY = 0x01;
    /** Interrupt source: PLL ready after a clock change ({@code ITG_RDY}). */
    public static final int SOURCE_PLL_READY = 0x04;

    private static final int PWR_RESET = 0x80;
    private static final int PWR_SLEEP = 0x40;
    private static final int PWR_STBY_MASK = 0x38;
    private static final int PWR_CLK_MASK = 0x07;
    private static final int INT_ENABLE_MASK = 0x05;
    private static final int INT_PIN_MASK = 0xF0;
    private static final int[] BANDWIDTHS = [256, 188, 98, 42, 20, 10, 5] as int[]

    private final EdgeHandler edgeHandler = { -> handleEdge() } as EdgeHandler
    private volatile IntConsumer callback;
    private InputPin intPin;
    private volatile boolean polling;
    private Thread pollThread;

    /**
     * Construct the driver and write the defaults (see {@link ITG3200Minimal}).
     *
     * @param connection configured I²C connection pointing at the device (0x68 or 0x69)
     * @throws IOException on bus error
     */
    public ITG3200Full(RegisterConnection connection) throws IOException {
        super(connection);
    }

    private double internalRate() {
        return dlpfCode == 0 ? 8000.0 : 1000.0;
    }

    private static double temperatureOf(int raw) {
        return 35.0 + (raw + 13200) / 280.0;
    }

    private void writePwr(int clear, int set) throws IOException {
        pwr = (pwr & ~clear & 0xFF) | set;
        writeReg(REG_PWR_MGM, pwr);
    }

    private synchronized void writeIntCfg(int clear, int set) throws IOException {
        intCfg = (intCfg & ~clear & 0xFF) | set;
        writeReg(REG_INT_CFG, intCfg);
    }

    /**
     * Read the raw rate counts.
     *
     * @return {@code {x, y, z}} signed 16-bit counts (14.375 LSB per °/s)
     * @throws IOException on bus error
     */
    public int[] readRaw() throws IOException {
        return readCounts(REG_GYRO_XOUT_H, 3);
    }

    /**
     * Read the die temperature (for compensation, not a calibrated thermometer).
     *
     * @return temperature in °C ({@code 35 + (raw + 13200) / 280})
     * @throws IOException on bus error
     */
    public double readTemperature() throws IOException {
        return temperatureOf(readCounts(REG_TEMP_OUT_H, 1)[0]);
    }

    /**
     * Read temperature and the three rates in one 8-byte burst.
     *
     * @return {@code {temperature °C, x, y, z}} with rates in °/s
     * @throws IOException on bus error
     */
    public double[] readAll() throws IOException {
        int[] c = readCounts(REG_TEMP_OUT_H, 4);
        return [temperatureOf(c[0]), c[1] / SENSITIVITY - zeroOffset[0],
                c[2] / SENSITIVITY - zeroOffset[1], c[3] / SENSITIVITY - zeroOffset[2]] as double[]
    }

    /**
     * Set the output sample rate via {@code SMPLRT_DIV}.
     *
     * @param hz rate in Hz (internal rate 8&nbsp;kHz at the 256&nbsp;Hz low-pass, 1&nbsp;kHz otherwise, divided by {@code SMPLRT_DIV + 1})
     * @throws IOException              on bus error
     * @throws IllegalArgumentException if the rate is unreachable
     */
    public void setSampleRate(double hz) throws IOException {
        if (!(hz > 0)) throw new IllegalArgumentException("hz must be positive");
        long d = Math.round(internalRate() / hz) - 1;
        if (d < 0 || d > 255) throw new IllegalArgumentException("sample rate not reachable");
        div = (int) d;
        writeReg(REG_SMPLRT_DIV, div);
    }

    /**
     * Return the configured output sample rate (no bus access).
     *
     * @return rate in Hz
     */
    public double getSampleRate() {
        return internalRate() / (div + 1);
    }

    /**
     * Set the low-pass bandwidth ({@code DLPF_CFG}), keeping the output rate; the divider is
     * recomputed and clamped to 0–255.
     *
     * @param bandwidthHz 256, 188, 98, 42, 20, 10 or 5
     * @throws IOException              on bus error
     * @throws IllegalArgumentException if the bandwidth is not supported
     */
    public void setDlpf(int bandwidthHz) throws IOException {
        int code = -1;
        for (int i = 0; i < BANDWIDTHS.length; i++) if (BANDWIDTHS[i] == bandwidthHz) code = i;
        if (code < 0) throw new IllegalArgumentException("bandwidthHz must be 256, 188, 98, 42, 20, 10 or 5");
        double rate = getSampleRate();
        dlpfCode = code;
        div = (int) Math.max(0, Math.min(255, Math.round(internalRate() / rate) - 1));
        writeReg(REG_DLPF_FS, FS_SEL + dlpfCode);
        writeReg(REG_SMPLRT_DIV, div);
    }

    /**
     * Select the clock source ({@code CLK_SEL}) and wait for the PLL.
     *
     * @param source 0 internal, 1/2/3 PLL on X/Y/Z gyro, 4 external 32.768&nbsp;kHz, 5 external 19.2&nbsp;MHz
     * @throws IOException              on bus error
     * @throws IllegalArgumentException if source is not 0–5
     */
    public void setClockSource(int source) throws IOException {
        if (source < 0 || source > 5) throw new IllegalArgumentException("source must be 0..5");
        writePwr(PWR_CLK_MASK, source);
        sleepMs(1);
    }

    /**
     * Put individual gyro axes into standby.
     *
     * @param x true to put the X gyro in standby
     * @param y true to put the Y gyro in standby
     * @param z true to put the Z gyro in standby
     * @throws IOException on bus error
     */
    public void setStandby(boolean x, boolean y, boolean z) throws IOException {
        writePwr(PWR_STBY_MASK, (x ? 0x20 : 0) | (y ? 0x10 : 0) | (z ? 0x08 : 0));
    }

    /**
     * Enter sleep mode ({@code SLEEP} = 1).
     *
     * @throws IOException on bus error
     */
    public void sleep() throws IOException {
        writePwr(0, PWR_SLEEP);
    }

    /**
     * Leave sleep mode ({@code SLEEP} = 0).
     *
     * @throws IOException on bus error
     */
    public void wake() throws IOException {
        writePwr(PWR_SLEEP, 0);
    }

    /**
     * Reset the device ({@code H_RESET}), wait 50&nbsp;ms and re-apply the defaults.
     *
     * @throws IOException on bus error
     */
    public void reset() throws IOException {
        writeReg(REG_PWR_MGM, PWR_RESET);
        sleepMs(50);
        applyDefaults();
    }

    /**
     * Average the rate at rest and store it as the zero-rate zeroOffset (replacing the old one).
     *
     * @param samples number of readings (at least 1)
     * @return the new zeroOffset {@code {x, y, z}} in °/s
     * @throws IOException              on bus error
     * @throws IllegalArgumentException if samples is below 1
     */
    public double[] calibrate(int samples) throws IOException {
        if (samples < 1) throw new IllegalArgumentException("samples must be >= 1");
        long period = Math.max(1, Math.round(1000.0 / getSampleRate()));
        double[] sum = new double[3];
        for (int i = 0; i < samples; i++) {
            int[] c = readCounts(REG_GYRO_XOUT_H, 3);
            for (int k = 0; k < 3; k++) sum[k] += c[k];
            sleepMs(period);
        }
        for (int k = 0; k < 3; k++) zeroOffset[k] = sum[k] / samples / SENSITIVITY;
        return zeroOffset.clone();
    }

    /**
     * Set the software zero-rate zeroOffset subtracted from every rate.
     *
     * @param x X zeroOffset in °/s
     * @param y Y zeroOffset in °/s
     * @param z Z zeroOffset in °/s
     */
    public void setOffset(double x, double y, double z) {
        zeroOffset[0] = x;
        zeroOffset[1] = y;
        zeroOffset[2] = z;
    }

    /**
     * Return the software zero-rate zeroOffset.
     *
     * @return {@code {x, y, z}} in °/s
     */
    public double[] getOffset() {
        return zeroOffset.clone();
    }

    /**
     * Read {@code WHO_AM_I}.
     *
     * @return register value (0x68 at {@code AD0} = 0; bits 6:1 hold the I²C address)
     * @throws IOException on bus error
     */
    public int whoAmI() throws IOException {
        return readReg(REG_WHO_AM_I);
    }

    /**
     * Configure the INT pin without changing the enabled sources.
     *
     * @param activeLow    true for an active-low level
     * @param openDrain    true for an open-drain output
     * @param latch        true to latch until cleared, false for a 50&nbsp;µs pulse
     * @param anyReadClear true to clear on any register read, false on {@code INT_STATUS} only
     * @throws IOException on bus error
     */
    public void configureInterrupt(boolean activeLow, boolean openDrain, boolean latch, boolean anyReadClear)
            throws IOException {
        writeIntCfg(INT_PIN_MASK, (activeLow ? 0x80 : 0) | (openDrain ? 0x40 : 0) | (latch ? 0x20 : 0)
                | (anyReadClear ? 0x10 : 0));
    }

    /**
     * Enable an interrupt source.
     *
     * @param source {@link #SOURCE_DATA_READY} or {@link #SOURCE_PLL_READY}
     * @throws IOException              on bus error
     * @throws IllegalArgumentException if source is not a single {@code SOURCE_*} constant
     */
    public void enableInterrupt(int source) throws IOException {
        checkSource(source);
        writeIntCfg(0, source);
    }

    /**
     * Disable an interrupt source.
     *
     * @param source {@link #SOURCE_DATA_READY} or {@link #SOURCE_PLL_READY}
     * @throws IOException              on bus error
     * @throws IllegalArgumentException if source is not a single {@code SOURCE_*} constant
     */
    public void disableInterrupt(int source) throws IOException {
        checkSource(source);
        writeIntCfg(source, 0);
    }

    private static void checkSource(int source) {
        if (source != SOURCE_DATA_READY && source != SOURCE_PLL_READY) {
            throw new IllegalArgumentException("source must be SOURCE_DATA_READY or SOURCE_PLL_READY");
        }
    }

    /**
     * Read {@code INT_STATUS} (this clears it).
     *
     * @return a mask of {@code SOURCE_*} constants
     * @throws IOException on bus error
     */
    public int pollInterrupt() throws IOException {
        return readReg(REG_INT_STATUS) & INT_ENABLE_MASK;
    }

    /**
     * Subscribe to data-ready events using {@code connection.intPin()} (or polling if none).
     *
     * @param callback called with the {@link #pollInterrupt()} mask
     * @throws IOException on bus error
     */
    public void onInterrupt(IntConsumer callback) throws IOException {
        onInterrupt(callback, connection.intPin());
    }

    /**
     * Subscribe to data-ready events, overriding which {@link InputPin} delivers edges.
     *
     * @param callback called with the {@link #pollInterrupt()} mask
     * @param intPin   INT pin to arm on the rising edge, or {@code null} to force the polling fallback
     * @throws IOException on bus error
     */
    public void onInterrupt(IntConsumer callback, InputPin intPin) throws IOException {
        offInterrupt();
        this.callback = callback;
        configureInterrupt(false, false, true, true);
        enableInterrupt(SOURCE_DATA_READY);
        if (intPin != null) {
            this.intPin = intPin;
            intPin.onEdge(edgeHandler, EdgeTrigger.RISING);
        } else {
            startPolling();
        }
    }

    /** Unsubscribe and stop delivery; the interrupt sources stay as configured. */
    public void offInterrupt() {
        callback = null;
        if (intPin != null) {
            intPin.offEdge(edgeHandler);
            intPin = null;
        }
        stopPolling();
    }

    private void startPolling() {
        polling = true;
        pollThread = new Thread(() -> {
            while (polling) {
                try {
                    int status = pollInterrupt();
                    IntConsumer cb = callback;
                    if (status != 0 && cb != null) cb.accept(status);
                } catch (IOException ignored) {
                    // bus error; retry on the next tick
                }
                try {
                    Thread.sleep(Math.max(1, Math.round(1000.0 / getSampleRate())));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }, "itg3200-poll");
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
            if (status != 0 && cb != null) cb.accept(status);
        } catch (IOException ignored) {
            // bus error; wait for the next edge rather than propagating
        }
    }
}
