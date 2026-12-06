package it.uhde.periph.chips.temperature;

import it.uhde.periph.connection.EdgeHandler;
import it.uhde.periph.connection.EdgeTrigger;
import it.uhde.periph.connection.InputPin;
import it.uhde.periph.connection.Register;
import it.uhde.periph.connection.RegisterConnection;

import java.io.IOException;
import java.util.function.DoubleConsumer;

/**
 * STDS75 full interface — extends {@link STDS75Minimal} with the raw value, the {@code CONF}
 * register, the resolution, the {@code TOS}/{@code THYS} limits, fault tolerance, polarity,
 * thermostat mode, shutdown/wake and the OS/INT interrupt API.
 *
 * <p>The constructor reads {@code CONF} once into a shadow copy; every configuration change is a
 * read-modify-write on that shadow so unrelated bits are preserved.
 *
 * <p>{@link #onInterrupt(DoubleConsumer)} uses {@code connection.intPin()} if wired (edge direction
 * follows {@code POL}), otherwise a polling thread (one conversion time per poll) that reports the temperature while
 * {@link #pollInterrupt()} indicates an active alert state.
 */
public class STDS75Full extends STDS75Minimal {

    // CONF (0x01) bits.
    protected static final int CONF_SHUTDOWN       = 0x01;
    protected static final int CONF_M    = 0x02;
    protected static final int CONF_POL         = 0x04;
    protected static final int CONF_FT_SHIFT = 3;
    protected static final int CONF_FT_MASK  = 0x18;
    protected static final int CONF_RC_SHIFT = 5;
    protected static final int CONF_RC_MASK  = 0x60;
    protected static final int CONF_WRITABLE       = 0x7F; // bit 7 reserved, kept 0

    private static final double LIMIT_LSB_C = 0.0625;
    private static final double LIMIT_MIN = -55.0;
    private static final double LIMIT_MAX = 125.0;
    private static final int[] FAULTS = {1, 2, 4, 6};
    private static final double[] CONVERSION_TIMES_S = {0.15, 0.3, 0.6, 1.2};

    private int conf;
    private boolean alertActive;

    private final EdgeHandler edgeHandler = this::handleEdge;
    private volatile DoubleConsumer callback;
    private InputPin intPin;
    private volatile boolean polling;
    private Thread pollThread;

    /**
     * Construct the driver and read {@code CONF} once to initialise the shadow copy.
     *
     * @param connection configured I²C connection pointing at the device (0x48–0x4F)
     * @throws IOException on bus error
     */
    public STDS75Full(RegisterConnection connection) throws IOException {
        super(connection);
        readConfig();
    }

    /**
     * Read the raw signed temperature count.
     *
     * @return signed 16-bit register value; temperature = raw / 256&nbsp;°C
     * @throws IOException on bus error
     */
    public int readRaw() throws IOException {
        return readRawCount();
    }

    /**
     * Read the {@code CONF} register (reset value 0x00) and refresh the shadow copy.
     *
     * @return register value
     * @throws IOException on bus error
     */
    public synchronized int readConfig() throws IOException {
        int value = connection.read(REG_CONF, 1)[0] & 0xFF;
        conf = value & CONF_WRITABLE;
        return value;
    }

    /**
     * Write the {@code CONF} register; the reserved bit 7 is forced to 0.
     *
     * @param value register value ({@code RC}, {@code FT}, {@code POL}, {@code M},
     *              {@code SD})
     * @throws IOException on bus error
     */
    public synchronized void writeConfig(int value) throws IOException {
        int v = value & CONF_WRITABLE;
        connection.write(REG_CONF, new byte[]{(byte) v});
        conf = v;
    }

    private synchronized void updateConf(int clear, int set) throws IOException {
        writeConfig((conf & ~clear) | set);
    }

    private static int encodeLimit(double celsius) {
        double c = Math.max(LIMIT_MIN, Math.min(LIMIT_MAX, celsius));
        double steps = c / LIMIT_LSB_C;
        int counts = steps >= 0 ? (int) (steps + 0.5) : -(int) (-steps + 0.5);
        return (counts & 0xFFF) << 4;
    }

    private double getLimit(int reg) throws IOException {
        return Register.toSigned(readWord(reg) >> 4, 12) * LIMIT_LSB_C;
    }

    /**
     * Set the over-temperature limit {@code TOS} (reset 80&nbsp;°C).
     *
     * @param celsius limit in °C, rounded to 0.0625&nbsp;°C and clamped to −55…+125&nbsp;°C
     * @throws IOException on bus error
     */
    public void setTos(double celsius) throws IOException {
        writeWord(REG_TOS, encodeLimit(celsius));
    }

    /**
     * Read the over-temperature limit {@code TOS}.
     *
     * @return limit in °C
     * @throws IOException on bus error
     */
    public double getTos() throws IOException {
        return getLimit(REG_TOS);
    }

    /**
     * Set the hysteresis limit {@code THYS} (reset 75&nbsp;°C).
     *
     * @param celsius limit in °C, rounded to 0.0625&nbsp;°C and clamped to −55…+125&nbsp;°C
     * @throws IOException on bus error
     */
    public void setThys(double celsius) throws IOException {
        writeWord(REG_THYS, encodeLimit(celsius));
    }

    /**
     * Read the hysteresis limit {@code THYS}.
     *
     * @return limit in °C
     * @throws IOException on bus error
     */
    public double getThys() throws IOException {
        return getLimit(REG_THYS);
    }

