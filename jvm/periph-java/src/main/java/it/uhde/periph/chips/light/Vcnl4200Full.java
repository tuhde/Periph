package it.uhde.periph.chips.light;

import it.uhde.periph.connection.EdgeHandler;
import it.uhde.periph.connection.EdgeTrigger;
import it.uhde.periph.connection.InputPin;
import it.uhde.periph.connection.RegisterConnection;

import java.io.IOException;
import java.util.function.IntConsumer;

/**
 * Full interface shared by {@link Vcnl4200Full} and {@link Vcnl4040Full}, which differ only in
 * the parameters {@link #chip()} returns and in a few chip-only settings.
 */
abstract class Vcnl4x00Full extends Vcnl4200Minimal {

    private static final int ALS_IT_MASK = 0x00C0;
    private static final int ALS_PERS_MASK = 0x000C;
    private static final int ALS_INT_EN = 0x0002;
    private static final int ALS_SD = 0x0001;
    private static final int PS_DUTY_MASK = 0x00C0;
    private static final int PS_PERS_MASK = 0x0030;
    private static final int PS_IT_MASK = 0x000E;
    private static final int PS_SD = 0x0001;
    private static final int PS_HD = 0x0800;
    private static final int PS_INT_CLOSE = 0x0100;
    private static final int PS_INT_AWAY = 0x0200;
    private static final int PS_MPS_MASK = 0x0060;
    private static final int PS_SMART_PERS = 0x0010;
    private static final int PS_AF = 0x0008;
    private static final int PS_TRIG = 0x0004;
    static final int PS_SC_EN = 0x0001;
    private static final int LED_I_MASK = 0x0700;
    private static final long POLL_PERIOD_MS = 100;
    private static final int SOURCES_ALS = SOURCE_ALS_HIGH | SOURCE_ALS_LOW;
    private static final int SOURCES_PS = SOURCE_PS_AWAY | SOURCE_PS_CLOSE;

    private static final int[] ALS_PERS = {1, 2, 4, 8};
    private static final int[] PS_MPS = {1, 2, 4, 8};
    private static final int[] LED_MA = {50, 75, 100, 120, 140, 160, 180, 200};

    private boolean logicOutput;
    private volatile IntConsumer callback;
    private InputPin intPinUsed;
    private Thread pollThread;
    private volatile boolean polling;

    /** Fixed edge handler so offEdge() can remove the exact instance that was registered. */
    private final EdgeHandler edgeHandler = this::handleInterrupt;

    /**
     * Construct the driver and run the initialization sequence (see {@link Vcnl4200Minimal}).
     *
     * @param connection I²C register connection bound to the device (0x51)
     * @throws IOException on bus error or an unexpected ID
     */
    Vcnl4x00Full(RegisterConnection connection) throws IOException {
        super(connection);
    }

    private static int code(int[] table, int value, String message) {
        for (int i = 0; i < table.length; i++) {
            if (table[i] == value) return i;
        }
        throw new IllegalArgumentException(message);
    }

    protected void update(int cmd, int mask, int value) throws IOException {
        int word = readWord(cmd);
        writeWord(cmd, (word & ~mask & 0xFFFF) | (value & mask));
    }

    protected void setBit(int cmd, int bit, boolean on) throws IOException {
        update(cmd, bit, on ? bit : 0);
    }

    /**
     * Read the raw ALS output.
     *
     * @return ALS_DATA counts (0–65535)
     * @throws IOException on bus error
     */
    public int readAls() throws IOException {
        return readWord(REG_ALS_DATA);
    }

    /**
     * Read the raw white-channel output.
     *
     * @return WHITE_DATA counts (0–65535)
     * @throws IOException on bus error
     */
    public int readWhite() throws IOException {
        return readWord(REG_WHITE_DATA);
    }

