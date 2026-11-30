package it.uhde.periph.chips.rtc;

import it.uhde.periph.connection.EdgeHandler;
import it.uhde.periph.connection.EdgeTrigger;
import it.uhde.periph.connection.InputPin;
import it.uhde.periph.connection.RegisterConnection;

import java.io.IOException;
import java.util.function.IntConsumer;

/**
 * MAX31341 full driver — extends {@link Max31341Minimal} with the oscillator flag and control,
 * both alarms, the countdown timer, square wave and external clock, the comparator / power
 * management / trickle charger, the {@code D1} input, the bus timeout, data retention, the RAM
 * and the interrupt API.
 *
 * <p>{@code Int_status_reg} clears all flags on a read; the driver keeps flags it has read but
 * not yet reported, so {@link #oscillatorStopped()}, {@link #alarmFlag(int)} and
 * {@link #pollInterrupt()} / {@link #clearFlags()} never lose a flag to one another.
 * {@link #onInterrupt(IntConsumer)} uses {@code connection.intPin()} (or an explicit override)
 * if wired, otherwise a 5&nbsp;ms polling thread.
 */
public class Max31341Full extends Max31341Minimal {

    /** Interrupt source: alarm 1 match. */
    public static final int SOURCE_ALARM1 = 0x01;
    /** Interrupt source: alarm 2 match. */
    public static final int SOURCE_ALARM2 = 0x02;
    /** Interrupt source: countdown timer reached zero. */
    public static final int SOURCE_TIMER = 0x04;
    /** Interrupt source: edge on {@code D1}. */
    public static final int SOURCE_DIGITAL = 0x10;
    /** Interrupt source: {@code AIN} crossed the threshold (power-fail flag in power-management mode). */
    public static final int SOURCE_ANALOG = 0x20;
    /** Status bit 7 — external clock out of range. */
    public static final int STATUS_LOSS_OF_SIGNAL = 0x80;
    /** Status bit 6 — oscillator stopped. */
    public static final int STATUS_OSC_STOP = 0x40;
    /** Size of the RAM in bytes. */
    public static final int RAM_SIZE = 64;

    private static final int SOURCE_MASK = 0x37;
    private static final int POL_AIP = 0x40;
    private static final int POL_EIP1 = 0x20;
    private static final int TMR_TPAUSE = 0x20;
    private static final int TMR_TE = 0x10;
    private static final int TMR_TRPT = 0x04;
    private static final int SYNC_EXT_1HZ = 0x00;
    private static final int SYNC_EXT_FAST = 0x01;
    private static final int SYNC_INTERNAL = 0x02;
    private static final int TRICKLE_DIODE = 0x04;
    private static final double[] THRESHOLDS = {1.3, 1.7, 2.0, 2.2};

    /**
     * Alarm fields; {@code null} masks a field. {@code day} (weekday 1–7) and {@code date}
     * (1–31) are exclusive; alarm 2 has no {@code second}.
     *
     * @param second 0–59 (alarm 1 only) or {@code null}
     * @param minute 0–59 or {@code null}
     * @param hour   0–23 or {@code null}
     * @param day    day of week 1–7 ({@code DY_DT}=1) or {@code null}
     * @param date   day of month 1–31 ({@code DY_DT}=0) or {@code null}
     */
    public record Alarm(Integer second, Integer minute, Integer hour, Integer day, Integer date) {}

    private int pending = 0;
    private volatile IntConsumer callback;
    private InputPin intPin;
    private volatile boolean polling = false;
    private Thread pollThread;
    /** Fixed handler instance so offEdge() removes exactly what onEdge() registered. */
    private final EdgeHandler edgeHandler = this::handleEdge;

    /**
     * @param connection configured I²C connection bound to address 0x69
     * @throws IOException on bus error or if {@code REVID} is not 0x1
     */
    public Max31341Full(RegisterConnection connection) throws IOException {
        super(connection);
    }

    private synchronized int readStatus() throws IOException {
        pending |= readReg(REG_INT_STATUS);
        return pending;
    }

    private synchronized boolean takeFlag(int mask) throws IOException {
        boolean flag = (readStatus() & mask) != 0;
        pending &= ~mask;
        return flag;
    }

    private static int alarmSource(int index) {
        if (index != 1 && index != 2) throw new IllegalArgumentException("index must be 1 or 2");
        return index == 1 ? SOURCE_ALARM1 : SOURCE_ALARM2;
    }

