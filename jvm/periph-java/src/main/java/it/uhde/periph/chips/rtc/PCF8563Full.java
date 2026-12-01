package it.uhde.periph.chips.rtc;

import it.uhde.periph.connection.RegisterConnection;
import it.uhde.periph.connection.EdgeHandler;
import it.uhde.periph.connection.EdgeTrigger;
import it.uhde.periph.connection.InputPin;

import java.io.IOException;
import java.util.function.IntConsumer;

/**
 * PCF8563 full driver — extends {@link PCF8563Minimal} with the voltage-low
 * flag, clock stop/start, the minute/hour/day/weekday alarm, the countdown
 * timer, programmable {@code CLKOUT}, the century bit, the alarm/timer flags
 * and the interrupt API.
 *
 * <p>The {@code INT} pin is open-drain and active-low; {@code CLKOUT} is a
 * separate pin. {@link #onInterrupt(IntConsumer)} uses
 * {@code connection.intPin()} if wired, otherwise a 1&nbsp;s polling thread.
 */
public class PCF8563Full extends PCF8563Minimal {

    /** Interrupt source: all enabled alarm fields matched ({@code AF}). */
    public static final int SOURCE_ALARM = 0x08;
    /** Interrupt source: countdown period ended ({@code TF}). */
    public static final int SOURCE_TIMER = 0x04;

    // Control_status_1 (0x00) bits.
    private static final int CS1_STOP  = 0x20;
    private static final int CS1_TESTC = 0x08;

    // Control_status_2 (0x01) bits; bits 7:5 must be written 0.
    private static final int CS2_TI_TP  = 0x10;
    private static final int CS2_AF     = 0x08;
    private static final int CS2_TF     = 0x04;
    private static final int CS2_AIE    = 0x02;
    private static final int CS2_TIE    = 0x01;
    private static final int CS2_FLAGS  = 0x0C; // AF|TF: write 0 clears, 1 keeps
    private static final int CS2_CONFIG = 0x13; // TI_TP|AIE|TIE

    private static final int VL        = 0x80;
    private static final int CENTURY   = 0x80;
    private static final int ALARM_AE  = 0x80;
    private static final int CLKOUT_FE = 0x80;
    private static final int TIMER_TE  = 0x80;
    private static final int TIMER_TD_1_60HZ = 0x03;

    /** Timer source clock ({@code TD} encoding). */
    public enum SourceClock {
        /** 4.096 kHz — 244 µs … 62.256 ms. */
        HZ_4096(0x00),
        /** 64 Hz — 15.625 ms … 3.984 s. */
        HZ_64(0x01),
        /** 1 Hz — 1 s … 255 s. */
        HZ_1(0x02),
        /** 1/60 Hz — 1 min … 4 h 15 min. */
        HZ_1_60(0x03);

        final int bits;

        SourceClock(int bits) { this.bits = bits; }
    }

    /**
     * Alarm configuration; a {@code null} field is disabled (ignored in the
     * match). The alarm fires when every enabled field matches (minute
     * resolution).
     *
     * @param minute  0–59, or {@code null}
     * @param hour    0–23, or {@code null}
     * @param day     day of month 1–31, or {@code null}
     * @param weekday 0 (Sunday) – 6 (Saturday), or {@code null}
     */
    public record Alarm(Integer minute, Integer hour, Integer day, Integer weekday) {}

    /** Callback invoked with the AF/TF bitmask on any interrupt. */
    private volatile IntConsumer callback;

    /** INT-line pin currently armed, or {@code null} if polling. */
    private InputPin intPin;

    /** {@code true} while the polling-fallback thread is running. */
    private volatile boolean polling = false;

    /** Background daemon thread used only when no {@link InputPin} is available. */
    private Thread pollThread;

    /**
     * Fixed edge handler instance, reused across onEdge()/offEdge() calls so
     * offEdge() removes exactly the handler onEdge() registered.
     */
    private final EdgeHandler edgeHandler = this::handleEdge;

    /**
     * @param connection configured I²C connection bound to address 0x51
     * @throws IOException on bus error
     */
    public PCF8563Full(RegisterConnection connection) throws IOException {
        super(connection);
    }

