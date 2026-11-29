package it.uhde.periph.chips.rtc;

import it.uhde.periph.connection.EdgeHandler;
import it.uhde.periph.connection.EdgeTrigger;
import it.uhde.periph.connection.InputPin;
import it.uhde.periph.connection.RegisterConnection;

import java.io.IOException;
import java.util.function.IntConsumer;

/**
 * DS1371 full driver — extends {@link Ds1371Minimal} with oscillator control, the square wave,
 * the periodic alarm, the watchdog, the 3-byte RAM and the Level-2 interrupt API.
 *
 * <p>{@code SQW/INT} is either the square wave ({@code INTCN}=0) or the interrupt
 * ({@code INTCN}=1); {@link #setSquareWave(Integer)} and the alarm/watchdog/interrupt methods
 * switch it, whichever call happens last wins. {@link #onInterrupt(IntConsumer)} uses
 * {@code connection.intPin()} (or an explicit override) if wired, otherwise a 5&nbsp;ms polling
 * thread.
 */
public class Ds1371Full extends Ds1371Minimal {

    /** Interrupt source: periodic alarm ({@code WD/ALM}=0, one-second tick). */
    public static final int SOURCE_ALARM = 0x01;
    /** Interrupt source: watchdog timeout ({@code WD/ALM}=1, 1/4096 s tick, 250 ms pulse). */
    public static final int SOURCE_WATCHDOG = 0x02;
    /** {@code STATUS} bit 7 — oscillator stop flag. */
    public static final int STATUS_OSC_STOP = 0x80;
    /** {@code STATUS} bit 0 — alarm/watchdog flag. */
    public static final int STATUS_ALARM = 0x01;
    /** Largest value of the 24-bit watchdog/alarm counter. */
    public static final int COUNTER_MAX = 0xFFFFFF;
    /** Size of the counter RAM in bytes. */
    public static final int RAM_SIZE = 3;

    private static final int CTRL_EOSC  = 0x80;
    private static final int CTRL_WACE  = 0x40;
    private static final int CTRL_WDALM = 0x20;
    private static final int CTRL_INTCN = 0x08;
    private static final int CTRL_RS    = 0x06;
    private static final int CTRL_AIE   = 0x01;

    private volatile IntConsumer callback;
    private InputPin intPin;
    private volatile boolean polling = false;
    private Thread pollThread;
    /** Fixed handler instance so offEdge() removes exactly what onEdge() registered. */
    private final EdgeHandler edgeHandler = this::handleEdge;

    /**
     * @param connection configured I²C connection bound to address 0x68
     * @throws IOException on bus error
     */
    public Ds1371Full(RegisterConnection connection) throws IOException {
        super(connection);
    }

    private int readReg(int reg) throws IOException {
        return connection.read(reg, 1)[0] & 0xFF;
    }

    private void writeReg(int reg, int value) throws IOException {
        connection.write(reg, new byte[]{(byte) value});
    }

    private void writeCounter(int value) throws IOException {
        connection.write(REG_WDALM0, new byte[]{(byte) value, (byte) (value >> 8), (byte) (value >> 16)});
    }

    /**
     * Report the oscillator stop flag.
     *
     * @return {@code true} if the oscillator is or was stopped since {@code OSF} was last
     *         cleared; the counter is then not valid
     * @throws IOException on bus error
     */
    public boolean oscillatorStopped() throws IOException {
        return (readReg(REG_STATUS) & STAT_OSF) != 0;
    }

    /**
     * Clear {@code OSF} ({@code AF} is left unchanged).
     *
     * @throws IOException on bus error
     */
    public void clearOscillatorFlag() throws IOException {
        writeReg(REG_STATUS, STAT_AF);
    }

    /**
     * Start the oscillator ({@code EOSC}=0).
     *
     * @throws IOException on bus error
     */
    public void startOscillator() throws IOException {
        writeReg(REG_CONTROL, readReg(REG_CONTROL) & ~CTRL_EOSC);
    }

    /**
     * Stop the oscillator ({@code EOSC}=1) for low-power standby; the counter halts and
     * {@code OSF} is set.
     *
     * @throws IOException on bus error
     */
    public void stopOscillator() throws IOException {
        writeReg(REG_CONTROL, readReg(REG_CONTROL) | CTRL_EOSC);
    }