    private static void checkSource(int source) {
        if (source == 0 || (source & ~SOURCE_MASK) != 0) {
            throw new IllegalArgumentException("source must be a combination of SOURCE_* constants");
        }
    }

    /**
     * Report (and consume) the oscillator stop flag {@code OSF}.
     *
     * @return {@code true} if the oscillator stopped since the flag was last reported
     * @throws IOException on bus error
     */
    public boolean oscillatorStopped() throws IOException {
        return takeFlag(STATUS_OSC_STOP);
    }

    /**
     * Start the oscillator ({@code OSCONZ}=0).
     *
     * @throws IOException on bus error
     */
    public void startOscillator() throws IOException {
        updateReg(REG_CONFIG1, CFG1_OSCONZ, 0);
    }

    /**
     * Stop the oscillator ({@code OSCONZ}=1); the clock stops counting.
     *
     * @throws IOException on bus error
     */
    public void stopOscillator() throws IOException {
        updateReg(REG_CONFIG1, 0, CFG1_OSCONZ);
    }

    /**
     * Reset the digital block ({@code SWRSTN} 0 → 1), keeping {@code Config_reg1}.
     *
     * @throws IOException on bus error
     */
    public void softReset() throws IOException {
        int cfg1 = readReg(REG_CONFIG1);
        writeReg(REG_CONFIG1, cfg1 & ~CFG1_SWRSTN);
        writeReg(REG_CONFIG1, cfg1 | CFG1_SWRSTN);
    }

    /**
     * Program alarm 1 or 2 and enable its flag/interrupt ({@code A1IE}/{@code A2IE}=1).
     *
     * <p>Only the datasheet's rate-table combinations are accepted: the given fields must be a
     * contiguous run from the lowest one ({@code second} for alarm 1, {@code minute} for alarm
     * 2); all {@code null} = every second (alarm 1) / every minute (alarm 2).
     *
     * @param index 1 or 2
     * @param alarm the fields
     * @throws IllegalArgumentException on a bad index, range or combination (nothing is written)
     * @throws IOException on bus error
     */
    public void setAlarm(int index, Alarm alarm) throws IOException {
        int src = alarmSource(index);
        if (index == 2 && alarm.second() != null) throw new IllegalArgumentException("alarm 2 has no seconds");
        if (alarm.day() != null && alarm.date() != null) throw new IllegalArgumentException("give day or date, not both");
        if (alarm.second() != null) checkRange("second", alarm.second(), 0, 59);
        if (alarm.minute() != null) checkRange("minute", alarm.minute(), 0, 59);
        if (alarm.hour() != null) checkRange("hour", alarm.hour(), 0, 23);
        if (alarm.day() != null) checkRange("day", alarm.day(), 1, 7);
        if (alarm.date() != null) checkRange("date", alarm.date(), 1, 31);
        Integer daydate = alarm.day() != null ? alarm.day() : alarm.date();
        Integer[] all = {alarm.second(), alarm.minute(), alarm.hour(), daydate};
        int first = index == 1 ? 0 : 1;
        int n = 4 - first;
        boolean masked = false;
        for (int i = first; i < 4; i++) {
            if (all[i] == null) masked = true;
            else if (masked) {
                throw new IllegalArgumentException("unsupported alarm combination: fields must be given from the lowest up");
            }
        }
        byte[] regs = new byte[n];
        for (int i = 0; i < n; i++) {
            Integer v = all[first + i];
            if (v == null) regs[i] = (byte) 0x80;
            else if (i == n - 1) regs[i] = (byte) ((alarm.day() != null ? 0x40 : 0x00) | intToBcd(v));
            else regs[i] = (byte) intToBcd(v);
        }
        connection.write(index == 1 ? REG_ALM1_SEC : REG_ALM2_MIN, regs);
        updateReg(REG_INT_EN, 0, src);
    }

    /**
     * Decode the alarm registers.
     *
     * @param index 1 or 2
     * @return the fields; masked fields (and alarm 2's {@code second}) are {@code null}
     * @throws IllegalArgumentException for a bad index
     * @throws IOException on bus error
     */
    public Alarm getAlarm(int index) throws IOException {
        alarmSource(index);
        int[] b = {0x80, 0, 0, 0};
        byte[] r = index == 1 ? connection.read(REG_ALM1_SEC, 4) : connection.read(REG_ALM2_MIN, 3);
        for (int i = 0; i < r.length; i++) b[4 - r.length + i] = r[i] & 0xFF;
        Integer dd = field(b[3], 0x3F);
        boolean dy = (b[3] & 0x40) != 0;
        return new Alarm(field(b[0], 0x7F), field(b[1], 0x7F), field(b[2], 0x3F), dy ? dd : null, dy ? null : dd);
    }