    /**
     * Set the temperature resolution ({@code RC1:RC0}). The conversion time follows the setting;
     * see {@link #conversionTime()}.
     *
     * @param bits 9, 10, 11 or 12 (LSB 0.5 / 0.25 / 0.125 / 0.0625&nbsp;°C)
     * @throws IllegalArgumentException if bits is not 9–12
     * @throws IOException on bus error
     */
    public void setResolution(int bits) throws IOException {
        if (bits < 9 || bits > 12) {
            throw new IllegalArgumentException("bits must be 9..12");
        }
        updateConf(CONF_RC_MASK, (bits - 9) << CONF_RC_SHIFT);
    }

    /**
     * Read the configured resolution (reads {@code CONF}).
     *
     * @return resolution in bits (9–12)
     * @throws IOException on bus error
     */
    public int getResolution() throws IOException {
        return 9 + ((readConfig() & CONF_RC_MASK) >> CONF_RC_SHIFT);
    }

    /**
     * Conversion time for the configured resolution (datasheet maximum), from the {@code CONF}
     * shadow; no bus access.
     *
     * @return 0.15 / 0.3 / 0.6 / 1.2 s for 9 / 10 / 11 / 12 bit
     */
    public synchronized double conversionTime() {
        return CONVERSION_TIMES_S[(conf & CONF_RC_MASK) >> CONF_RC_SHIFT];
    }

    /**
     * Set the number of consecutive faults that activate OS/INT ({@code FT1:FT0}).
     *
     * @param count 1, 2, 4 or 6 conversions
     * @throws IllegalArgumentException if count is not a supported value
     * @throws IOException on bus error
     */
    public void setFaultTolerance(int count) throws IOException {
        for (int i = 0; i < FAULTS.length; i++) {
            if (FAULTS[i] == count) {
                updateConf(CONF_FT_MASK, i << CONF_FT_SHIFT);
                return;
            }
        }
        throw new IllegalArgumentException("count must be 1, 2, 4 or 6");
    }

    /**
     * Set the OS/INT output polarity ({@code POL}).
     *
     * @param activeHigh {@code true} for active high, {@code false} for active low (default)
     * @throws IOException on bus error
     */
    public void setPolarity(boolean activeHigh) throws IOException {
        updateConf(CONF_POL, activeHigh ? CONF_POL : 0);
    }

    /**
     * Select the thermostat mode ({@code M}).
     *
     * @param interrupt {@code true} for interrupt mode, {@code false} for comparator mode (default)
     * @throws IOException on bus error
     */
    public void setThermostatMode(boolean interrupt) throws IOException {
        updateConf(CONF_M, interrupt ? CONF_M : 0);
    }

    /**
     * Enter shutdown mode ({@code SD} = 1); also clears an interrupt-mode alert.
     *
     * @throws IOException on bus error
     */
    public void shutdown() throws IOException {
        updateConf(0, CONF_SHUTDOWN);
    }

    /**
     * Return to continuous conversion ({@code SD} = 0); the first result is available after one
     * conversion time.
     *
     * @throws IOException on bus error
     */
    public void wake() throws IOException {
        updateConf(CONF_SHUTDOWN, 0);
    }

    /**
     * Report whether the device is in shutdown mode (reads {@code CONF} bit 0).
     *
     * @return {@code true} if {@code SD} is set
     * @throws IOException on bus error
     */
    public boolean isShutdown() throws IOException {
        return (readConfig() & CONF_SHUTDOWN) != 0;
    }

    /**
     * Read the temperature and update the driver's alert model.
     *
     * <p>Reads {@code TEMP} (which also clears an interrupt-mode alert), then {@code TOS} and
     * {@code THYS}. The model becomes active when the temperature exceeds {@code TOS} and inactive
     * again when it falls to or below {@code THYS}; the fault tolerance is not modelled.
     *
     * @return {@code true} while the modelled alert state is active
     * @throws IOException on bus error
     */
    public synchronized boolean pollInterrupt() throws IOException {
        double t = readTemperature();
        if (t > getTos()) {
            alertActive = true;
        } else if (t <= getThys()) {
            alertActive = false;
        }
        return alertActive;
    }

    /**
     * Subscribe to OS/INT events using {@code connection.intPin()} (or a polling thread, one
     * conversion time per poll, if none is wired).
     *
     * @param callback called with the temperature in °C
     */
    public void onInterrupt(DoubleConsumer callback) {
        onInterrupt(callback, connection.intPin());
    }

    /**
     * Subscribe to OS/INT events, overriding which {@link InputPin} delivers edges. With a pin, the
     * callback runs on every active edge (falling for active low, rising for active high).
     *
     * @param callback called with the temperature in °C
     * @param intPin   OS/INT pin to arm, or {@code null} to force the polling fallback
     */
    public void onInterrupt(DoubleConsumer callback, InputPin intPin) {
        offInterrupt();
        this.callback = callback;
        if (intPin != null) {
            boolean activeHigh;
            synchronized (this) {
                activeHigh = (conf & CONF_POL) != 0;
            }
            this.intPin = intPin;
            intPin.onEdge(edgeHandler, activeHigh ? EdgeTrigger.RISING : EdgeTrigger.FALLING);
        } else {
            startPolling();
        }
    }

    /** Unsubscribe and stop delivery. */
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
                    boolean active = pollInterrupt();
                    DoubleConsumer cb = callback;
                    if (active && cb != null) cb.accept(readTemperature());
                } catch (IOException ignored) {
                    // bus error; retry on the next tick
                }
                try {
                    Thread.sleep((long) (conversionTime() * 1000));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }, "stds75-poll");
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
            double t = readTemperature();
            DoubleConsumer cb = callback;
            if (cb != null) cb.accept(t);
        } catch (IOException ignored) {
            // bus error; wait for the next edge rather than propagating
        }
    }
}