    /** Keep STOP and TESTC; TEST1 and the N bits are written 0. */
    private void updateControl1(int clearMask, int setBits) throws IOException {
        int reg = readReg(REG_CONTROL_STATUS_1) & (CS1_STOP | CS1_TESTC);
        writeReg(REG_CONTROL_STATUS_1, (reg & ~clearMask) | setBits);
    }

    /** AF and TF are written 1 (unchanged) unless listed in {@code clearFlags}. */
    private void updateControl2(int clearMask, int setBits, int clearFlags) throws IOException {
        int reg = readReg(REG_CONTROL_STATUS_2) & CS2_CONFIG;
        int value = (reg & ~clearMask) | setBits;
        writeReg(REG_CONTROL_STATUS_2, value | (CS2_FLAGS & ~clearFlags));
    }

    // -------------------------------------------------------------------------
    // Voltage-low flag and STOP
    // -------------------------------------------------------------------------

    /**
     * Read the voltage-low flag.
     *
     * @return {@code true} if clock integrity is guaranteed ({@code VL}=0);
     *         {@code false} after power-up, a brown-out or an oscillator stop
     * @throws IOException on bus error
     */
    public boolean clockValid() throws IOException {
        return (readReg(REG_VL_SECONDS) & VL) == 0;
    }

    /**
     * Clear {@code VL} without changing the time (the seconds value is
     * rewritten unchanged).
     *
     * @throws IOException on bus error
     */
    public void clearVl() throws IOException {
        writeReg(REG_VL_SECONDS, readReg(REG_VL_SECONDS) & 0x7F);
    }

    /**
     * Stop the RTC divider chain ({@code STOP}=1); {@code CLKOUT} at
     * 32.768 kHz stays available.
     *
     * @throws IOException on bus error
     */
    public void stop() throws IOException {
        updateControl1(0, CS1_STOP);
    }

    /**
     * Release the RTC divider chain ({@code STOP}=0); the first increment
     * follows within one 8.192 kHz cycle.
     *
     * @throws IOException on bus error
     */
    public void start() throws IOException {
        updateControl1(CS1_STOP, 0);
    }

    // -------------------------------------------------------------------------
    // Alarm
    // -------------------------------------------------------------------------

    /**
     * Write the alarm registers ({@code 0x09}–{@code 0x0C}) and clear
     * {@code AF}. {@code null} fields are disabled ({@code AE_x}=1).
     *
     * @param alarm alarm configuration
     * @throws IOException on bus error
     */
    public void setAlarm(Alarm alarm) throws IOException {
        writeBurst(REG_MINUTE_ALARM,
                alarm.minute() == null ? ALARM_AE : intToBcd(alarm.minute()) & 0x7F,
                alarm.hour() == null ? ALARM_AE : intToBcd(alarm.hour()) & 0x3F,
                alarm.day() == null ? ALARM_AE : intToBcd(alarm.day()) & 0x3F,
                alarm.weekday() == null ? ALARM_AE : alarm.weekday() & 0x07);
        updateControl2(0, 0, CS2_AF);
    }

    /**
     * Decode the alarm registers ({@code 0x09}–{@code 0x0C}).
     *
     * @return the alarm; disabled fields are {@code null}
     * @throws IOException on bus error
     */
    public Alarm getAlarm() throws IOException {
        byte[] b = readBurst(REG_MINUTE_ALARM, 4);
        return new Alarm(
                (b[0] & 0x80) != 0 ? null : bcdToInt(b[0] & 0x7F),
                (b[1] & 0x80) != 0 ? null : bcdToInt(b[1] & 0x3F),
                (b[2] & 0x80) != 0 ? null : bcdToInt(b[2] & 0x3F),
                (b[3] & 0x80) != 0 ? null : b[3] & 0x07);
    }

