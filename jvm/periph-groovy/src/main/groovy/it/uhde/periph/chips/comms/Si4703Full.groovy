package it.uhde.periph.chips.comms;

import groovy.transform.CompileStatic
import it.uhde.periph.connection.Connection;
import it.uhde.periph.connection.EdgeHandler;
import it.uhde.periph.connection.EdgeTrigger;
import it.uhde.periph.connection.InputPin;

import java.io.IOException;
import java.util.function.IntConsumer;

/**
 * Si4702/Si4703 — full driver. Extends {@link Si4703Minimal} with band and seek configuration,
 * soft mute, stereo blend, AGC, GPIO, RSSI and stereo status, RDS (Si4703), standby and the GPIO2
 * interrupt.
 */
@CompileStatic
public class Si4703Full extends Si4703Minimal {

    private IntConsumer callback;
    private InputPin edgePin;
    private EdgeHandler edgeHandler;
    private volatile boolean pollRunning;

    /** Construct and initialise; see {@link Si4703Minimal#Si4703Minimal(Connection, double, int, boolean)}. */
    public Si4703Full(Connection connection, double frequencyMhz, int volume, boolean crystalOscillator)
            throws IOException {
        super(connection, frequencyMhz, volume, crystalOscillator);
    }

    /** Construct with defaults (100.0 MHz, volume 8, no crystal). */
    public Si4703Full(Connection connection) throws IOException {
        this(connection, 100.0, 8, false);
    }

    /**
     * Select band, channel spacing, de-emphasis and the seek limit behaviour, then re-tune to the
     * current frequency limited to the new band.
     *
     * @param band BAND_*
     * @param space SPACE_*
     * @param deEmphasisUs 50 or 75 (microseconds)
     * @param seekWrap true to wrap around at the band limit, false to stop
     */
    public void configure(int band, int space, int deEmphasisUs, boolean seekWrap) throws IOException {
        if (band < 0 || band > 2 || space < 0 || space > 2 || (deEmphasisUs != 50 && deEmphasisUs != 75)) {
            throw new IllegalArgumentException("invalid band, space or de-emphasis");
        }
        checkActive();
        this.band = band;
        this.space = space;
        if (deEmphasisUs == 50) regs[2] |= DE;
        else regs[2] &= ~DE;
        regs[3] = (regs[3] & ~0x00F0) | (space << 4) | (band << 6);
        if (seekWrap) regs[0] &= ~SKMODE;
        else regs[0] |= SKMODE;
        writeRegs(3);
        double f = Math.min(Math.max(currentFreq, BASE_KHZ[band] / 1000.0), TOP_KHZ[band] / 1000.0);
        setFrequency(f);
    }

    /** Set the seek qualifiers: RSSI threshold 0-127, SNR 0 (off) to 7, impulse count 0 (off) to 15. */
    public void configureSeek(int threshold, int snr, int impulse) throws IOException {
        if (threshold < 0 || threshold > 127 || snr < 0 || snr > 7 || impulse < 0 || impulse > 15) {
            throw new IllegalArgumentException("seek qualifier out of range");
        }
        regs[3] = (regs[3] & 0x00FF) | (threshold << 8);
        regs[4] = (regs[4] & ~0x00FF) | (snr << 4) | impulse;
        writeRegs(4);
    }

    /** Force mono output (true) or allow stereo (false). */
    public void setMono(boolean enable) throws IOException {
        if (enable) regs[0] |= MONO;
        else regs[0] &= ~MONO;
        writeRegs(0);
    }

    /** Configure soft mute: enable, rate 0-3 and attenuation 0-3 (16, 14, 12, 10 dB). */
    public void setSoftmute(boolean enable, int rate, int attenuation) throws IOException {
        if (rate < 0 || rate > 3 || attenuation < 0 || attenuation > 3) {
            throw new IllegalArgumentException("rate and attenuation must be 0-3");
        }
        if (enable) regs[0] &= ~DSMUTE;
        else regs[0] |= DSMUTE;
        regs[4] = (regs[4] & 0x0FFF) | (rate << 14) | (attenuation << 12);
        writeRegs(4);
    }

    /** Lower the volume range by 30 dB (VOLEXT). */
    public void setExtendedVolumeRange(boolean enable) throws IOException {
        if (enable) regs[4] |= VOLEXT;
        else regs[4] &= ~VOLEXT;
        writeRegs(4);
    }

