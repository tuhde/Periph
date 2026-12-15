package it.uhde.periph.chips.comms;

import groovy.transform.CompileStatic
import it.uhde.periph.connection.Connection;
import it.uhde.periph.connection.OutputPin;

import java.io.IOException;

/**
 * Si4702/Si4703 — single-chip FM stereo radio tuner with I²C interface (minimal driver).
 *
 * <p>One driver serves both parts: the Si4703 adds an RDS decoder. Tunes to a station, adjusts
 * volume, mutes, and seeks the next station. The chip has no register-pointer byte: writes
 * always start at register 0x02 and reads at 0x0A (wrapping from 0x0F to 0x00). The driver
 * keeps a shadow of registers 0x02-0x07 and resends 0x02 upward on every change; register 0x07
 * is only written during the crystal start-up and in standby.
 *
 * <p>The chip must be reset into 2-wire mode since power-on (see {@link #reset2wire}). The
 * constructor runs the initialization sequence (about 0.3 s, 0.9 s with the crystal oscillator).
 * The 3-wire interface is not SPI compatible and is not supported.
 *
 * <p>Fixed I²C address: 0x10.
 */
@CompileStatic
public class Si4703Minimal {

    public static final int BAND_US_EUROPE = 0;
    public static final int BAND_JAPAN_WIDE = 1;
    public static final int BAND_JAPAN = 2;

    public static final int SPACE_200K = 0;
    public static final int SPACE_100K = 1;
    public static final int SPACE_50K = 2;

    public static final int GPIO_HIGH_Z = 0;
    public static final int GPIO_FUNCTION = 1;
    public static final int GPIO_LOW = 2;
    public static final int GPIO_HIGH = 3;

    public static final int SOURCE_RDS_READY = 0x01;
    public static final int SOURCE_SEEK_TUNE_COMPLETE = 0x02;

    protected static final int[] BASE_KHZ = [87500, 76000, 76000] as int[];
    protected static final int[] TOP_KHZ = [108000, 108000, 90000] as int[];
    protected static final int[] SPACE_KHZ = [200, 100, 50] as int[];

    protected static final int DEVICE_ID = 0x1242;

    protected static final int DSMUTE = 0x8000;
    protected static final int DMUTE = 0x4000;
    protected static final int MONO = 0x2000;
    protected static final int RDSM = 0x0800;
    protected static final int SKMODE = 0x0400;
    protected static final int SEEKUP = 0x0200;
    protected static final int SEEK = 0x0100;
    protected static final int DISABLE = 0x0040;
    protected static final int ENABLE = 0x0001;
    protected static final int TUNE = 0x8000;
    protected static final int RDSIEN = 0x8000;
    protected static final int STCIEN = 0x4000;
    protected static final int RDS = 0x1000;
    protected static final int DE = 0x0800;
    protected static final int AGCD = 0x0400;
    protected static final int VOLEXT = 0x0100;
    protected static final int AHIZEN = 0x4000;
    protected static final int RDSR = 0x8000;
    protected static final int STC = 0x4000;
    protected static final int SFBL = 0x2000;
    protected static final int AFCRL = 0x1000;
    protected static final int RDSS = 0x0800;
    protected static final int ST = 0x0100;

    protected final Connection connection;
    /** Shadow of registers 0x02-0x07. */
    protected final int[] regs = new int[6];
    protected int band = BAND_US_EUROPE;
    protected int space = SPACE_100K;
    protected final boolean crystal;
    protected boolean standby;
    protected boolean ahiz;
    protected boolean rdsBefore;
    protected boolean muteBefore;
    protected double currentFreq;
    protected int device;
    protected int revision;
    protected int firmware;

    /**
     * Reset the chip into 2-wire mode. Call it before creating the I²C bus.
     *
     * <p>With {@code sdio} (datasheet method 1) SDIO is held low during the rising edge of RST;
     * SEN must be high. Pass {@code null} for {@code sdio} (method 2) when the board straps GPIO1
     * and GPIO3 high; only RST is pulsed. The caller releases SDIO afterwards.
     *
     * @param rst  RST output pin
     * @param sdio SDIO output pin, or {@code null}
     */
    public static void reset2wire(OutputPin rst, OutputPin sdio) {
        if (sdio != null) sdio.set(false);
        rst.set(false);
        sleepMs(1);
        rst.set(true);
        sleepMs(1);
    }

    /**
     * Construct the driver, run the initialization sequence and tune to the initial frequency.
     *
     * @param connection I²C connection bound to address 0x10
     * @param frequencyMhz initial frequency in MHz
     * @param volume initial volume, 0 (mute) to 15
     * @param crystalOscillator true if a 32.768 kHz crystal sits on RCLK and GPIO3
     * @throws IOException on I²C error, or if the chip is not found
     */
    public Si4703Minimal(Connection connection, double frequencyMhz, int volume, boolean crystalOscillator)
            throws IOException {
        if (volume < 0 || volume > 15) throw new IllegalArgumentException("volume must be 0-15");
        this.connection = connection;
        this.crystal = crystalOscillator;
        checkFrequency(frequencyMhz);
        int[] w = readWords(16);
        if (w[6] != DEVICE_ID) {
            throw new IOException(String.format("Si4703 not found (DEVICEID 0x%04X)", w[6]));
        }
        System.arraycopy(w, 8, regs, 0, 6);
        if (crystal) {
            regs[5] = 0x8100;
            writeRegs(5);
            sleepMs(500);
        }
        regs[0] = DMUTE | SKMODE | ENABLE;
        writeRegs(0);
        sleepMs(110);
        w = readWords(16);
        device = (w[7] >> 6) & 0x0F;
        revision = (w[7] >> 10) & 0x3F;
        firmware = w[7] & 0x3F;

        regs[2] = DE;
        regs[3] = (0x19 << 8) | (SPACE_100K << 4) | volume;
        regs[4] = (4 << 4) | 8;
        writeRegs(4);
        setFrequency(frequencyMhz);
    }