    /**
     * Disable all four alarm fields ({@code AE_x}=1) and the alarm interrupt
     * ({@code AIE}=0).
     *
     * @throws IOException on bus error
     */
    public void disableAlarm() throws IOException {
        writeBurst(REG_MINUTE_ALARM, ALARM_AE, ALARM_AE, ALARM_AE, ALARM_AE);
        updateControl2(CS2_AIE, 0, 0);
    }

    // -------------------------------------------------------------------------
    // Timer
    // -------------------------------------------------------------------------

    /**
     * Configure and start the countdown timer: stops it, loads the value,
     * then sets the source clock and {@code TE}. {@code TF} is set at the end
     * of every period (value / source clock). Does not set {@code TIE} — use
     * {@link #enableInterrupt(int)} with {@link #SOURCE_TIMER}.
     *
     * @param value       countdown value, 1–255
     * @param sourceClock timer tick frequency
     * @param pulsed      {@code INT} pulses per period ({@code TI_TP}=1) instead of following {@code TF}
     * @throws IllegalArgumentException if {@code value} is outside 1–255
     * @throws IOException on bus error
     */
    public void configureTimer(int value, SourceClock sourceClock, boolean pulsed) throws IOException {
        if (value < 1 || value > 255) throw new IllegalArgumentException("value must be 1-255");
        writeReg(REG_TIMER_CONTROL, sourceClock.bits);
        writeReg(REG_TIMER, value);
        updateControl2(CS2_TI_TP, pulsed ? CS2_TI_TP : 0, 0);
        writeReg(REG_TIMER_CONTROL, TIMER_TE | sourceClock.bits);
    }

    /**
     * Configure and start the countdown timer with a level interrupt.
     *
     * @param value       countdown value, 1–255
     * @param sourceClock timer tick frequency
     * @throws IOException on bus error
     */
    public void configureTimer(int value, SourceClock sourceClock) throws IOException {
        configureTimer(value, sourceClock, false);
    }

    /**
     * Stop the timer ({@code TE}=0) and select the 1/60 Hz source for power saving.
     *
     * @throws IOException on bus error
     */
    public void disableTimer() throws IOException {
        writeReg(REG_TIMER_CONTROL, TIMER_TD_1_60HZ);
    }

    /**
     * Read the live countdown value (read until two consecutive reads agree).
     *
     * @return current counter value, 0–255
     * @throws IOException on bus error
     */
    public int readTimer() throws IOException {
        int prev = readReg(REG_TIMER);
        while (true) {
            int cur = readReg(REG_TIMER);
            if (cur == prev) return cur;
            prev = cur;
        }
    }

    // -------------------------------------------------------------------------
    // CLKOUT and century
    // -------------------------------------------------------------------------

    /**
     * Drive {@code CLKOUT}, or disable it.
     *
     * @param frequencyHz 32768, 1024, 32 or 1 Hz, or {@code null} to disable (high impedance)
     * @throws IllegalArgumentException for any other frequency
     * @throws IOException on bus error
     */
    public void setClockOutput(Integer frequencyHz) throws IOException {
        if (frequencyHz == null) {
            writeReg(REG_CLKOUT_CONTROL, 0x00);
            return;
        }
        int fd = switch (frequencyHz) {
            case 32768 -> 0x00;
            case 1024 -> 0x01;
            case 32 -> 0x02;
            case 1 -> 0x03;
            default -> throw new IllegalArgumentException("frequencyHz must be 32768, 1024, 32, 1 or null");
        };
        writeReg(REG_CLKOUT_CONTROL, CLKOUT_FE | fd);
    }

    /**
     * Write the century bit {@code C} (bit 7 of {@code Century_months}); the
     * chip toggles it at the 99 → 00 rollover.
     *
     * @param value 0 or 1
     * @throws IOException on bus error
     */
    public void setCentury(int value) throws IOException {
        int reg = readReg(REG_CENTURY_MONTHS) & 0x1F;
        writeReg(REG_CENTURY_MONTHS, reg | (value != 0 ? CENTURY : 0));
    }

    // -------------------------------------------------------------------------
    // Flags
    // -------------------------------------------------------------------------