    /**
     * Output a square wave on {@code SQW/INT}, or turn it off.
     *
     * @param frequencyHz 1, 4096, 8192 or 32768 ({@code INTCN}=0, {@code RS2:RS1}); {@code null}
     *                    selects the interrupt mode with {@code AIE}=0 so the pin stays high
     *                    impedance
     * @throws IllegalArgumentException for any other frequency (nothing is written)
     * @throws IOException on bus error
     */
    public void setSquareWave(Integer frequencyHz) throws IOException {
        int rs;
        if (frequencyHz == null) {
            writeReg(REG_CONTROL, (readReg(REG_CONTROL) | CTRL_INTCN) & ~CTRL_AIE);
            return;
        }
        switch (frequencyHz) {
            case 1 -> rs = 0x00;
            case 4096 -> rs = 0x02;
            case 8192 -> rs = 0x04;
            case 32768 -> rs = 0x06;
            default -> throw new IllegalArgumentException("frequencyHz must be 1, 4096, 8192, 32768 or null");
        }
        writeReg(REG_CONTROL, (readReg(REG_CONTROL) & ~(CTRL_INTCN | CTRL_RS)) | rs);
    }

    /**
     * Start the periodic alarm: {@code AF} is set every {@code seconds} seconds. Clears
     * {@code WACE} and {@code WD/ALM}, writes the 24-bit value, then sets {@code WACE}=1. With
     * {@code enableInterrupt} also sets {@code INTCN}={@code AIE}=1 ({@code SQW/INT} low until
     * {@code AF} is cleared), otherwise {@code AIE}=0.
     *
     * @param seconds         alarm period, 1–16777215
     * @param enableInterrupt drive {@code SQW/INT} on the alarm
     * @throws IllegalArgumentException if seconds is out of range (nothing is written)
     * @throws IOException on bus error
     */
    public void setAlarm(int seconds, boolean enableInterrupt) throws IOException {
        checkRange("seconds", seconds, 1, COUNTER_MAX);
        int control = readReg(REG_CONTROL) & ~(CTRL_WACE | CTRL_WDALM);
        writeReg(REG_CONTROL, control);
        writeCounter(seconds);
        control |= CTRL_WACE;
        if (enableInterrupt) control |= CTRL_INTCN | CTRL_AIE;
        else control &= ~CTRL_AIE;
        writeReg(REG_CONTROL, control);
    }

    /**
     * Start the periodic alarm with the interrupt enabled.
     *
     * @param seconds alarm period, 1–16777215
     * @throws IOException on bus error
     * @see #setAlarm(int, boolean)
     */
    public void setAlarm(int seconds) throws IOException {
        setAlarm(seconds, true);
    }

    /**
     * Arm the watchdog: timeout = {@code ticks} / 4096 s. Clears {@code WACE}, sets
     * {@code WD/ALM}, writes the 24-bit value ({@code WDS} must be low meanwhile), then toggles
     * {@code WACE} 0 → 1 with {@code INTCN}={@code AIE}=1. On timeout {@code AF} is set and
     * {@code SQW/INT} pulses low for 250 ms. Keep it alive with {@link #feedWatchdog()} or a
     * rising edge on {@code WDS}.
     *
     * @param ticks timeout in 1/4096 s ticks, 1–16777215
     * @throws IllegalArgumentException if ticks is out of range (nothing is written)
     * @throws IOException on bus error
     */
    public void setWatchdog(int ticks) throws IOException {
        checkRange("ticks", ticks, 1, COUNTER_MAX);
        int control = (readReg(REG_CONTROL) & ~CTRL_WACE) | CTRL_WDALM;
        writeReg(REG_CONTROL, control);
        writeCounter(ticks);
        writeReg(REG_CONTROL, control | CTRL_WACE | CTRL_INTCN | CTRL_AIE);
    }

    /**
     * Reload and restart the watchdog by reading one counter byte.
     *
     * @throws IOException on bus error
     */
    public void feedWatchdog() throws IOException {
        readReg(REG_WDALM0);
    }

    /**
     * Read the 24-bit watchdog/alarm counter seed. Reading the counter reloads it, so in
     * watchdog mode this also feeds the watchdog.
     *
     * @return counter value (seconds in alarm mode, 1/4096 s ticks in watchdog mode)
     * @throws IOException on bus error
     */
    public int getWatchdog() throws IOException {
        byte[] b = connection.read(REG_WDALM0, 3);
        return (b[0] & 0xFF) | (b[1] & 0xFF) << 8 | (b[2] & 0xFF) << 16;
    }

    /**
     * Stop the alarm or watchdog ({@code WACE}=0, {@code AIE}=0).
     *
     * @throws IOException on bus error
     */
    public void disableAlarm() throws IOException {
        writeReg(REG_CONTROL, readReg(REG_CONTROL) & ~(CTRL_WACE | CTRL_AIE));
    }

    /**
     * Report the alarm/watchdog flag.
     *
     * @return {@code true} when the counter reached zero ({@code AF}=1)
     * @throws IOException on bus error
     */
    public boolean alarmFlag() throws IOException {
        return (readReg(REG_STATUS) & STAT_AF) != 0;
    }

    /**
     * Clear {@code AF} ({@code OSF} is written back unchanged); a watchdog pulse is not
     * shortened.
     *
     * @throws IOException on bus error
     */
    public void clearAlarmFlag() throws IOException {
        writeReg(REG_STATUS, readReg(REG_STATUS) & STAT_OSF);
    }

