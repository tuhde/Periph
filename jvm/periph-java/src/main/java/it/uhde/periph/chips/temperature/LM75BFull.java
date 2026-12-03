package it.uhde.periph.chips.temperature;

import it.uhde.periph.connection.EdgeHandler;
import it.uhde.periph.connection.EdgeTrigger;
import it.uhde.periph.connection.InputPin;
import it.uhde.periph.connection.Register;
import it.uhde.periph.connection.RegisterConnection;

import java.io.IOException;
import java.util.function.DoubleConsumer;

/**
 * LM75B full interface — extends {@link LM75BMinimal} with the raw count, the {@code Conf}
 * register, the {@code Tos}/{@code Thyst} thresholds, fault queue, OS polarity and mode,
 * shutdown/wake and the OS interrupt API.
 *
 * <p>The constructor reads {@code Conf} once into a shadow copy; every configuration change is a
 * read-modify-write on that shadow so unrelated bits are preserved.
 *
 * <p>{@link #onInterrupt(DoubleConsumer)} uses {@code connection.intPin()} if wired (edge direction
 * follows {@code OS_POL}), otherwise a 1&nbsp;s polling thread that reports the temperature while
 * {@link #pollInterrupt()} indicates an active OS state.
 */
public class LM75BFull extends LM75BMinimal {

    // Conf (0x01) bits.
    protected static final int CONF_SHUTDOWN       = 0x01;
    protected static final int CONF_OS_COMP_INT    = 0x02;
    protected static final int CONF_OS_POL         = 0x04;
    protected static final int CONF_OS_F_QUE_SHIFT = 3;
    protected static final int CONF_OS_F_QUE_MASK  = 0x18;
    protected static final int CONF_WRITABLE       = 0x1F; // bits 7:5 reserved, kept 0

    private static final double LIMIT_LSB_C = 0.5;
    private static final double LIMIT_MIN = -55.0;
    private static final double LIMIT_MAX = 125.0;
    private static final int[] FAULTS = {1, 2, 4, 6};

    private int conf;
    private boolean osActive;

    private final EdgeHandler edgeHandler = this::handleEdge;
    private volatile DoubleConsumer callback;
    private InputPin intPin;
    private volatile boolean polling;
    private Thread pollThread;

    /**
     * Construct the driver and read {@code Conf} once to initialise the shadow copy.
     *
     * @param connection configured I²C connection pointing at the device (0x48–0x4F)
     * @throws IOException on bus error
     */
    public LM75BFull(RegisterConnection connection) throws IOException {
        super(connection);
        readConfig();
    }

    /**
     * Read the raw signed temperature count.
     *
     * @return signed 11-bit count; temperature = count × 0.125&nbsp;°C
     * @throws IOException on bus error
     */
    public int readRaw() throws IOException {
        return readRawCount();
    }

    /**
     * Read the {@code Conf} register (reset value 0x00) and refresh the shadow copy.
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
     * Write the {@code Conf} register; the reserved bits 7:5 are forced to 0.
     *
     * @param value register value ({@code OS_F_QUE}, {@code OS_POL}, {@code OS_COMP_INT},
     *              {@code SHUTDOWN})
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
        return (counts & 0x1FF) << 7;
    }

    private double getLimit(int reg) throws IOException {
        return Register.toSigned(readWord(reg) >> 7, 9) * LIMIT_LSB_C;
    }

    /**
     * Set the overtemperature shutdown threshold {@code Tos} (reset 80&nbsp;°C).
     *
     * @param celsius threshold in °C, rounded to 0.5&nbsp;°C and clamped to −55…+125&nbsp;°C
     * @throws IOException on bus error
     */
    public void setTos(double celsius) throws IOException {
        writeWord(REG_TOS, encodeLimit(celsius));
    }

    /**
     * Read the overtemperature shutdown threshold {@code Tos}.
     *
     * @return threshold in °C
     * @throws IOException on bus error
     */
    public double getTos() throws IOException {
        return getLimit(REG_TOS);
    }

    /**
     * Set the hysteresis threshold {@code Thyst} (reset 75&nbsp;°C).
     *
     * @param celsius threshold in °C, rounded to 0.5&nbsp;°C and clamped to −55…+125&nbsp;°C
     * @throws IOException on bus error
     */
    public void setThyst(double celsius) throws IOException {
        writeWord(REG_THYST, encodeLimit(celsius));
    }

