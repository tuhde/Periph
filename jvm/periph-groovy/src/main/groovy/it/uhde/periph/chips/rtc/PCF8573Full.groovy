package it.uhde.periph.chips.rtc

import groovy.transform.CompileStatic
import groovy.transform.Immutable
import it.uhde.periph.connection.EdgeHandler
import it.uhde.periph.connection.EdgeTrigger
import it.uhde.periph.connection.InputPin
import it.uhde.periph.connection.RegisterConnection

import java.util.function.IntConsumer

/**
 * PCF8573 full interface — extends {@link PCF8573Minimal} with the power-fail
 * flag, the flags byte, the alarm register, {@code NODA}, the {@code COMP}
 * flag, time adjust, prescaler reset, the leap-day write and the interrupt
 * API. The {@code COMP} output is high while the {@code COMP} flag is set;
 * {@link #onInterrupt(IntConsumer)} arms its rising edge or falls back to a
 * 1&nbsp;s polling thread.
 */
@CompileStatic
class PCF8573Full extends PCF8573Minimal {

    /** Flags byte bit — power failure (latched). */
    public static final int FLAG_POWF = 0x01
    /** Flags byte bit — alarm matched ({@code COMP}, latched). */
    public static final int FLAG_COMP = 0x02
    /** Flags byte bit — alarm compares hours and minutes only ({@code NODA}). */
    public static final int FLAG_NODA = 0x04
    /** Flags byte bit — level of the {@code SEC} output. */
    public static final int FLAG_SEC = 0x08
    /** Flags byte bit — level of the {@code MIN} output. */
    public static final int FLAG_MIN = 0x10

    /**
     * Decoded flags byte: {@code noda}, {@code comp}, {@code powf}, and the
     * instantaneous SEC / MIN output levels.
     */
    @Immutable
    static class Flags {
        boolean noda, comp, powf, secLevel, minLevel
    }

    /** Callback invoked with the flags byte when the alarm fires. */
    private volatile IntConsumer callback

    /** COMP-line pin currently armed, or {@code null} if polling. */
    private InputPin intPin

    /** {@code true} while the polling-fallback thread is running. */
    private volatile boolean polling = false

    /** Background daemon thread used only when no {@link InputPin} is available. */
    private Thread pollThread

    /** Fixed edge handler instance so offEdge() removes exactly what onEdge() registered. */
    private final EdgeHandler edgeHandler = { -> handleEdge() } as EdgeHandler

    /**
     * Construct the driver. No bus access.
     *
     * @param connection configured I²C connection bound to 0x68–0x6B
     */
    PCF8573Full(RegisterConnection connection) {
        super(connection)
    }

    private int readFlagsByte() {
        return connection.read(MP_FLAGS, 1)[0] & 0xFF
    }

    /**
     * Read the power-fail flag {@code POWF}.
     *
     * @return {@code true} after a power failure (the counters are then undefined)
     */
    boolean powerFailed() {
        return (readFlagsByte() & FLAG_POWF) != 0
    }

    /** Clear {@code POWF} by rewriting the current time counter unchanged. */
    void clearPowerFailed() {
        byte[] b = connection.read(MP_TIME, 4)
        connection.write(MP_TIME, b)
    }

    /**
     * Read and decode the flags byte (mode pointer {@code 0x10}).
     *
     * @return the decoded flags
     */
    Flags readFlags() {
        int f = readFlagsByte()
        return new Flags(noda: (f & FLAG_NODA) != 0, comp: (f & FLAG_COMP) != 0, powf: (f & FLAG_POWF) != 0,
                secLevel: (f & FLAG_SEC) != 0, minLevel: (f & FLAG_MIN) != 0)
    }