    /**
     * Set the ALS integration time (ALS_IT): 50 ms = 0.024 lx/count … 400 ms = 0.003 lx/count.
     *
     * @param milliseconds 50, 100, 200 or 400
     * @throws IllegalArgumentException for an invalid time
     * @throws IOException on bus error
     */
    public void setAlsIntegrationTime(int milliseconds) throws IOException {
        int c = code(chip().alsItMs, milliseconds, chip().alsItMessage);
        update(REG_ALS_CONF, ALS_IT_MASK, c << 6);
        alsItMs = milliseconds;
    }

    /**
     * Read the ALS integration time.
     *
     * @return 50, 100, 200 or 400 ms
     * @throws IOException on bus error
     */
    public int getAlsIntegrationTime() throws IOException {
        alsItMs = chip().alsItMs[(readWord(REG_ALS_CONF) & ALS_IT_MASK) >> 6];
        return alsItMs;
    }

    /**
     * Set how many consecutive out-of-window ALS results raise the interrupt (ALS_PERS).
     *
     * @param count 1, 2, 4 or 8
     * @throws IllegalArgumentException for an invalid count
     * @throws IOException on bus error
     */
    public void setAlsPersistence(int count) throws IOException {
        update(REG_ALS_CONF, ALS_PERS_MASK, code(ALS_PERS, count, "count must be 1, 2, 4 or 8") << 2);
    }

    /**
     * Power on the ALS (ALS_SD = 0).
     *
     * @throws IOException on bus error
     */
    public void alsEnable() throws IOException {
        setBit(REG_ALS_CONF, ALS_SD, false);
    }

    /**
     * Shut down the ALS (ALS_SD = 1).
     *
     * @throws IOException on bus error
     */
    public void alsDisable() throws IOException {
        setBit(REG_ALS_CONF, ALS_SD, true);
    }

    /**
     * Set the ALS interrupt window in counts (counts = lux / sensitivity).
     *
     * @param low  ALS_THDL, 0–65535
     * @param high ALS_THDH, 0–65535
     * @throws IllegalArgumentException if a threshold is out of range
     * @throws IOException on bus error
     */
    public void setAlsThresholds(int low, int high) throws IOException {
        checkRange(low, 0xFFFF, "thresholds must be 0-65535");
        checkRange(high, 0xFFFF, "thresholds must be 0-65535");
        writeWord(REG_ALS_THDL, low);
        writeWord(REG_ALS_THDH, high);
    }

    /**
     * Read the ALS interrupt window.
     *
     * @return {@code {low, high}} counts
     * @throws IOException on bus error
     */
    public int[] getAlsThresholds() throws IOException {
        return new int[]{readWord(REG_ALS_THDL), readWord(REG_ALS_THDH)};
    }

    /**
     * Power on the PS (PS_SD = 0).
     *
     * @throws IOException on bus error
     */
    public void psEnable() throws IOException {
        setBit(REG_PS_CONF12, PS_SD, false);
    }

    /**
     * Shut down the PS (PS_SD = 1).
     *
     * @throws IOException on bus error
     */
    public void psDisable() throws IOException {
        setBit(REG_PS_CONF12, PS_SD, true);
    }

    /**
     * Select a 12- or 16-bit PS output (PS_HD); set it before the PS thresholds.
     *
     * @param bits 12 or 16
     * @throws IllegalArgumentException for another width
     * @throws IOException on bus error
     */
    public void setPsResolution(int bits) throws IOException {
        if (bits != 12 && bits != 16) throw new IllegalArgumentException("bits must be 12 or 16");
        setBit(REG_PS_CONF12, PS_HD, bits == 16);
        psBits = bits;
    }

    /**
     * Set the IRED on/off duty ratio to 1/ratio (PS_DUTY).
     *
     * @param ratio 160, 320, 640 or 1280
     * @throws IllegalArgumentException for an invalid ratio
     * @throws IOException on bus error
     */
    public void setPsDuty(int ratio) throws IOException {
        update(REG_PS_CONF12, PS_DUTY_MASK, code(chip().psDuty, ratio, chip().psDutyMessage) << 6);
    }