    /** Set the stereo/mono blend range (BLNDADJ), 0-3. */
    public void setStereoBlend(int range) throws IOException {
        if (range < 0 || range > 3) throw new IllegalArgumentException("range must be 0-3");
        regs[2] = (regs[2] & ~0x00C0) | (range << 6);
        writeRegs(2);
    }

    /** Enable (true, AGCD = 0) or disable the automatic gain control. */
    public void setAgc(boolean enable) throws IOException {
        if (enable) regs[2] &= ~AGCD;
        else regs[2] |= AGCD;
        writeRegs(2);
    }

    /**
     * Configure a general-purpose output. GPIO_FUNCTION is invalid on pin 1, and pin 3 is invalid
     * with the crystal oscillator.
     *
     * @param pin 1-3
     * @param mode GPIO_*
     */
    public void setGpio(int pin, int mode) throws IOException {
        if (pin < 1 || pin > 3 || mode < 0 || mode > 3 || (pin == 1 && mode == GPIO_FUNCTION)
                || (pin == 3 && crystal)) {
            throw new IllegalArgumentException("invalid GPIO pin or mode");
        }
        int shift = (pin - 1) * 2;
        regs[2] = (regs[2] & ~(3 << shift)) | (mode << shift);
        writeRegs(2);
    }

    private int status() throws IOException {
        checkActive();
        return readWords(1)[0];
    }

    /** RSSI in dBµV, 0-75. */
    public int signalStrength() throws IOException {
        return status() & 0xFF;
    }

    /** True if the station is received in stereo. */
    public boolean isStereo() throws IOException {
        return (status() & ST) != 0;
    }

    /** True if AFCRL is clear and RSSI is at least the seek threshold. */
    public boolean isStation() throws IOException {
        int s = status();
        return (s & AFCRL) == 0 && (s & 0xFF) >= (regs[3] >> 8);
    }

    /** True on a Si4703 (CHIPID.DEV = 9). */
    public boolean hasRds() {
        return device == 9;
    }

    /** Enable or disable the RDS decoder (verbose mode). Si4703 only. */
    public void enableRds(boolean enable) throws IOException {
        if (!hasRds()) throw new UnsupportedOperationException("Si4702 has no RDS");
        if (enable) {
            regs[2] |= RDS;
            regs[0] |= RDSM;
        } else {
            regs[2] &= ~RDS;
            regs[0] &= ~RDSM;
        }
        writeRegs(2);
    }

    /** True if the RDS decoder is synchronised (RDSS). */
    public boolean rdsSynchronized() throws IOException {
        return (status() & RDSS) != 0;
    }

    /** True if a new RDS group is ready (RDSR). */
    public boolean rdsReady() throws IOException {
        return (status() & RDSR) != 0;
    }

    /**
     * Read the four RDS blocks if a group is ready.
     *
     * @param maxErrors highest accepted block error level, 0-2
     * @return {@code {A, B, C, D}}, or {@code null} if none is ready or a block is too corrupt
     */
    public int[] readRdsGroup(int maxErrors) throws IOException {
        if (maxErrors < 0 || maxErrors > 2) throw new IllegalArgumentException("maxErrors must be 0-2");
        checkActive();
        int[] w = readWords(6);
        if ((w[0] & RDSR) == 0) return null;
        int[] levels = [(w[0] >> 9) & 3, (w[1] >> 14) & 3, (w[1] >> 12) & 3, (w[1] >> 10) & 3] as int[];
        for (int l : levels) if (l > maxErrors) return null;
        return [w[2], w[3], w[4], w[5]] as int[];
    }

    /** Read the tuned group with the default error tolerance (2). */
    public int[] readRdsGroup() throws IOException {
        return readRdsGroup(2);
    }

    private void writeAhiz(boolean enable) throws IOException {
        int[] w = readWords(14);
        int reg7 = enable ? (w[13] | AHIZEN) : (w[13] & ~AHIZEN);
        byte[] buf = new byte[12];
        for (int i = 0; i < 6; i++) {
            int v = i < 5 ? regs[i] : reg7;
            buf[i * 2] = (byte) (v >> 8);
            buf[i * 2 + 1] = (byte) (v & 0xFF);
        }
        connection.write(buf);
        ahiz = enable;
    }