    /** Construct with defaults (100.0 MHz, volume 8, no crystal). */
    public Si4703Minimal(Connection connection) throws IOException {
        this(connection, 100.0, 8, false);
    }

    protected static void sleepMs(int ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    protected void writeRegs(int last) throws IOException {
        byte[] buf = new byte[(last + 1) * 2];
        for (int i = 0; i <= last; i++) {
            buf[i * 2] = (byte) (regs[i] >> 8);
            buf[i * 2 + 1] = (byte) (regs[i] & 0xFF);
        }
        connection.write(buf);
    }

    protected int[] readWords(int count) throws IOException {
        byte[] buf = connection.read(count * 2);
        int[] words = new int[count];
        for (int i = 0; i < count; i++) {
            words[i] = ((buf[i * 2] & 0xFF) << 8) | (buf[i * 2 + 1] & 0xFF);
        }
        return words;
    }

    protected void checkActive() {
        if (standby) throw new IllegalStateException("chip is in standby");
    }

    protected void checkFrequency(double frequencyMhz) {
        long khz = (long) Math.floor(frequencyMhz * 1000.0d + 0.5d);
        if (khz < BASE_KHZ[band] || khz > TOP_KHZ[band]) {
            throw new IllegalArgumentException("frequency out of band: " + frequencyMhz);
        }
    }

    protected int chanFor(double frequencyMhz) {
        long khz = (long) Math.floor(frequencyMhz * 1000.0d + 0.5d);
        return (int) Math.round((khz - BASE_KHZ[band]) / (double) SPACE_KHZ[space]);
    }

    protected double chanToFreq(int chan) {
        return (BASE_KHZ[band] + chan * (double) SPACE_KHZ[space]) / 1000.0;
    }

    /** Poll STATUSRSSI until STC equals {@code set}; returns the two status words. */
    protected int[] waitStc(boolean set, int pollMs, int timeoutMs) throws IOException {
        int elapsed = 0;
        while (true) {
            int[] status = readWords(2);
            if (((status[0] & STC) != 0) == set) return status;
            if (elapsed >= timeoutMs) throw new IOException("timeout waiting for STC");
            sleepMs(pollMs);
            elapsed += pollMs;
        }
    }

    /**
     * Tune to the nearest channel, blocking until the tune completes.
     *
     * @param frequencyMhz target frequency in MHz
     * @throws IllegalArgumentException outside the band
     * @throws IllegalStateException in standby
     * @throws IOException on I²C error or timeout
     */
    public void setFrequency(double frequencyMhz) throws IOException {
        checkActive();
        checkFrequency(frequencyMhz);
        regs[1] = TUNE | chanFor(frequencyMhz);
        writeRegs(1);
        sleepMs(60);
        IOException failure = null;
        try {
            waitStc(true, 10, 500);
        } catch (IOException e) {
            failure = e;
        }
        regs[1] &= ~TUNE;
        writeRegs(1);
        if (failure != null) throw failure;
        waitStc(false, 10, 100);
        currentFreq = frequencyMhz;
    }

    /** Read the tuned frequency from READCHAN, in MHz. */
    public double frequency() throws IOException {
        checkActive();
        return chanToFreq(readWords(2)[1] & 0x03FF);
    }

    /** Set the output volume, 0 (mute) to 15. */
    public void setVolume(int level) throws IOException {
        if (level < 0 || level > 15) throw new IllegalArgumentException("volume must be 0-15");
        regs[3] = (regs[3] & ~0x000F) | level;
        writeRegs(3);
    }

    /** Mute (true, DMUTE = 0) or unmute (false) the audio output. */
    public void mute(boolean enable) throws IOException {
        if (enable) regs[0] &= ~DMUTE;
        else regs[0] |= DMUTE;
        writeRegs(0);
    }

    /**
     * Seek to the next station, blocking until the seek completes.
     *
     * @param up true to seek upward
     * @return the new frequency in MHz, or {@code null} if the seek hit the band limit
     * @throws IOException on I²C error or timeout
     */
    public Double seek(boolean up) throws IOException {
        checkActive();
        if (up) regs[0] |= SEEKUP;
        else regs[0] &= ~SEEKUP;
        regs[0] |= SEEK;
        writeRegs(0);
        int channels = ((TOP_KHZ[band] - BASE_KHZ[band]).intdiv(SPACE_KHZ[space])) + 1;
        int[] status;
        IOException failure = null;
        status = null;
        try {
            status = waitStc(true, crystal ? 200 : 50, 60 * channels + 1000);
        } catch (IOException e) {
            failure = e;
        }
        regs[0] &= ~SEEK;
        writeRegs(0);
        if (failure != null) throw failure;
        waitStc(false, 10, 100);
        if ((status[0] & SFBL) != 0) return null;
        currentFreq = chanToFreq(status[1] & 0x03FF);
        return currentFreq;
    }
}
