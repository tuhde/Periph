package it.uhde.periph.chips.rtc

import groovy.transform.CompileStatic
import groovy.transform.Immutable
import it.uhde.periph.connection.EdgeHandler
import it.uhde.periph.connection.EdgeTrigger
import it.uhde.periph.connection.InputPin
import it.uhde.periph.connection.RegisterConnection

import java.util.function.IntConsumer

/**
 * MCP7940N full interface — extends {@link MCP7940NMinimal} with the oscillator and battery
 * control, the power-fail time-stamps, both alarms, the {@code MFP} modes (square wave,
 * general-purpose output), trimming, the external clock input, the SRAM and the interrupt API.
 *
 * <p>Interrupt delivery uses {@code connection.intPin()} wired to {@code MFP} (rising edge when
 * {@code ALMPOL} = 1, falling otherwise), or a 1&nbsp;s polling thread if none is wired.
 */
@CompileStatic
class MCP7940NFull extends MCP7940NMinimal {

    /** Interrupt source: alarm 0 match ({@code ALM0IF}). */
    public static final int SOURCE_ALARM0 = 0x01
    /** Interrupt source: alarm 1 match ({@code ALM1IF}). */
    public static final int SOURCE_ALARM1 = 0x02
    /** Size of the battery-backed SRAM in bytes. */
    public static final int SRAM_SIZE = 64
    /** Fine trim step in ppm (2 clocks per minute of 32768 Hz). */
    public static final double TRIM_FINE_PPM = 2.0d / (60 * 32768) * 1e6d
    /** Coarse trim step in ppm (2 clocks 128 times per second of 32768 Hz). */
    public static final double TRIM_COARSE_PPM = 2.0d * 128 / 32768 * 1e6d

    private static final int CTRL_OUT = 0x80
    private static final int CTRL_SQWEN = 0x40
    private static final int CTRL_ALM1EN = 0x20
    private static final int CTRL_ALM0EN = 0x10
    private static final int CTRL_EXTOSC = 0x08
    private static final int CTRL_CRSTRIM = 0x04
    private static final int CTRL_SQWFS = 0x03
    private static final int ALMPOL = 0x80
    private static final int ALMMSK = 0x70
    private static final int ALMIF = 0x08
    private static final int TRIM_SIGN = 0x80

    /** Alarm match mode ({@code ALMxMSK}): which fields are compared. */
    public enum AlarmMatch {
        /** Seconds. */
        SECONDS(0),
        /** Minutes. */
        MINUTES(1),
        /** Hours. */
        HOURS(2),
        /** Day of week. */
        WEEKDAY(3),
        /** Date. */
        DATE(4),
        /** Seconds, minutes, hours, weekday, date and month. */
        ALL(7)

        /** The {@code ALMxMSK} code. */
        final int code

        AlarmMatch(int code) {
            this.code = code
        }

        static AlarmMatch fromCode(int code) {
            return values().find { AlarmMatch m -> m.code == code }
        }
    }

    /**
     * Alarm settings for {@link #setAlarm}. All fields are written; only those selected by
     * {@code match} are compared.
     *
     * @param second     0–59
     * @param minute     0–59
     * @param hour       0–23
     * @param weekday    0 = Sunday .. 6 = Saturday
     * @param date       1–31
     * @param month      1–12
     * @param match      compared fields
     * @param activeHigh {@code MFP} level when asserted ({@code ALMPOL}, shared by both alarms)
     */
    @Immutable
    static class Alarm {
        int second, minute, hour, weekday, date, month
        AlarmMatch match
        boolean activeHigh
    }

    /**
     * Decoded alarm registers from {@link #getAlarm}.
     *
     * @param second     0–59
     * @param minute     0–59
     * @param hour       0–23
     * @param weekday    0 = Sunday .. 6 = Saturday
     * @param date       1–31
     * @param month      1–12
     * @param match      compared fields, {@code null} for a reserved mask code
     * @param activeHigh {@code ALMPOL}
     * @param flag       {@code ALMxIF}
     * @param enabled    {@code ALMxEN}
     */
    @Immutable
    static class AlarmStatus {
        int second, minute, hour, weekday, date, month
        AlarmMatch match
        boolean activeHigh, flag, enabled
    }