    /**
     * Set the PS integration time in units of T (PS_IT).
     *
     * @param t 1, 1.5, 2, 4, 8 or 9
     * @throws IllegalArgumentException for an invalid time
     * @throws IOException on bus error
     */
    public void setPsIntegrationTime(double t) throws IOException {
        double[] table = chip().psIt;
        for (int i = 0; i < table.length; i++) {
            if (table[i] == t) {
                update(REG_PS_CONF12, PS_IT_MASK, i << 1);
                return;
            }
        }
        throw new IllegalArgumentException(chip().psItMessage);
    }

    /**
     * Set how many consecutive PS hits raise the interrupt (PS_PERS).
     *
     * @param count 1–4
     * @throws IllegalArgumentException for an invalid count
     * @throws IOException on bus error
     */
    public void setPsPersistence(int count) throws IOException {
        if (count < 1 || count > 4) throw new IllegalArgumentException("count must be 1-4");
        update(REG_PS_CONF12, PS_PERS_MASK, (count - 1) << 4);
    }

    /**
     * Set the IRED pulses per PS measurement (PS_MPS).
     *
     * @param count 1, 2, 4 or 8
     * @throws IllegalArgumentException for an invalid count
     * @throws IOException on bus error
     */
    public void setPsMultiPulse(int count) throws IOException {
        update(REG_PS_CONF3_MS, PS_MPS_MASK, code(PS_MPS, count, "count must be 1, 2, 4 or 8") << 5);
    }

    /**
     * Set the IRED pulse current (LED_I).
     *
     * @param milliamperes 50, 75, 100, 120, 140, 160, 180 or 200
     * @throws IllegalArgumentException for an invalid current
     * @throws IOException on bus error
     */
    public void setLedCurrent(int milliamperes) throws IOException {
        update(REG_PS_CONF3_MS, LED_I_MASK,
                code(LED_MA, milliamperes, "milliamperes must be 50, 75, 100, 120, 140, 160, 180 or 200") << 8);
    }

    /**
     * Set the PS interrupt window in counts.
     *
     * @param low  PS_THDL (away), 0–65535 (0–4095 at 12 bit)
     * @param high PS_THDH (close), 0–65535 (0–4095 at 12 bit)
     * @throws IllegalArgumentException if a threshold exceeds the current PS resolution
     * @throws IOException on bus error
     */
    public void setPsThresholds(int low, int high) throws IOException {
        int limit = (1 << psBits) - 1;
        checkRange(low, limit, "thresholds must be 0-" + limit);
        checkRange(high, limit, "thresholds must be 0-" + limit);
        writeWord(REG_PS_THDL, low);
        writeWord(REG_PS_THDH, high);
    }

    /**
     * Read the PS interrupt window.
     *
     * @return {@code {low, high}} counts
     * @throws IOException on bus error
     */
    public int[] getPsThresholds() throws IOException {
        return new int[]{readWord(REG_PS_THDL), readWord(REG_PS_THDH)};
    }

    /**
     * Set the PS cancellation level subtracted from every result (PS_CANC); calibrate it with
     * no target in front of the sensor.
     *
     * @param level 0–65535 counts
     * @throws IllegalArgumentException if out of range
     * @throws IOException on bus error
     */
    public void setPsCancellation(int level) throws IOException {
        checkRange(level, 0xFFFF, "level must be 0-65535");
        writeWord(REG_PS_CANC, level);
    }

    /**
     * Enable or disable smart persistence (PS_SMART_PERS).
     *
     * @param on true enables it
     * @throws IOException on bus error
     */
    public void setPsSmartPersistence(boolean on) throws IOException {
        setBit(REG_PS_CONF3_MS, PS_SMART_PERS, on);
    }

    /**
     * Enable or disable active-force mode (PS_AF); the PS then measures only on {@link #triggerPs()}.
     *
     * @param on true enables it
     * @throws IOException on bus error
     */
    public void setPsActiveForce(boolean on) throws IOException {
        setBit(REG_PS_CONF3_MS, PS_AF, on);
    }

