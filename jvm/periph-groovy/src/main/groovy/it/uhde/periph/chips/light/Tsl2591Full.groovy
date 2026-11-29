package it.uhde.periph.chips.light

import groovy.transform.CompileStatic

import it.uhde.periph.connection.EdgeHandler
import it.uhde.periph.connection.EdgeTrigger
import it.uhde.periph.connection.InputPin
import it.uhde.periph.connection.RegisterConnection

import java.io.IOException
import java.util.function.IntConsumer

/**
 * TSL2591 full interface — extends {@link Tsl2591Minimal} with raw counts, gain and
 * integration time, auto-gain, power control, the persist and no-persist threshold
 * windows, persistence, sleep-after-interrupt, special-function interrupt commands,
 * status, reset and interrupt delivery.
 */
@CompileStatic
class Tsl2591Full extends Tsl2591Minimal {

    /** Interrupt source: STATUS.AINT, channel 0 outside AILT/AIHT for the persistence count. */
    public static final int SOURCE_ALS = 0x10
    /** Interrupt source: STATUS.NPINTR, channel 0 outside NPAILT/NPAIHT after one integration. */
    public static final int SOURCE_NO_PERSIST = 0x20

    /** Default lower channel-0 limit of {@link #autoGain()}. */
    public static final int AUTO_GAIN_MIN_COUNT = 100
    /** Default upper channel-0 limit of {@link #autoGain()}. */
    public static final int AUTO_GAIN_MAX_COUNT = 30000

    private static final int CMD_FORCE_INT = 0xE4
    private static final int CMD_CLEAR_ALS = 0xE6
    private static final int CMD_CLEAR_BOTH = 0xE7
    private static final int CMD_CLEAR_NP = 0xEA
    private static final int REG_AILTL = 0x04
    private static final int REG_NPAILTL = 0x08
    private static final int REG_PERSIST = 0x0C
    private static final int ENABLE_AIEN = 0x10
    private static final int ENABLE_SAI = 0x40
    private static final int ENABLE_NPIEN = 0x80
    private static final int CONFIG_SRESET = 0x80
    /** PERSIST.APERS code → consecutive out-of-range cycles. */
    private static final int[] PERSIST_CYCLES = [0, 1, 2, 3, 5, 10, 15, 20, 25, 30, 35, 40, 45, 50, 55, 60]
    private static final int[] GAINS = [GAIN_LOW, GAIN_MEDIUM, GAIN_HIGH, GAIN_MAX]

    /** Decoded STATUS register. */
    public static final class Status {
        /** AVALID: an integration completed since the ALS was enabled. */
        public final boolean avalid
        /** AINT: ALS (persist) interrupt pending. */
        public final boolean aint
        /** NPINTR: no-persist interrupt pending. */
        public final boolean npintr

        Status(boolean avalid, boolean aint, boolean npintr) {
            this.avalid = avalid
            this.aint = aint
            this.npintr = npintr
        }

        @Override
        public String toString() {
            return "Status(avalid=" + avalid + ", aint=" + aint + ", npintr=" + npintr + ")"
        }
    }

    private volatile IntConsumer callback
    private InputPin intPinUsed
    private Thread pollThread
    private volatile boolean polling

    /** Fixed edge handler so offEdge() can remove the exact instance that was registered. */
    private final EdgeHandler edgeHandler = { -> handleInterrupt() } as EdgeHandler

    /**
     * Construct the driver and run the initialization sequence (see {@link Tsl2591Minimal}).
     *
     * @param connection I²C register connection bound to the device (0x29)
     * @throws IOException on bus error, an unexpected ID or an AVALID timeout
     */
    public Tsl2591Full(RegisterConnection connection) throws IOException {
        super(connection)
    }

    private void writeEnable() throws IOException {
        writeByte(REG_ENABLE, enableBits)
    }

    private void writeConfig() throws IOException {
        writeByte(REG_CONFIG, curGain | curATime)
        if ((enableBits & ENABLE_AEN) != 0) {
            // Restart the integration so AVALID only reports data taken with the new setting.
            writeByte(REG_ENABLE, enableBits & ~ENABLE_AEN)
            writeEnable()
        }
    }

    private void command(int cmd) throws IOException {
        connection.write([(byte) cmd] as byte[])
    }