    /**
     * One power-fail time-stamp (minute resolution).
     *
     * @param month  1–12 (0 when none was logged)
     * @param day    1–31
     * @param hour   0–23
     * @param minute 0–59
     */
    @Immutable
    static class PowerFailTime {
        int month, day, hour, minute
    }

    /**
     * The power-down and power-up time-stamps.
     *
     * @param powerDown when VCC fell below the trip voltage
     * @param powerUp   when VCC returned
     */
    @Immutable
    static class PowerFailTimes {
        PowerFailTime powerDown, powerUp
    }

    private volatile IntConsumer callback
    private InputPin intPin
    private volatile boolean polling = false
    private Thread pollThread
    /** Fixed handler instance so offEdge() removes exactly what onEdge() registered. */
    private final EdgeHandler edgeHandler = { handleEdge() } as EdgeHandler

    /**
     * Read {@code RTCSEC} and {@code RTCWKDAY} once; no writes.
     *
     * @param connection configured I²C connection bound to address 0x6F
     * @throws IOException on bus error
     */
    MCP7940NFull(RegisterConnection connection) {
        super(connection)
    }

    private static void checkIndex(int index) {
        if (index != 0 && index != 1) throw new IllegalArgumentException("index must be 0 or 1")
    }

    private static int alarmBase(int index) {
        return index == 0 ? REG_ALM0 : REG_ALM1
    }

    private static int alarmEnable(int index) {
        return index == 0 ? CTRL_ALM0EN : CTRL_ALM1EN
    }

    private static int enableBits(int source) {
        if (source == 0 || (source & ~(SOURCE_ALARM0 | SOURCE_ALARM1)) != 0) {
            throw new IllegalArgumentException("source must be a combination of SOURCE_ALARM0 / SOURCE_ALARM1")
        }
        return ((source & SOURCE_ALARM0) != 0 ? CTRL_ALM0EN : 0) | ((source & SOURCE_ALARM1) != 0 ? CTRL_ALM1EN : 0)
    }

    /**
     * Report {@code OSCRUN}.
     *
     * @return {@code true} if the oscillator is enabled and running
     * @throws IOException on bus error
     */
    boolean oscillatorRunning() {
        return (readReg(REG_RTCWKDAY) & OSCRUN) != 0
    }

    /**
     * Start the oscillator ({@code ST} = 1); the seconds are kept.
     *
     * @throws IOException on bus error
     */
    void startOscillator() {
        updateReg(REG_RTCSEC, 0, ST)
    }

    /**
     * Stop the oscillator ({@code ST} = 0); the clock stops counting.
     *
     * @throws IOException on bus error
     */
    void stopOscillator() {
        updateReg(REG_RTCSEC, ST, 0)
    }

    /**
     * Enable or disable the {@code VBAT} backup input ({@code VBATEN}); keeps {@code WKDAY},
     * clears {@code PWRFAIL}.
     *
     * @param on {@code true} to switch to VBAT when VCC fails
     * @throws IOException on bus error
     */
    void enableBattery(boolean on) {
        updateReg(REG_RTCWKDAY, VBATEN | PWRFAIL, on ? VBATEN : 0)
    }

    /**
     * Report {@code PWRFAIL}.
     *
     * @return {@code true} if primary power was lost and the time-stamps were logged
     * @throws IOException on bus error
     */
    boolean powerFailed() {
        return (readReg(REG_RTCWKDAY) & PWRFAIL) != 0
    }

    /**
     * Read the power-down and power-up time-stamps (0x18–0x1F); all zero when {@code PWRFAIL} is clear.
     *
     * @return both time-stamps
     * @throws IOException on bus error
     */
    PowerFailTimes readPowerFailTimes() {
        byte[] b = connection.read(REG_PWRDN, 8)
        PowerFailTime[] s = new PowerFailTime[2]
        for (int i = 0; i < 2; i++) {
            int o = 4 * i
            s[i] = new PowerFailTime(month: bcdToInt(b[o + 3] & 0x1F), day: bcdToInt(b[o + 2] & 0x3F),
                    hour: hourFromReg(b[o + 1] & 0xFF), minute: bcdToInt(b[o] & 0x7F))
        }
        return new PowerFailTimes(powerDown: s[0], powerUp: s[1])
    }