    /**
     * Trigger one PS measurement in active-force mode: writes PS_TRIG (self-clearing), waits
     * 30 ms and reads PS_DATA.
     *
     * @return PS_DATA counts
     * @throws IOException on bus error
     */
    public int triggerPs() throws IOException {
        setBit(REG_PS_CONF3_MS, PS_TRIG, true);
        sleepMs(chip().triggerWaitMs);
        return readWord(REG_PS_DATA);
    }

    /**
     * Switch INT between interrupt and proximity logic output (PS_MS). In logic-output mode INT
     * is low while a target is close and high once it is away; it cannot signal ALS interrupts.
     *
     * @param on true selects the logic-output mode
     * @throws IOException on bus error
     */
    public void setPsLogicOutput(boolean on) throws IOException {
        setBit(REG_PS_CONF3_MS, chip().psMs, on);
        logicOutput = on;
    }

    /**
     * Read the ID register.
     *
     * @return ID word (0x1058; bits 11:8 hold the version code)
     * @throws IOException on bus error
     */
    public int deviceId() throws IOException {
        return readWord(chip().regId);
    }

    /**
     * Read and clear the interrupt flags.
     *
     * @return INT_FLAG high byte ({@code SOURCE_*} and {@code FLAG_*} bits)
     * @throws IOException on bus error
     */
    public int status() throws IOException {
        return readWord(chip().regIntFlag) >> 8;
    }

    private static void checkRange(int value, int max, String message) {
        if (value < 0 || value > max) throw new IllegalArgumentException(message);
    }

    private void setSources(int source, boolean on) throws IOException {
        if (source == 0 || (source & ~(SOURCES_ALS | SOURCES_PS)) != 0) {
            throw new IllegalArgumentException("source must be an OR of SOURCE_* constants");
        }
        if (on && (source & SOURCES_ALS) != 0 && logicOutput) {
            throw new IllegalStateException("ALS interrupts are unavailable in logic-output mode");
        }
        if ((source & SOURCES_ALS) != 0) setBit(REG_ALS_CONF, ALS_INT_EN, on);
        int bits = 0;
        if ((source & SOURCE_PS_CLOSE) != 0) bits |= PS_INT_CLOSE;
        if ((source & SOURCE_PS_AWAY) != 0) bits |= PS_INT_AWAY;
        if (bits != 0) update(REG_PS_CONF12, bits, on ? bits : 0);
    }

    /**
     * Enable interrupt sources; either ALS source sets ALS_INT_EN (both), the PS sources set
     * the PS_INT close/away bits.
     *
     * @param source OR of {@code SOURCE_*} constants
     * @throws IllegalArgumentException on unknown bits
     * @throws IllegalStateException for ALS sources in logic-output mode
     * @throws IOException on bus error
     */
    public void enableInterrupt(int source) throws IOException {
        setSources(source, true);
    }

    /**
     * Disable interrupt sources; either ALS source clears ALS_INT_EN (both).
     *
     * @param source OR of {@code SOURCE_*} constants
     * @throws IllegalArgumentException on unknown bits
     * @throws IOException on bus error
     */
    public void disableInterrupt(int source) throws IOException {
        setSources(source, false);
    }

    /**
     * Read and clear INT_FLAG.
     *
     * @return pending {@code SOURCE_*} / {@code FLAG_*} bits (0 if none)
     * @throws IOException on bus error
     */
    public int pollInterrupt() throws IOException {
        return status();
    }

    /**
     * Subscribe to INT using {@code connection.intPin()} (see {@link #onInterrupt(IntConsumer, InputPin)}).
     *
     * @param callback called with the INT_FLAG byte
     */
    public void onInterrupt(IntConsumer callback) {
        onInterrupt(callback, null);
    }

    /**
     * Subscribe to INT assertions (falling edge). {@code callback(flags)} receives the INT_FLAG
     * byte as returned by {@link #pollInterrupt()}, which also clears it. With a pin the
     * handler runs on the edge; without one a polling thread runs it every 100 ms.
     *
     * @param callback called with the INT_FLAG byte
     * @param intPin   overrides {@code connection.intPin()}, or {@code null}
     */
    public synchronized void onInterrupt(IntConsumer callback, InputPin intPin) {
        this.callback = callback;
        startDelivery(intPin != null ? intPin : connection.intPin());
    }