    /**
     * Read both ADC channels in one block read (waits for AVALID).
     *
     * @return {@code {ch0, ch1}} — channel 0 (visible + IR) and channel 1 (IR) counts
     * @throws IOException on bus error or an AVALID timeout
     */
    public int[] readRaw() throws IOException {
        return readChannels()
    }

    /**
     * Read the illuminance; same as {@link #read()}.
     *
     * @return lux
     * @throws IOException on bus error, saturation or an AVALID timeout
     */
    public double readLux() throws IOException {
        return read()
    }

    /**
     * Set the ADC gain (CONFIG.AGAIN); while the ALS is enabled the integration restarts.
     *
     * @param gain {@link #GAIN_LOW}, {@link #GAIN_MEDIUM}, {@link #GAIN_HIGH} or {@link #GAIN_MAX}
     * @throws IllegalArgumentException on any other value
     * @throws IOException on bus error
     */
    public void setGain(int gain) throws IOException {
        if (!validGain(gain)) throw new IllegalArgumentException("gain must be GAIN_LOW, GAIN_MEDIUM, GAIN_HIGH or GAIN_MAX")
        this.curGain = gain
        writeConfig()
    }

    /** @return the current ADC gain ({@link #GAIN_LOW} … {@link #GAIN_MAX}) */
    public int getGain() {
        return curGain
    }

    /**
     * Set the integration time (CONFIG.ATIME); while the ALS is enabled the integration restarts.
     *
     * @param atime {@link #ATIME_100MS} … {@link #ATIME_600MS} (0–5)
     * @throws IllegalArgumentException on any other value
     * @throws IOException on bus error
     */
    public void setIntegrationTime(int atime) throws IOException {
        if (atime < 0 || atime > ATIME_600MS) throw new IllegalArgumentException("atime must be 0-5")
        this.curATime = atime
        writeConfig()
    }

    /** @return the current integration time setting (0–5) */
    public int getIntegrationTime() {
        return curATime
    }

    /** @return the current integration time in s, (ATIME + 1) × 0.1 */
    public double integrationTime() {
        return (curATime + 1) * 0.1d
    }

    /**
     * Auto-gain with the default limits 100 and 30000 counts.
     *
     * @return the selected gain
     * @throws IOException on bus error or an AVALID timeout
     */
    public int autoGain() throws IOException {
        return autoGain(AUTO_GAIN_MIN_COUNT, AUTO_GAIN_MAX_COUNT)
    }

    /**
     * Raise or lower the gain until channel 0 lies within the limits: one gain up while
     * channel 0 is below {@code minCount}, one gain down while it is above {@code maxCount}
     * or a channel saturates, waiting for a fresh integration after every change; stops at
     * the end of the gain range. The integration time is not changed.
     *
     * @param minCount lower channel-0 limit in counts
     * @param maxCount upper channel-0 limit in counts
     * @return the selected gain
     * @throws IOException on bus error or an AVALID timeout
     */
    public int autoGain(int minCount, int maxCount) throws IOException {
        int index = curGain >> 4
        for (int step = 0; step < 8; step++) {
            int[] ch = readChannels()
            int limit = saturationCount(curATime)
            if ((ch[0] > maxCount || ch[0] >= limit || ch[1] >= limit) && index > 0) index--
            else if (ch[0] < minCount && index < GAINS.length - 1) index++
            else break
            setGain(GAINS[index])
        }
        return curGain
    }

    /**
     * Power up and enable the ALS (ENABLE.PON | AEN); keeps the interrupt enables.
     *
     * @throws IOException on bus error
     */
    public void enable() throws IOException {
        enableBits |= ENABLE_PON | ENABLE_AEN
        writeEnable()
    }

    /**
     * Power down (ENABLE.PON = AEN = 0); keeps the interrupt enables.
     *
     * @throws IOException on bus error
     */
    public void disable() throws IOException {
        enableBits &= ~(ENABLE_PON | ENABLE_AEN)
        writeEnable()
    }

    /**
     * @return STATUS.AVALID: an integration completed since the ALS was enabled
     * @throws IOException on bus error
     */
    public boolean dataValid() throws IOException {
        return (readByte(REG_STATUS) & STATUS_AVALID) != 0
    }