    /**
     * Clear {@code PWRFAIL}, which also resets the time-stamps to 0.
     *
     * @throws IOException on bus error
     */
    void clearPowerFail() {
        updateReg(REG_RTCWKDAY, PWRFAIL, 0)
    }

    /**
     * Report {@code LPYR}.
     *
     * @return {@code true} if the current year is a leap year
     * @throws IOException on bus error
     */
    boolean isLeapYear() {
        return (readReg(REG_RTCMTH) & LPYR) != 0
    }

    /**
     * Program an alarm, clear its flag and enable it ({@code ALMxEN} = 1, {@code SQWEN} = 0).
     * {@code ALMPOL} is shared by both alarms (stored in alarm 0's weekday register).
     *
     * @param index 0 or 1
     * @param alarm settings
     * @throws IllegalArgumentException on a bad index or field (nothing written)
     * @throws IOException              on bus error
     */
    void setAlarm(int index, Alarm alarm) {
        checkIndex(index)
        checkRange("second", alarm.second, 0, 59)
        checkRange("minute", alarm.minute, 0, 59)
        checkRange("hour", alarm.hour, 0, 23)
        checkRange("weekday", alarm.weekday, 0, 6)
        checkRange("date", alarm.date, 1, 31)
        checkRange("month", alarm.month, 1, 12)
        if (alarm.match == null) throw new IllegalArgumentException("match must not be null")
        int pol = alarm.activeHigh ? ALMPOL : 0
        int wkday = (alarm.match.code << 4) | (alarm.weekday + 1)
        if (index == 0) {
            wkday |= pol
        } else {
            updateReg(REG_ALM0 + 3, ALMPOL, pol)
        }
        connection.write(alarmBase(index), [
                (byte) intToBcd(alarm.second), (byte) intToBcd(alarm.minute), (byte) intToBcd(alarm.hour),
                (byte) wkday, (byte) intToBcd(alarm.date), (byte) intToBcd(alarm.month)] as byte[])
        updateReg(REG_CONTROL, CTRL_SQWEN, alarmEnable(index))
    }

    /**
     * Decode an alarm, its flag and its enable bit.
     *
     * @param index 0 or 1
     * @return the alarm status
     * @throws IllegalArgumentException on a bad index
     * @throws IOException              on bus error
     */
    AlarmStatus getAlarm(int index) {
        checkIndex(index)
        byte[] b = connection.read(alarmBase(index), 6)
        int ctrl = readReg(REG_CONTROL)
        int wk = b[3] & 0xFF
        return new AlarmStatus(second: bcdToInt(b[0] & 0x7F), minute: bcdToInt(b[1] & 0x7F),
                hour: hourFromReg(b[2] & 0xFF), weekday: weekdayFromReg(wk), date: bcdToInt(b[4] & 0x3F),
                month: bcdToInt(b[5] & 0x1F), match: AlarmMatch.fromCode((wk & ALMMSK) >> 4),
                activeHigh: (wk & ALMPOL) != 0, flag: (wk & ALMIF) != 0, enabled: (ctrl & alarmEnable(index)) != 0)
    }

    /**
     * Disable an alarm ({@code ALMxEN} = 0).
     *
     * @param index 0 or 1
     * @throws IllegalArgumentException on a bad index
     * @throws IOException              on bus error
     */
    void disableAlarm(int index) {
        checkIndex(index)
        updateReg(REG_CONTROL, alarmEnable(index), 0)
    }

    /**
     * Report an alarm flag {@code ALMxIF} (not cleared).
     *
     * @param index 0 or 1
     * @return {@code true} if the alarm matched since the flag was cleared
     * @throws IllegalArgumentException on a bad index
     * @throws IOException              on bus error
     */
    boolean alarmFlag(int index) {
        checkIndex(index)
        return (readReg(alarmBase(index) + 3) & ALMIF) != 0
    }

    /**
     * Clear an alarm flag ({@code ALMxIF} = 0, other bits kept); it sets again while the match persists.
     *
     * @param index 0 or 1
     * @throws IllegalArgumentException on a bad index
     * @throws IOException              on bus error
     */
    void clearAlarmFlag(int index) {
        checkIndex(index)
        updateReg(alarmBase(index) + 3, ALMIF, 0)
    }