    /**
     * Read the alarm flag {@code AF}.
     *
     * @return {@code true} if the alarm has matched since the flag was cleared
     * @throws IOException on bus error
     */
    public boolean alarmFlag() throws IOException {
        return (readReg(REG_CONTROL_STATUS_2) & CS2_AF) != 0;
    }

    /**
     * Read the timer flag {@code TF}.
     *
     * @return {@code true} if a countdown period has ended since the flag was cleared
     * @throws IOException on bus error
     */
    public boolean timerFlag() throws IOException {
        return (readReg(REG_CONTROL_STATUS_2) & CS2_TF) != 0;
    }

    /**
     * Clear {@code AF} (written 0; {@code TF} is written 1 and stays unchanged).
     *
     * @throws IOException on bus error
     */
    public void clearAlarmFlag() throws IOException {
        updateControl2(0, 0, CS2_AF);
    }

    /**
     * Clear {@code TF} (written 0; {@code AF} is written 1 and stays unchanged).
     *
     * @throws IOException on bus error
     */
    public void clearTimerFlag() throws IOException {
        updateControl2(0, 0, CS2_TF);
    }

    // -------------------------------------------------------------------------
    // Interrupt API
    // -------------------------------------------------------------------------

    /**
     * Subscribe to interrupts using {@code connection.intPin()} (or a
     * 1&nbsp;s polling thread if none is wired).
     *
     * @param callback called with the AF/TF bitmask ({@link #SOURCE_ALARM} / {@link #SOURCE_TIMER})
     */
    public void onInterrupt(IntConsumer callback) {
        onInterrupt(callback, connection.intPin());
    }

    /**
     * Subscribe to interrupts, overriding which {@link InputPin} delivers edges.
     *
     * @param callback called with the AF/TF bitmask
     * @param intPin   INT-line pin to arm (falling edge), or {@code null} to force the 1&nbsp;s polling fallback
     */
    public void onInterrupt(IntConsumer callback, InputPin intPin) {
        offInterrupt();
        this.callback = callback;
        if (intPin != null) {
            this.intPin = intPin;
            intPin.onEdge(edgeHandler, EdgeTrigger.FALLING);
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
                handleEdge();
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }, "pcf8563-poll");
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
            int flags = pollInterrupt();
            if (flags == 0) return;
            IntConsumer cb = callback;
            if (cb != null) cb.accept(flags);
        } catch (IOException ignored) {
            // bus error; wait for the next edge/tick rather than propagating
        }
    }

    /**
     * Read {@code Control_status_2}, clear the reported {@code AF}/{@code TF}
     * flags ({@code TI_TP}, {@code AIE} and {@code TIE} preserved) and return them.
     *
     * @return {@link #SOURCE_ALARM} and/or {@link #SOURCE_TIMER} (0 if none)
     * @throws IOException on bus error
     */
    public int pollInterrupt() throws IOException {
        int reg = readReg(REG_CONTROL_STATUS_2);
        int flags = reg & CS2_FLAGS;
        if (flags != 0) {
            // Write 0 only to the flags seen set, 1 to the other.
            writeReg(REG_CONTROL_STATUS_2, (reg & CS2_CONFIG) | (CS2_FLAGS & ~flags));
        }
        return flags;
    }

    private static int enableBits(int source) {
        return ((source & SOURCE_ALARM) != 0 ? CS2_AIE : 0) | ((source & SOURCE_TIMER) != 0 ? CS2_TIE : 0);
    }

    /**
     * Enable one or more interrupt sources ({@code AIE} / {@code TIE}).
     *
     * @param source bitwise OR of {@link #SOURCE_ALARM} and {@link #SOURCE_TIMER}
     * @throws IOException on bus error
     */
    public void enableInterrupt(int source) throws IOException {
        updateControl2(0, enableBits(source), 0);
    }

    /**
     * Disable one or more interrupt sources ({@code AIE} / {@code TIE}).
     *
     * @param source bitwise OR of {@link #SOURCE_ALARM} and {@link #SOURCE_TIMER}
     * @throws IOException on bus error
     */
    public void disableInterrupt(int source) throws IOException {
        updateControl2(enableBits(source), 0, 0);
    }
}