    /**
     * Set the persist channel-0 interrupt window (AILT/AIHT).
     *
     * @param low  low threshold, channel-0 counts 0–65535
     * @param high high threshold, channel-0 counts 0–65535
     * @throws IOException on bus error
     */
    public void setThresholds(int low, int high) throws IOException {
        setThresholds(low, high, false)
    }

    /**
     * Set a channel-0 interrupt window in one 4-byte auto-increment write.
     *
     * @param low       low threshold, channel-0 counts 0–65535
     * @param high      high threshold, channel-0 counts 0–65535
     * @param noPersist {@code false} for AILT/AIHT (persist filter), {@code true} for NPAILT/NPAIHT
     * @throws IllegalArgumentException if a value is outside 0–65535
     * @throws IOException on bus error
     */
    public void setThresholds(int low, int high, boolean noPersist) throws IOException {
        if (low < 0 || low > 0xFFFF || high < 0 || high > 0xFFFF) throw new IllegalArgumentException("threshold must be 0-65535")
        connection.write(CMD | (noPersist ? REG_NPAILTL : REG_AILTL),
                [(byte) low, (byte) (low >> 8), (byte) high, (byte) (high >> 8)] as byte[])
    }

    /**
     * Set the persist filter (PERSIST.APERS).
     *
     * @param cycles 0–60 consecutive out-of-range cycles, rounded to the nearest valid value
     *               (0, 1, 2, 3, 5, 10, 15, …, 60; ties go down)
     * @throws IllegalArgumentException if cycles is outside 0–60
     * @throws IOException on bus error
     */
    public void setPersistence(int cycles) throws IOException {
        if (cycles < 0 || cycles > 60) throw new IllegalArgumentException("cycles must be 0-60")
        int best = 0
        for (int code = 0; code < PERSIST_CYCLES.length; code++) {
            if (Math.abs(PERSIST_CYCLES[code] - cycles) < Math.abs(PERSIST_CYCLES[best] - cycles)) best = code
        }
        writeByte(REG_PERSIST, best)
    }

    /**
     * Set ENABLE.SAI: power down at the end of the ALS cycle that raised an interrupt.
     *
     * @param enabled {@code true} to sleep after an interrupt
     * @throws IOException on bus error
     */
    public void setSleepAfterInterrupt(boolean enabled) throws IOException {
        if (enabled) enableBits |= ENABLE_SAI
        else enableBits &= ~ENABLE_SAI
        writeEnable()
    }

    /**
     * Force AINT and NPINTR (special function 0xE4).
     *
     * @throws IOException on bus error
     */
    public void forceInterrupt() throws IOException {
        command(CMD_FORCE_INT)
    }

    /**
     * Clear the ALS interrupt (special function 0xE6).
     *
     * @throws IOException on bus error
     */
    public void clearInterrupt() throws IOException {
        clearInterrupt(false, false)
    }

    /**
     * Clear interrupts with a special function: 0xE6 (ALS), 0xEA (no-persist) or 0xE7 (both).
     *
     * @param noPersist clear the no-persist interrupt instead of the ALS one
     * @param both      clear both; overrides {@code noPersist}
     * @throws IOException on bus error
     */
    public void clearInterrupt(boolean noPersist, boolean both) throws IOException {
        command(both ? CMD_CLEAR_BOTH : noPersist ? CMD_CLEAR_NP : CMD_CLEAR_ALS)
    }

    /**
     * Read and decode STATUS.
     *
     * @return AVALID, AINT and NPINTR
     * @throws IOException on bus error
     */
    public Status status() throws IOException {
        int v = readByte(REG_STATUS)
        return new Status((v & STATUS_AVALID) != 0, (v & SOURCE_ALS) != 0, (v & SOURCE_NO_PERSIST) != 0)
    }

    /**
     * @return the ID register (0x50)
     * @throws IOException on bus error
     */
    public int deviceId() throws IOException {
        return readByte(REG_ID)
    }

    /**
     * Reset the chip (CONFIG.SRESET; a missing acknowledge is ignored) and re-apply the
     * Minimal defaults: medium gain, 100 ms, ALS enabled, interrupts off; waits for AVALID.
     *
     * @throws IOException on bus error or an AVALID timeout
     */
    public void reset() throws IOException {
        try {
            writeByte(REG_CONFIG, CONFIG_SRESET)
        } catch (IOException ignored) {
            // the chip may not acknowledge the reset write
        }
        sleepMs(10)
        applyDefaults()
    }