    /**
     * Output a square wave on {@code MFP}, or switch it off. Enabling clears both alarm enables;
     * 64&nbsp;Hz is the coarse-trim output ({@code CRSTRIM} = 1), the other rates clear {@code CRSTRIM}.
     *
     * @param frequencyHz 1, 4096, 8192, 32768 or 64; {@code null} sets {@code SQWEN} = 0
     * @throws IllegalArgumentException for another rate
     * @throws IOException              on bus error
     */
    void setSquareWave(Integer frequencyHz) {
        if (frequencyHz == null) {
            updateReg(REG_CONTROL, CTRL_SQWEN, 0)
            return
        }
        int bits
        switch (frequencyHz.intValue()) {
            case 1: bits = CTRL_SQWEN; break
            case 4096: bits = CTRL_SQWEN | 0x01; break
            case 8192: bits = CTRL_SQWEN | 0x02; break
            case 32768: bits = CTRL_SQWEN | 0x03; break
            case 64: bits = CTRL_SQWEN | CTRL_CRSTRIM; break
            default: throw new IllegalArgumentException("frequencyHz must be 1, 4096, 8192, 32768, 64 or null")
        }
        updateReg(REG_CONTROL, CTRL_SQWEN | CTRL_ALM0EN | CTRL_ALM1EN | CTRL_CRSTRIM | CTRL_SQWFS, bits)
    }

    /**
     * Set the {@code MFP} general-purpose output level ({@code OUT}); only effective with the
     * square wave and both alarms disabled.
     *
     * @param level {@code true} = high
     * @throws IOException on bus error
     */
    void setOutput(boolean level) {
        updateReg(REG_CONTROL, CTRL_OUT, level ? CTRL_OUT : 0)
    }

    /**
     * Set digital trimming to the nearest achievable correction (positive = add clocks,
     * {@code SIGN} = 1; 0 disables trimming).
     *
     * @param ppm    up to 127 steps of {@link #TRIM_FINE_PPM} (≈ 129 ppm) or {@link #TRIM_COARSE_PPM}
     * @param coarse coarse mode ({@code CRSTRIM} = 1)
     * @throws IllegalArgumentException if ppm needs more than 127 steps (nothing written)
     * @throws IOException              on bus error
     */
    void setTrim(double ppm, boolean coarse) {
        double step = coarse ? TRIM_COARSE_PPM : TRIM_FINE_PPM
        long n = (long) Math.floor(Math.abs(ppm) / step + 0.5d)
        if (!(n <= 127)) {
            throw new IllegalArgumentException(String.format("ppm out of range (max %.1f)", 127 * step))
        }
        writeReg(REG_OSCTRIM, (ppm > 0 ? TRIM_SIGN : 0) | (int) n)
        updateReg(REG_CONTROL, CTRL_CRSTRIM, coarse ? CTRL_CRSTRIM : 0)
    }

    /**
     * Read the trim correction using the {@code CRSTRIM} mode.
     *
     * @return ppm (positive = clocks added)
     * @throws IOException on bus error
     */
    double getTrim() {
        int t = readReg(REG_OSCTRIM)
        double step = (readReg(REG_CONTROL) & CTRL_CRSTRIM) != 0 ? TRIM_COARSE_PPM : TRIM_FINE_PPM
        return ((t & TRIM_SIGN) != 0 ? 1.0d : -1.0d) * (t & 0x7F) * step
    }

    /**
     * Select an external 32.768&nbsp;kHz clock on {@code X1} ({@code EXTOSC}).
     *
     * @param on {@code true} = external clock, {@code false} = crystal
     * @throws IOException on bus error
     */
    void useExternalClock(boolean on) {
        updateReg(REG_CONTROL, CTRL_EXTOSC, on ? CTRL_EXTOSC : 0)
    }

    /**
     * Read SRAM bytes in one burst.
     *
     * @param address 0–63
     * @param length  1..64 − address
     * @return the SRAM contents
     * @throws IllegalArgumentException if the range leaves the SRAM
     * @throws IOException              on bus error
     */
    byte[] readSram(int address, int length) {
        checkRange("address", address, 0, SRAM_SIZE - 1)
        checkRange("length", length, 1, SRAM_SIZE - address)
        return connection.read(REG_SRAM + address, length)
    }