    /**
     * Read the hysteresis threshold {@code Thyst}.
     *
     * @return threshold in °C
     * @throws IOException on bus error
     */
    public double getThyst() throws IOException {
        return getLimit(REG_THYST);
    }

    /**
     * Set the number of consecutive faults that activate OS ({@code OS_F_QUE}).
     *
     * @param count 1, 2, 4 or 6 conversions (100&nbsp;ms each)
     * @throws IllegalArgumentException if count is not a supported value
     * @throws IOException on bus error
     */
    public void setFaultQueue(int count) throws IOException {
        for (int i = 0; i < FAULTS.length; i++) {
            if (FAULTS[i] == count) {
                updateConf(CONF_OS_F_QUE_MASK, i << CONF_OS_F_QUE_SHIFT);
                return;
            }
        }
        throw new IllegalArgumentException("count must be 1, 2, 4 or 6");
    }

    /**
     * Set the OS output polarity ({@code OS_POL}).
     *
     * @param activeHigh {@code true} for active high, {@code false} for active low (default)
     * @throws IOException on bus error
     */
    public void setOsPolarity(boolean activeHigh) throws IOException {
        updateConf(CONF_OS_POL, activeHigh ? CONF_OS_POL : 0);
    }

    /**
     * Select the OS output mode ({@code OS_COMP_INT}).
     *
     * @param interrupt {@code true} for interrupt mode, {@code false} for comparator mode (default)
     * @throws IOException on bus error
     */
    public void setOsMode(boolean interrupt) throws IOException {
        updateConf(CONF_OS_COMP_INT, interrupt ? CONF_OS_COMP_INT : 0);
    }

    /**
     * Enter shutdown mode ({@code SHUTDOWN} = 1); also resets an interrupt-mode OS output.
     *
     * @throws IOException on bus error
     */
    public void shutdown() throws IOException {
        updateConf(0, CONF_SHUTDOWN);
    }

    /**
     * Return to normal mode ({@code SHUTDOWN} = 0); the next result is ready after ≤ 100&nbsp;ms.
     *
     * @throws IOException on bus error
     */
    public void wake() throws IOException {
        updateConf(CONF_SHUTDOWN, 0);
    }

    /**
     * Report whether the device is in shutdown mode (reads {@code Conf} bit 0).
     *
     * @return {@code true} if {@code SHUTDOWN} is set
     * @throws IOException on bus error
     */
    public boolean isShutdown() throws IOException {
        return (readConfig() & CONF_SHUTDOWN) != 0;
    }

    /**
     * Read the temperature and update the driver's OS model.
     *
     * <p>Reads {@code Temp} (which also resets an interrupt-mode OS output), then {@code Tos} and
     * {@code Thyst}. The model becomes active when the temperature exceeds {@code Tos} and inactive
     * again when it falls to or below {@code Thyst}; the fault queue is not modelled.
     *
     * @return {@code true} while the modelled OS state is active
     * @throws IOException on bus error
     */
    public synchronized boolean pollInterrupt() throws IOException {
        double t = readTemperature();
        if (t > getTos()) {
            osActive = true;
        } else if (t <= getThyst()) {
            osActive = false;
        }
        return osActive;
    }

    /**
     * Subscribe to OS events using {@code connection.intPin()} (or a 1&nbsp;s polling thread if
     * none is wired).
     *
     * @param callback called with the temperature in °C
     */
    public void onInterrupt(DoubleConsumer callback) {
        onInterrupt(callback, connection.intPin());
    }

    /**
     * Subscribe to OS events, overriding which {@link InputPin} delivers edges. With a pin, the
     * callback runs on every active edge (falling for active low, rising for active high).
     *
     * @param callback called with the temperature in °C
     * @param intPin   OS pin to arm, or {@code null} to force the 1&nbsp;s polling fallback
     */
    public void onInterrupt(DoubleConsumer callback, InputPin intPin) {
        offInterrupt();
        this.callback = callback;
        if (intPin != null) {
            boolean activeHigh;
            synchronized (this) {
                activeHigh = (conf & CONF_OS_POL) != 0;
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
                    Thread.sleep(1000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }, "lm75b-poll");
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