    /**
     * Power down (true) or up (false) and re-tune. While in standby the tune, seek and status
     * calls throw {@link IllegalStateException}.
     *
     * @param audioHighImpedance hold the audio outputs at VIO/2 while powered down
     */
    public void standby(boolean enable, boolean audioHighImpedance) throws IOException {
        if (enable) {
            if (standby) return;
            rdsBefore = (regs[2] & RDS) != 0;
            muteBefore = (regs[0] & DMUTE) == 0;
            regs[2] &= ~RDS;
            writeRegs(2);
            if (audioHighImpedance) writeAhiz(true);
            regs[0] = (regs[0] & ~DMUTE) | ENABLE | DISABLE;
            writeRegs(0);
            sleepMs(2);
            regs[0] &= ~(ENABLE | DISABLE);
            standby = true;
            return;
        }
        if (!standby) return;
        if (ahiz) writeAhiz(false);
        if (!muteBefore) regs[0] |= DMUTE;
        regs[0] |= ENABLE;
        regs[0] &= ~DISABLE;
        writeRegs(0);
        sleepMs(110);
        standby = false;
        if (rdsBefore) {
            regs[2] |= RDS;
            writeRegs(2);
        }
        setFrequency(currentFreq);
    }

    /** @return {@code {device, revision, firmware}} from CHIPID (device 1 = Si4702, 9 = Si4703) */
    public int[] partInfo() {
        return [device, revision, firmware] as int[];
    }

    /** Enable interrupt sources ({@code SOURCE_*} bits) on GPIO2. */
    public void enableInterrupt(int source) throws IOException {
        if ((source & SOURCE_RDS_READY) != 0) regs[2] |= RDSIEN;
        if ((source & SOURCE_SEEK_TUNE_COMPLETE) != 0) regs[2] |= STCIEN;
        regs[2] = (regs[2] & ~0x000C) | (GPIO_FUNCTION << 2);
        writeRegs(2);
    }

    /** Disable interrupt sources; GPIO2 returns to high impedance when none remain. */
    public void disableInterrupt(int source) throws IOException {
        if ((source & SOURCE_RDS_READY) != 0) regs[2] &= ~RDSIEN;
        if ((source & SOURCE_SEEK_TUNE_COMPLETE) != 0) regs[2] &= ~STCIEN;
        if ((regs[2] & (RDSIEN | STCIEN)) == 0) regs[2] &= ~0x000C;
        writeRegs(2);
    }

    /** Pending interrupt sources ({@code SOURCE_*} bits) from RDSR and STC. */
    public int pollInterrupt() throws IOException {
        int w = readWords(1)[0];
        return ((w & RDSR) != 0 ? SOURCE_RDS_READY : 0) | ((w & STC) != 0 ? SOURCE_SEEK_TUNE_COMPLETE : 0);
    }

    /**
     * Subscribe to GPIO2 pulses: a falling edge on {@code connection.intPin()}; without one, a
     * 20 ms polling thread. Call {@link #enableInterrupt(int)} first.
     *
     * @param callback receives the pending {@code SOURCE_*} bits
     */
    public synchronized void onInterrupt(IntConsumer callback) {
        offInterrupt();
        this.callback = callback;
        InputPin pin = connection.intPin();
        if (pin != null) {
            edgePin = pin;
            edgeHandler = this::dispatch;
            pin.onEdge(edgeHandler, EdgeTrigger.FALLING);
            return;
        }
        pollRunning = true;
        Thread t = new Thread(() -> {
            while (pollRunning) {
                dispatch();
                sleepMs(20);
            }
        }, "si4703-poll");
        t.setDaemon(true);
        t.start();
    }

    /** Remove the subscription made by {@link #onInterrupt(IntConsumer)}. */
    public synchronized void offInterrupt() {
        if (edgePin != null && edgeHandler != null) edgePin.offEdge(edgeHandler);
        edgePin = null;
        edgeHandler = null;
        pollRunning = false;
        callback = null;
    }

    private void dispatch() {
        IntConsumer cb = callback;
        if (cb == null) return;
        try {
            int s = pollInterrupt();
            if (s != 0) cb.accept(s);
        } catch (IOException e) {
            // bus error inside an interrupt context: drop this event
        }
    }
}