    /**
     * Write SRAM bytes in one transaction.
     *
     * @param address 0–63
     * @param data    1..64 − address bytes
     * @throws IllegalArgumentException if the range leaves the SRAM
     * @throws IOException              on bus error
     */
    void writeSram(int address, byte[] data) {
        checkRange("address", address, 0, SRAM_SIZE - 1)
        checkRange("length", data.length, 1, SRAM_SIZE - address)
        connection.write(REG_SRAM + address, data)
    }

    /**
     * Subscribe to alarm interrupts using {@code connection.intPin()}, or a 1&nbsp;s polling thread
     * if none is wired.
     *
     * @param callback called with the {@code SOURCE_*} bitmask of the alarms that fired (flags cleared)
     * @throws IOException on bus error
     */
    void onInterrupt(IntConsumer callback) {
        onInterrupt(callback, connection.intPin())
    }

    /**
     * Subscribe to alarm interrupts, overriding which {@link InputPin} delivers edges (rising when
     * {@code ALMPOL} = 1, falling otherwise).
     *
     * @param callback called with the {@code SOURCE_*} bitmask of the alarms that fired
     * @param intPin   pin wired to {@code MFP}, or {@code null} to force the 1&nbsp;s polling fallback
     * @throws IOException on bus error
     */
    void onInterrupt(IntConsumer callback, InputPin intPin) {
        offInterrupt()
        this.callback = callback
        if (intPin != null) {
            boolean rising = (readReg(REG_ALM0 + 3) & ALMPOL) != 0
            this.intPin = intPin
            intPin.onEdge(edgeHandler, rising ? EdgeTrigger.RISING : EdgeTrigger.FALLING)
        } else {
            startPolling()
        }
    }

    /** Unsubscribe and stop delivery. */
    void offInterrupt() {
        callback = null
        if (intPin != null) {
            intPin.offEdge(edgeHandler)
            intPin = null
        }
        stopPolling()
    }

    private void startPolling() {
        polling = true
        pollThread = new Thread({
            while (polling) {
                handleEdge()
                try {
                    Thread.sleep(1000)
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt()
                    break
                }
            }
        } as Runnable, "mcp7940n-poll")
        pollThread.setDaemon(true)
        pollThread.start()
    }

    private void stopPolling() {
        polling = false
        if (pollThread != null) {
            pollThread.interrupt()
            pollThread = null
        }
    }

    private void handleEdge() {
        try {
            int flags = pollInterrupt()
            IntConsumer cb = callback
            if (flags != 0 && cb != null) cb.accept(flags)
        } catch (IOException ignored) {
            // bus error; wait for the next edge/tick rather than propagating
        }
    }

    /**
     * Read both alarm flags and clear the ones that are set.
     *
     * @return {@link #SOURCE_ALARM0} | {@link #SOURCE_ALARM1} bitmask of the set flags
     * @throws IOException on bus error
     */
    synchronized int pollInterrupt() {
        int flags = 0
        int[] regs = [REG_ALM0 + 3, REG_ALM1 + 3] as int[]
        for (int i = 0; i < 2; i++) {
            int v = readReg(regs[i])
            if ((v & ALMIF) != 0) {
                flags |= 1 << i
                writeReg(regs[i], v & ~ALMIF)
            }
        }
        return flags
    }

    /**
     * Enable alarm interrupts on {@code MFP} ({@code ALMxEN} = 1, {@code SQWEN} = 0).
     *
     * @param source bitwise OR of {@link #SOURCE_ALARM0} / {@link #SOURCE_ALARM1}
     * @throws IllegalArgumentException if source is empty or has unknown bits
     * @throws IOException              on bus error
     */
    void enableInterrupt(int source) {
        updateReg(REG_CONTROL, CTRL_SQWEN, enableBits(source))
    }

    /**
     * Disable alarm interrupts ({@code ALMxEN} = 0, {@code SQWEN} = 0).
     *
     * @param source bitwise OR of {@link #SOURCE_ALARM0} / {@link #SOURCE_ALARM1}
     * @throws IllegalArgumentException if source is empty or has unknown bits
     * @throws IOException              on bus error
     */
    void disableInterrupt(int source) {
        updateReg(REG_CONTROL, CTRL_SQWEN | enableBits(source), 0)
    }
}