    private void startDelivery(InputPin pin) {
        stopDelivery();
        intPinUsed = pin;
        if (pin != null) {
            pin.onEdge(edgeHandler, EdgeTrigger.FALLING);
        } else {
            polling = true;
            pollThread = new Thread(() -> {
                while (polling) {
                    handleInterrupt();
                    try {
                        Thread.sleep(POLL_PERIOD_MS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }, "vcnl4200-poll");
            pollThread.setDaemon(true);
            pollThread.start();
        }
    }

    private void stopDelivery() {
        if (intPinUsed != null) {
            intPinUsed.offEdge(edgeHandler);
            intPinUsed = null;
        }
        polling = false;
        if (pollThread != null) {
            pollThread.interrupt();
            pollThread = null;
        }
    }

    /** Unsubscribe and stop delivery. */
    public synchronized void offInterrupt() {
        stopDelivery();
        callback = null;
    }

    private void handleInterrupt() {
        try {
            int flags = pollInterrupt();
            IntConsumer cb = callback;
            if (flags != 0 && cb != null) cb.accept(flags);
        } catch (IOException ignored) {
            // bus error; wait for the next edge or tick rather than propagating
        }
    }
}

/**
 * VCNL4200 full interface — extends {@link Vcnl4200Minimal} with the raw ALS and white
 * channels, ALS and PS configuration, thresholds, cancellation, active-force and
 * logic-output modes, power control, status and interrupt delivery.
 *
 * <p>Fields that share a word (0x00, 0x03, 0x04) are changed by read-modify-write; the
 * reserved high byte of 0x00 stays at 0x01.
 */
public class Vcnl4200Full extends Vcnl4x00Full {

    private static final int ALS_INT_SWITCH = 0x0020;
    private static final int PS_SC_ADV = 0x0002;
    private static final int PS_SP = 0x1000;
    private static final int PS_SPO = 0x0800;

    /**
     * Construct the driver and run the initialization sequence (see {@link Vcnl4200Minimal}).
     *
     * @param connection I²C register connection bound to the device (0x51)
     * @throws IOException on bus error or an unexpected ID
     */
    public Vcnl4200Full(RegisterConnection connection) throws IOException {
        super(connection);
    }

    /**
     * Select the channel that drives the ALS interrupt (ALS_INT_SWITCH).
     *
     * @param white true compares the white channel with the ALS thresholds, false the ALS channel
     * @throws IOException on bus error
     */
    public void setAlsInterruptChannel(boolean white) throws IOException {
        setBit(REG_ALS_CONF, ALS_INT_SWITCH, white);
    }


    /**
     * Configure sunlight cancellation and protection in one write.
     *
     * @param cancel         PS_SC_EN, enable sunlight cancellation
     * @param doubleImmunity PS_SC_ADV, 2 × typical sunlight immunity
     * @param capability1_5x PS_SP, 1.5 × typical sunlight capability
     * @param outputFF       PS_SPO, PS output 0xFF (instead of 0x00) in sunlight protection
     * @throws IOException on bus error
     */
    public void setPsSunlight(boolean cancel, boolean doubleImmunity, boolean capability1_5x,
                              boolean outputFF) throws IOException {
        int bits = (cancel ? PS_SC_EN : 0) | (doubleImmunity ? PS_SC_ADV : 0)
                | (capability1_5x ? PS_SP : 0) | (outputFF ? PS_SPO : 0);
        update(REG_PS_CONF3_MS, PS_SC_EN | PS_SC_ADV | PS_SP | PS_SPO, bits);
    }


    /**
     * Enable or disable sunlight cancellation only (PS_SC_EN); clears PS_SC_ADV, PS_SP and PS_SPO.
     *
     * @param cancel true enables it
     * @throws IOException on bus error
     */
    public void setPsSunlight(boolean cancel) throws IOException {
        setPsSunlight(cancel, false, false, false);
    }
}