    /**
     * Write the alarm register ({@code 0x04}–{@code 0x07}, auto-increment).
     *
     * @param month  1–12
     * @param day    1–31
     * @param hour   0–23
     * @param minute 0–59
     * @throws IllegalArgumentException if a value is out of range (nothing is written)
     */
    void setAlarm(int month, int day, int hour, int minute) {
        writeTime(MP_ALARM, month, day, hour, minute)
    }

    /**
     * Read the alarm register.
     *
     * @return the alarm time
     */
    Time getAlarm() {
        return readTime(MP_ALARM)
    }

    /**
     * Select whether the alarm compares the date ({@code NODA}).
     *
     * @param compareDate {@code true} resets NODA ({@code 0x40}: month, day, hour and
     *                    minute compared); {@code false} sets NODA ({@code 0x50}: hours
     *                    and minutes only, every day)
     */
    void setCompareDate(boolean compareDate) {
        command(compareDate ? MP_RESET_NODA : MP_SET_NODA)
    }

    /**
     * Read the alarm flag {@code COMP}.
     *
     * @return {@code true} if the alarm has matched since the flag was cleared
     */
    boolean alarmFlag() {
        return (readFlagsByte() & FLAG_COMP) != 0
    }

    /** Clear {@code COMP} (control {@code 0x60}); the COMP output goes low. */
    void clearAlarmFlag() {
        command(MP_RESET_COMP)
    }

    /**
     * Round the time to the nearest minute (control {@code 0x30}): seconds
     * below 30 are reset without a carry, 30 or more carry into the minutes.
     */
    void adjustTime() {
        command(MP_TIME_ADJUST)
    }

    /** Restart the seconds count from 0 without a minute carry (control {@code 0x20}). */
    void resetPrescaler() {
        command(MP_RESET_PRESCALER)
    }

    /**
     * Write only the days counter (execute address {@code 0x02}), e.g. to
     * insert 29 February in a leap year.
     *
     * @param day 1–31
     * @throws IllegalArgumentException if {@code day} is outside 1–31 (nothing is written)
     */
    void setDay(int day) {
        check('day', day, 1, 31)
        connection.write(MP_TIME_DAYS, [intToBcd(day)] as byte[])
    }

    // -------------------------------------------------------------------------
    // Interrupt API
    // -------------------------------------------------------------------------

    /**
     * Subscribe to alarm events using {@code connection.intPin()} (or a
     * 1&nbsp;s polling thread if none is wired).
     *
     * @param callback called with the flags byte read when COMP was set
     */
    void onInterrupt(IntConsumer callback) {
        onInterrupt(callback, connection.intPin())
    }

    /**
     * Subscribe to alarm events, overriding which {@link InputPin} delivers edges.
     *
     * @param callback called with the flags byte read when COMP was set
     * @param intPin   COMP-line pin to arm (rising edge), or {@code null} to force the 1&nbsp;s polling fallback
     */
    void onInterrupt(IntConsumer callback, InputPin intPin) {
        offInterrupt()
        this.callback = callback
        if (intPin != null) {
            this.intPin = intPin
            intPin.onEdge(edgeHandler, EdgeTrigger.RISING)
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
        } as Runnable, 'pcf8573-poll')
        pollThread.daemon = true
        pollThread.start()
    }

    private void stopPolling() {
        polling = false
        if (pollThread != null) {
            pollThread.interrupt()
            pollThread = null
        }
    }

    private int pollFlags() {
        int flags = readFlagsByte()
        if ((flags & FLAG_COMP) == 0) return 0
        command(MP_RESET_COMP)
        return flags
    }

    private void handleEdge() {
        try {
            int flags = pollFlags()
            if (flags == 0) return
            IntConsumer cb = callback
            if (cb != null) cb.accept(flags)
        } catch (IOException ignored) {
            // bus error; wait for the next edge/tick rather than propagating
        }
    }

    /**
     * Read the flags; if {@code COMP} is set, clear it.
     *
     * @return {@code true} if the alarm had matched
     */
    boolean pollInterrupt() {
        return pollFlags() != 0
    }
}