    /**
     * Compute lux from raw counts (no bus access); see {@link #calculateLux(int, int, int, int)}.
     *
     * @param ch0   channel 0 count
     * @param ch1   channel 1 count
     * @param gain  {@link #GAIN_LOW} … {@link #GAIN_MAX}
     * @param atime {@link #ATIME_100MS} … {@link #ATIME_600MS}
     * @return lux; 0 for ch0 = 0
     */
    public double luxFromRaw(int ch0, int ch1, int gain, int atime) {
        return calculateLux(ch0, ch1, gain, atime)
    }

    /**
     * Enable interrupt sources on INT.
     *
     * @param source {@link #SOURCE_ALS} (ENABLE.AIEN), {@link #SOURCE_NO_PERSIST} (ENABLE.NPIEN) or both or-ed
     * @throws IOException on bus error
     */
    public void enableInterrupt(int source) throws IOException {
        if ((source & SOURCE_ALS) != 0) enableBits |= ENABLE_AIEN
        if ((source & SOURCE_NO_PERSIST) != 0) enableBits |= ENABLE_NPIEN
        writeEnable()
    }

    /**
     * Disable interrupt sources.
     *
     * @param source {@link #SOURCE_ALS}, {@link #SOURCE_NO_PERSIST} or both or-ed
     * @throws IOException on bus error
     */
    public void disableInterrupt(int source) throws IOException {
        if ((source & SOURCE_ALS) != 0) enableBits &= ~ENABLE_AIEN
        if ((source & SOURCE_NO_PERSIST) != 0) enableBits &= ~ENABLE_NPIEN
        writeEnable()
    }

    /**
     * Read STATUS and clear the reported interrupts with the matching special function.
     *
     * @return pending sources ({@link #SOURCE_ALS} | {@link #SOURCE_NO_PERSIST}), 0 if none
     * @throws IOException on bus error
     */
    public int pollInterrupt() throws IOException {
        int sources = readByte(REG_STATUS) & (SOURCE_ALS | SOURCE_NO_PERSIST)
        if (sources == (SOURCE_ALS | SOURCE_NO_PERSIST)) clearInterrupt(false, true)
        else if (sources == SOURCE_NO_PERSIST) clearInterrupt(true, false)
        else if (sources == SOURCE_ALS) clearInterrupt(false, false)
        return sources
    }

    /**
     * Subscribe to INT assertions using {@code connection.intPin()}.
     *
     * @param callback called with the pending sources
     */
    public void onInterrupt(IntConsumer callback) {
        onInterrupt(callback, null)
    }

    /**
     * Subscribe to INT assertions (falling edge). {@code callback(status)} receives the
     * pending sources as returned by {@link #pollInterrupt()}, which also clears them. With
     * a pin the handler runs on the edge; without one a polling thread runs it once per
     * integration time.
     *
     * @param callback called with the pending sources
     * @param intPin   overrides {@code connection.intPin()}, or {@code null}
     */
    public synchronized void onInterrupt(IntConsumer callback, InputPin intPin) {
        this.callback = callback
        startDelivery(intPin != null ? intPin : connection.intPin())
    }

    private void startDelivery(InputPin pin) {
        stopDelivery()
        intPinUsed = pin
        if (pin != null) {
            pin.onEdge(edgeHandler, EdgeTrigger.FALLING)
        } else {
            polling = true
            final long period = (curATime + 1) * 100L
            pollThread = new Thread({
                while (polling) {
                    handleInterrupt()
                    try {
                        Thread.sleep(period)
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt()
                        break
                    }
                }
            } as Runnable, "tsl2591-poll")
            pollThread.setDaemon(true)
            pollThread.start()
        }
    }

    private void stopDelivery() {
        if (intPinUsed != null) {
            intPinUsed.offEdge(edgeHandler)
            intPinUsed = null
        }
        polling = false
        if (pollThread != null) {
            pollThread.interrupt()
            pollThread = null
        }
    }

    /** Unsubscribe and stop delivery. */
    public synchronized void offInterrupt() {
        stopDelivery()
        callback = null
    }

    private void handleInterrupt() {
        try {
            int sources = pollInterrupt()
            IntConsumer cb = callback
            if (sources != 0 && cb != null) cb.accept(sources)
        } catch (IOException ignored) {
            // bus error; wait for the next edge or tick rather than propagating
        }
    }
}