    private static Integer field(int raw, int mask) {
        return (raw & 0x80) != 0 ? null : bcdToInt(raw & mask);
    }

    /**
     * Disable an alarm's interrupt and flag ({@code A1IE}/{@code A2IE}=0).
     *
     * @param index 1 or 2
     * @throws IllegalArgumentException for a bad index
     * @throws IOException on bus error
     */
    public void disableAlarm(int index) throws IOException {
        updateReg(REG_INT_EN, alarmSource(index), 0);
    }

    /**
     * Report (and consume) an alarm flag {@code A1F}/{@code A2F}.
     *
     * @param index 1 or 2
     * @return {@code true} if the alarm matched since the flag was last reported
     * @throws IllegalArgumentException for a bad index
     * @throws IOException on bus error
     */
    public boolean alarmFlag(int index) throws IOException {
        return takeFlag(alarmSource(index));
    }

    /**
     * Read {@code Int_status_reg} (clearing it) and drop all kept flags.
     *
     * @return every flag set since the flags were last reported ({@code SOURCE_*} /
     *         {@code STATUS_*} bits)
     * @throws IOException on bus error
     */
    public synchronized int clearFlags() throws IOException {
        int status = readStatus();
        pending = 0;
        return status;
    }

    /**
     * Output a square wave on {@code INTB/CLKOUT}, or switch it to interrupt output.
     *
     * @param frequencyHz 1, 4096, 8192 or 32768 ({@code INTCN}=0); {@code null} sets {@code INTCN}=1
     * @throws IllegalArgumentException for any other frequency (nothing is written)
     * @throws IOException on bus error
     */
    public void setSquareWave(Integer frequencyHz) throws IOException {
        if (frequencyHz == null) {
            updateReg(REG_CONFIG1, 0, CFG1_INTCN);
            return;
        }
        int rs = switch (frequencyHz) {
            case 1 -> 0x00;
            case 4096 -> 0x02;
            case 8192 -> 0x04;
            case 32768 -> 0x06;
            default -> throw new IllegalArgumentException("frequencyHz must be 1, 4096, 8192, 32768 or null");
        };
        updateReg(REG_CONFIG1, CFG1_INTCN | CFG1_RS, rs);
    }

    /**
     * Synchronise to a reference on {@code INTA/CLKIN}, or use the crystal.
     *
     * @param frequencyHz 1, 50, 60 or 32768 ({@code ECLK}=1, {@code CLKSEL},
     *                    {@code Clock_sync_reg}=00 for 1 Hz, 01 otherwise); {@code null} returns
     *                    to the internal oscillator ({@code Clock_sync_reg}=10)
     * @throws IllegalArgumentException for any other frequency (nothing is written)
     * @throws IOException on bus error
     */
    public void setExternalClock(Integer frequencyHz) throws IOException {
        if (frequencyHz == null) {
            updateReg(REG_CONFIG1, CFG1_ECLK, 0);
            writeReg(REG_CLOCK_SYNC, SYNC_INTERNAL);
            return;
        }
        int clksel = switch (frequencyHz) {
            case 1 -> 0x00;
            case 50 -> 0x10;
            case 60 -> 0x20;
            case 32768 -> 0x30;
            default -> throw new IllegalArgumentException("frequencyHz must be 1, 50, 60, 32768 or null");
        };
        writeReg(REG_CLOCK_SYNC, frequencyHz == 1 ? SYNC_EXT_1HZ : SYNC_EXT_FAST);
        updateReg(REG_CONFIG1, CFG1_CLKSEL, CFG1_ECLK | clksel);
    }

    /**
     * Start the countdown: {@code TIF} is set after {@code count} / {@code frequencyHz} seconds.
     * Resets the timer ({@code TE}=0), writes {@code Timer_Init}, then sets {@code TFS}/{@code TRPT}
     * and {@code TE}=1.
     *
     * @param count       1–255
     * @param frequencyHz 1024, 256, 64 or 16
     * @param repeat      reload {@code Timer_Init} at zero and keep counting
     * @throws IllegalArgumentException if an argument is out of range (nothing is written)
     * @throws IOException on bus error
     */
    public void setTimer(int count, int frequencyHz, boolean repeat) throws IOException {
        checkRange("count", count, 1, 255);
        int tfs = switch (frequencyHz) {
            case 1024 -> 0x00;
            case 256 -> 0x01;
            case 64 -> 0x02;
            case 16 -> 0x03;
            default -> throw new IllegalArgumentException("frequencyHz must be 1024, 256, 64 or 16");
        };
        int cfg = tfs | (repeat ? TMR_TRPT : 0);
        writeReg(REG_TIMER_CONFIG, cfg);
        writeReg(REG_TIMER_INIT, count);
        writeReg(REG_TIMER_CONFIG, cfg | TMR_TE);
    }