    /**
     * Read the three watchdog/alarm bytes as RAM (only meaningful while {@code WACE}=0).
     *
     * @return 3 bytes
     * @throws IOException on bus error
     */
    public byte[] readRam() throws IOException {
        return connection.read(REG_WDALM0, RAM_SIZE);
    }

    /**
     * Write the three watchdog/alarm bytes as RAM in one transaction (only while
     * {@code WACE}=0).
     *
     * @param data exactly 3 bytes
     * @throws IllegalArgumentException if data is not 3 bytes long (nothing is written)
     * @throws IOException on bus error
     */
    public void writeRam(byte[] data) throws IOException {
        if (data.length != RAM_SIZE) throw new IllegalArgumentException("data must be 3 bytes");
        connection.write(REG_WDALM0, data);
    }

    /**
     * Read the {@code CONTROL} register.
     *
     * @return raw {@code CONTROL} byte ({@code EOSC} bit 7, {@code WACE} 6, {@code WD/ALM} 5,
     *         {@code INTCN} 3, {@code RS2:RS1} 2:1, {@code AIE} 0)
     * @throws IOException on bus error
     */
    public int getControl() throws IOException {
        return readReg(REG_CONTROL);
    }

    /**
     * Subscribe to alarm/watchdog interrupts via {@code connection.intPin()}, or the 5&nbsp;ms
     * polling fallback when none is wired.
     *
     * @param callback called with the pre-clear {@code STATUS} byte when {@code AF} was set
     * @throws IOException on bus error
     */
    public void onInterrupt(IntConsumer callback) throws IOException {
        onInterrupt(callback, connection.intPin());
    }

    /**
     * Subscribe to alarm/watchdog interrupts, overriding which {@link InputPin} delivers edges
     * (falling edge on {@code SQW/INT}).
     *
     * @param callback called with the pre-clear {@code STATUS} byte when {@code AF} was set
     * @param intPin   INT-line pin to arm, or {@code null} to force the 5&nbsp;ms polling fallback
     * @throws IOException on bus error
     */
    public void onInterrupt(IntConsumer callback, InputPin intPin) throws IOException {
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
                    Thread.sleep(5);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }, "ds1371-poll");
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
            if ((status & STATUS_ALARM) != 0 && cb != null) cb.accept(status);
        } catch (IOException ignored) {
            // bus error; wait for the next edge/tick rather than propagating
        }
    }

    /**
     * Read {@code STATUS} and clear {@code AF} if it is set.
     *
     * @return the pre-clear {@code STATUS} byte; mask with {@link #STATUS_ALARM} /
     *         {@link #STATUS_OSC_STOP}
     * @throws IOException on bus error
     */
    public int pollInterrupt() throws IOException {
        int status = readReg(REG_STATUS);
        if ((status & STAT_AF) != 0) writeReg(REG_STATUS, status & STAT_OSF);
        return status;
    }

    private static void checkSource(int source) {
        if (source != SOURCE_ALARM && source != SOURCE_WATCHDOG) {
            throw new IllegalArgumentException("source must be SOURCE_ALARM or SOURCE_WATCHDOG");
        }
    }

    /**
     * Select the counter mode for {@code source}, set {@code INTCN}={@code AIE}=1 and toggle
     * {@code WACE} 0 → 1 so a value written earlier by {@link #setAlarm(int, boolean)} /
     * {@link #setWatchdog(int)} runs.
     *
     * @param source {@link #SOURCE_ALARM} or {@link #SOURCE_WATCHDOG}
     * @throws IllegalArgumentException for any other value (nothing is written)
     * @throws IOException on bus error
     */
    public void enableInterrupt(int source) throws IOException {
        checkSource(source);
        int control = readReg(REG_CONTROL) & ~(CTRL_WACE | CTRL_WDALM);
        if (source == SOURCE_WATCHDOG) control |= CTRL_WDALM;
        writeReg(REG_CONTROL, control);
        writeReg(REG_CONTROL, control | CTRL_WACE | CTRL_INTCN | CTRL_AIE);
    }

    /**
     * Disable the alarm/watchdog interrupt ({@code AIE}={@code WACE}={@code INTCN}=0);
     * {@code SQW/INT} returns to the square wave.
     *
     * @param source {@link #SOURCE_ALARM} or {@link #SOURCE_WATCHDOG}
     * @throws IllegalArgumentException for any other value (nothing is written)
     * @throws IOException on bus error
     */
    public void disableInterrupt(int source) throws IOException {
        checkSource(source);
        writeReg(REG_CONTROL, readReg(REG_CONTROL) & ~(CTRL_AIE | CTRL_WACE | CTRL_INTCN));
    }
}