    /**
     * Pause the running countdown ({@code TPAUSE}=1).
     *
     * @throws IOException on bus error
     */
    public void pauseTimer() throws IOException {
        updateReg(REG_TIMER_CONFIG, 0, TMR_TPAUSE);
    }

    /**
     * Resume a paused countdown ({@code TPAUSE}=0).
     *
     * @throws IOException on bus error
     */
    public void resumeTimer() throws IOException {
        updateReg(REG_TIMER_CONFIG, TMR_TPAUSE, 0);
    }

    /**
     * Stop and reset the countdown ({@code TE}=0, {@code TPAUSE}=0).
     *
     * @throws IOException on bus error
     */
    public void stopTimer() throws IOException {
        updateReg(REG_TIMER_CONFIG, TMR_TE | TMR_TPAUSE, 0);
    }

    /**
     * Read the current countdown value.
     *
     * @return {@code Timer_Count}, 0–255
     * @throws IOException on bus error
     */
    public int readTimer() throws IOException {
        return readReg(REG_TIMER_COUNT);
    }

    /**
     * Use {@code AIN} as a threshold comparator ({@code D_MODE}=00).
     *
     * @param thresholdV 1.3, 1.7, 2.0 or 2.2 V ({@code BREF})
     * @param rising     flag on a rising ({@code true}) or falling crossing ({@code AIP})
     * @throws IllegalArgumentException for another threshold (nothing is written)
     * @throws IOException on bus error
     */
    public void setComparator(double thresholdV, boolean rising) throws IOException {
        int bref = -1;
        for (int i = 0; i < THRESHOLDS.length; i++) {
            if (Math.abs(thresholdV - THRESHOLDS[i]) < 0.05) bref = i;
        }
        if (bref < 0) throw new IllegalArgumentException("thresholdV must be 1.3, 1.7, 2.0 or 2.2");
        updateReg(REG_PWR_MGMT, 0x03, 0x00);
        updateReg(REG_CONFIG2, CFG2_BREF, bref << 4);
        updateReg(REG_INT_POLARITY, POL_AIP, rising ? POL_AIP : 0);
    }

    /**
     * Use {@code AIN} as backup supply with power management ({@code D_MODE}=01); the analog
     * flag then serves as the power-fail flag.
     *
     * @param manualBackup {@code null} = automatic supply selection; {@code true} = run from
     *                     {@code AIN}, {@code false} = run from {@code VCC} (manual)
     * @throws IOException on bus error
     */
    public void setPowerManagement(Boolean manualBackup) throws IOException {
        int value = 0x01;
        if (manualBackup != null) value |= 0x04 | (manualBackup ? 0x08 : 0x00);
        writeReg(REG_PWR_MGMT, value);
    }

    /**
     * Configure the trickle charger from {@code VCC} to {@code AIN} (power-management mode
     * only). Maximum current = (VCC − Vdiode − VAIN) / R.
     *
     * @param resistorKohm 3, 6 or 11; {@code null} turns the charger off
     * @param diode        add a series diode to the Schottky diode
     * @throws IllegalArgumentException for another resistor value (nothing is written)
     * @throws IOException on bus error
     */
    public void setTrickleCharger(Integer resistorKohm, boolean diode) throws IOException {
        if (resistorKohm == null) {
            writeReg(REG_TRICKLE, 0x00);
            return;
        }
        int value = switch (resistorKohm) {
            case 3 -> 0x08;
            case 6 -> 0x0A;
            case 11 -> 0x0B;
            default -> throw new IllegalArgumentException("resistorKohm must be 3, 6, 11 or null");
        };
        writeReg(REG_TRICKLE, value | (diode ? TRICKLE_DIODE : 0));
    }

    /**
     * Select the {@code D1} edge that sets {@code EIF1} ({@code EIP1}).
     *
     * @param rising {@code true} = rising edge, {@code false} = falling edge
     * @throws IOException on bus error
     */
    public void setDigitalInterruptPolarity(boolean rising) throws IOException {
        updateReg(REG_INT_POLARITY, POL_EIP1, rising ? POL_EIP1 : 0);
    }

    /**
     * Enable or disable the I²C bus timeout ({@code I2C_TIMEOUT_EN}).
     *
     * @param enabled {@code true} keeps the timeout (power-up default)
     * @throws IOException on bus error
     */
    public void setTimeout(boolean enabled) throws IOException {
        updateReg(REG_CONFIG2, CFG2_I2C_TIMEOUT, enabled ? CFG2_I2C_TIMEOUT : 0);
    }

    /**
     * Enter the 5 nA data-retention mode ({@code DATA_RETEN}=1, then {@code OSCONZ}=1). RAM and
     * registers are kept; the clock stops counting.
     *
     * @throws IOException on bus error
     */
    public void enterDataRetention() throws IOException {
        updateReg(REG_CONFIG2, 0, CFG2_DATA_RETEN);
        updateReg(REG_CONFIG1, 0, CFG1_OSCONZ);
    }

    /**
     * Leave data-retention mode ({@code DATA_RETEN}=0, then {@code OSCONZ}=0).
     *
     * @throws IOException on bus error
     */
    public void exitDataRetention() throws IOException {
        updateReg(REG_CONFIG2, CFG2_DATA_RETEN, 0);
        updateReg(REG_CONFIG1, CFG1_OSCONZ, 0);
    }

    /**
     * Read RAM bytes in one burst.
     *
     * @param address 0–63
     * @param length  1..64 − address
     * @return the RAM contents
     * @throws IllegalArgumentException if the range leaves the RAM
     * @throws IOException on bus error
     */
    public byte[] readRam(int address, int length) throws IOException {
        checkRange("address", address, 0, RAM_SIZE - 1);
        checkRange("length", length, 1, RAM_SIZE - address);
        return connection.read(REG_RAM + address, length);
    }

    /**
     * Write RAM bytes in one transaction.
     *
     * @param address 0–63
     * @param data    1..64 − address bytes
     * @throws IllegalArgumentException if the range leaves the RAM (nothing is written)
     * @throws IOException on bus error
     */
    public void writeRam(int address, byte[] data) throws IOException {
        checkRange("address", address, 0, RAM_SIZE - 1);
        checkRange("length", data.length, 1, RAM_SIZE - address);
        connection.write(REG_RAM + address, data);
    }

    /**
     * Read the chip revision.
     *
     * @return {@code REVID} ({@code RevID_reg} bits 7:4), 0x1 for the MAX31341B/C
     * @throws IOException on bus error
     */
    public int revision() throws IOException {
        return readReg(REG_REVID) >> 4;
    }

    /**
     * Subscribe to interrupts using {@code connection.intPin()} (falling edge on {@code INTA}
     * or {@code INTB}), or a 5&nbsp;ms polling thread if none is wired.
     *
     * @param callback called with the {@code Int_status_reg} flags when any is set
     * @throws IOException on bus error
     */
    public void onInterrupt(IntConsumer callback) throws IOException {
        onInterrupt(callback, connection.intPin());
    }

    /**
     * Subscribe to interrupts, overriding which {@link InputPin} delivers edges.
     *
     * @param callback called with the {@code Int_status_reg} flags when any is set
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
        }, "max31341-poll");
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
            // bus error; wait for the next edge/tick rather than propagating
        }
    }

    /**
     * Read (and thereby clear) {@code Int_status_reg}.
     *
     * @return every flag set since the flags were last reported ({@code SOURCE_*} /
     *         {@code STATUS_*} bits)
     * @throws IOException on bus error
     */
    public int pollInterrupt() throws IOException {
        return clearFlags();
    }

    /**
     * Enable interrupt sources ({@code Int_en_reg}) and set {@code INTCN}=1.
     *
     * @param source bitwise OR of {@code SOURCE_*} constants
     * @throws IllegalArgumentException if empty or unknown bits are set (nothing is written)
     * @throws IOException on bus error
     */
    public void enableInterrupt(int source) throws IOException {
        checkSource(source);
        updateReg(REG_INT_EN, 0, source);
        updateReg(REG_CONFIG1, 0, CFG1_INTCN);
    }

    /**
     * Disable interrupt sources (clear their {@code Int_en_reg} bits).
     *
     * @param source bitwise OR of {@code SOURCE_*} constants
     * @throws IllegalArgumentException if empty or unknown bits are set (nothing is written)
     * @throws IOException on bus error
     */
    public void disableInterrupt(int source) throws IOException {
        checkSource(source);
        updateReg(REG_INT_EN, source, 0);
    }
}
