package it.uhde.periph.chips.comms

import groovy.transform.CompileStatic
import it.uhde.periph.connection.Connection;
import it.uhde.periph.connection.InputPin;
import it.uhde.periph.connection.OutputPin;

import java.io.IOException;
import java.util.Arrays;

/**
 * SX1272 LoRa transceiver (860–1020 MHz) — minimal interface.
 *
 * <p>The register map differs from the SX1276 ({@code Rfm95Minimal}): the bandwidth sits in
 * {@code RegModemConfig1[7:6]}, there is no {@code RegModemConfig3}, {@code RegPaDac} is at 0x5A and
 * the RSSI offset is −139 dB. Owns all register-level logic; {@link SX1272Full} re-exposes the
 * Full-only operations (declared {@code protected} here) as {@code public}.</p>
 *
 * <p>Default configuration: SF7, 125 kHz, coding rate 4/5, explicit header, CRC on, preamble 8
 * symbols, sync word 0x12, +17 dBm on PA_BOOST (or +14 dBm on RFO), AGC on.</p>
 *
 * <p><b>Regulation:</b> the default +17 dBm exceeds the limit of some bands (14 dBm ERP in most of
 * the EU 863–870 MHz band); the caller is responsible for transmit power and duty cycle.</p>
 */
@CompileStatic
public class SX1272Minimal {

    static final int REG_FIFO            = 0x00;
    static final int REG_OP_MODE         = 0x01;
    static final int REG_FRF_MSB         = 0x06;
    static final int REG_FRF_MID         = 0x07;
    static final int REG_FRF_LSB         = 0x08;
    static final int REG_PA_CONFIG       = 0x09;
    static final int REG_OCP             = 0x0B;
    static final int REG_LNA             = 0x0C;
    static final int REG_FIFO_ADDR_PTR   = 0x0D;
    static final int REG_FIFO_TX_BASE    = 0x0E;
    static final int REG_FIFO_RX_BASE    = 0x0F;
    static final int REG_FIFO_RX_CURRENT = 0x10;
    static final int REG_IRQ_FLAGS_MASK  = 0x11;
    static final int REG_IRQ_FLAGS       = 0x12;
    static final int REG_RX_NB_BYTES     = 0x13;
    static final int REG_PKT_SNR         = 0x19;
    static final int REG_PKT_RSSI        = 0x1A;
    static final int REG_RSSI            = 0x1B;
    static final int REG_MODEM_CONFIG_1  = 0x1D;
    static final int REG_MODEM_CONFIG_2  = 0x1E;
    static final int REG_SYMB_TIMEOUT    = 0x1F;
    static final int REG_PREAMBLE_MSB    = 0x20;
    static final int REG_PREAMBLE_LSB    = 0x21;
    static final int REG_PAYLOAD_LENGTH  = 0x22;
    static final int REG_MAX_PAYLOAD_LEN = 0x23;
    static final int REG_HOP_PERIOD      = 0x24;
    static final int REG_DETECT_OPTIMIZE = 0x31;
    static final int REG_INVERT_IQ       = 0x33;
    static final int REG_DETECT_THRESH   = 0x37;
    static final int REG_SYNC_WORD       = 0x39;
    static final int REG_INVERT_IQ2      = 0x3B;
    static final int REG_DIO_MAPPING_1   = 0x40;
    static final int REG_VERSION         = 0x42;
    static final int REG_PA_DAC          = 0x5A;

    static final int EXPECTED_VERSION = 0x22;
    static final long FXOSC = 32_000_000L;

    static final int LORA           = 0x80;
    static final int MODE_SLEEP     = 0x00;
    static final int MODE_STANDBY   = 0x01;
    static final int MODE_TX        = 0x03;
    static final int MODE_RX_CONT   = 0x05;
    static final int MODE_RX_SINGLE = 0x06;
    static final int MODE_CAD       = 0x07;

    static final int DIO0_RX_DONE  = 0x00;
    static final int DIO0_TX_DONE  = 0x40;
    static final int DIO0_CAD_DONE = 0x80;

    /** Lowest carrier frequency in Hz. */
    public static final long FREQ_MIN_HZ = 860_000_000L;
    /** Highest carrier frequency in Hz. */
    public static final long FREQ_MAX_HZ = 1_020_000_000L;

    /** RegIrqFlags bit: receive timeout. */
    public static final int SOURCE_RX_TIMEOUT = 0x80;
    /** RegIrqFlags bit: packet received. */
    public static final int SOURCE_RX_DONE = 0x40;
    /** RegIrqFlags bit: payload CRC error. */
    public static final int SOURCE_PAYLOAD_CRC_ERROR = 0x20;
    /** RegIrqFlags bit: valid header received. */
    public static final int SOURCE_VALID_HEADER = 0x10;
    /** RegIrqFlags bit: transmission done. */
    public static final int SOURCE_TX_DONE = 0x08;
    /** RegIrqFlags bit: channel activity detection done. */
    public static final int SOURCE_CAD_DONE = 0x04;
    /** RegIrqFlags bit: FHSS channel change. */
    public static final int SOURCE_FHSS_CHANGE_CHANNEL = 0x02;
    /** RegIrqFlags bit: channel activity detected. */
    public static final int SOURCE_CAD_DETECTED = 0x01;

    protected final Connection connection;
    protected final OutputPin resetPin;
    private final int maxSf;

    protected long frequencyHz;
    protected boolean paBoost;
    protected int sf;
    protected int bwCode;
    protected int bwKhz;
    protected int crCode;
    protected boolean crcOn;
    protected int implicitLength;
    protected int preamble;
    protected int symbTimeout;
    protected int ldro;
    protected boolean rxPending;

    /**
     * Create the driver, run the init sequence and check {@code RegVersion}.
     *
     * @param connection  configured SPI connection (mode 0, at most 10 MHz); the driver sets the
     *                    write bit itself
     * @param frequencyHz carrier frequency in Hz (860 MHz to 1020 MHz)
     * @param paBoost     true if the antenna is wired to PA_BOOST, false for RFO
     * @throws IllegalArgumentException if {@code frequencyHz} is out of range
     * @throws IOException              if {@code RegVersion} is not 0x22 or the bus fails
     */
    public SX1272Minimal(Connection connection, long frequencyHz, boolean paBoost) throws IOException {
        this(connection, frequencyHz, paBoost, 12, null);
    }

    SX1272Minimal(Connection connection, long frequencyHz, boolean paBoost, int maxSf, OutputPin resetPin) throws IOException {
        checkFrequency(frequencyHz);
        this.connection = connection;
        this.frequencyHz = frequencyHz;
        this.paBoost = paBoost;
        this.maxSf = maxSf;
        this.resetPin = resetPin;
        if (resetPin != null) {
            pulseReset();
        } else {
            sleepMs(10);
        }
        initRegisters();
    }

    static void checkFrequency(long frequencyHz) {
        if (frequencyHz < FREQ_MIN_HZ || frequencyHz > FREQ_MAX_HZ) {
            throw new IllegalArgumentException(
                "frequencyHz " + frequencyHz + " out of range [" + FREQ_MIN_HZ + ", " + FREQ_MAX_HZ + "]");
        }
    }

    static void sleepMs(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    protected void writeReg(int reg, int value) throws IOException {
        connection.write(new byte[] { (byte) (reg | 0x80), (byte) (value & 0xFF) });
    }

    protected int readReg(int reg) throws IOException {
        return connection.writeRead(new byte[] { (byte) (reg & 0x7F) }, 1)[0] & 0xFF;
    }

    protected void pulseReset() throws IOException {
        resetPin.set(true);
        sleepMs(1);
        resetPin.set(false);
        sleepMs(5);
    }

    protected void initRegisters() throws IOException {
        int version = readReg(REG_VERSION);
        if (version != EXPECTED_VERSION) {
            throw new IOException(String.format(
                "SX1272 version mismatch: expected 0x%02X, got 0x%02X", EXPECTED_VERSION, version));
        }
        writeReg(REG_OP_MODE, 0x00);
        writeReg(REG_OP_MODE, LORA | MODE_SLEEP);
        writeFrequency(frequencyHz);
        writeReg(REG_FIFO_TX_BASE, 0x00);
        writeReg(REG_FIFO_RX_BASE, 0x00);
        writeReg(REG_LNA, 0x23);

        sf = 7;
        bwCode = 0;
        bwKhz = 125;
        crCode = 1;
        crcOn = true;
        implicitLength = 0;
        preamble = 8;
        symbTimeout = 0x64;
        ldro = 0;
        writeModemConfig();
        writeReg(REG_SYMB_TIMEOUT, symbTimeout & 0xFF);
        writeReg(REG_PREAMBLE_MSB, 0x00);
        writeReg(REG_PREAMBLE_LSB, 0x08);
        writeReg(REG_PAYLOAD_LENGTH, 0x01);
        writeReg(REG_MAX_PAYLOAD_LEN, 0xFF);
        writeReg(REG_HOP_PERIOD, 0x00);
        writeReg(REG_SYNC_WORD, 0x12);
        int detect = readReg(REG_DETECT_OPTIMIZE);
        writeReg(REG_DETECT_OPTIMIZE, (detect & 0x78) | 0x03);
        writeReg(REG_DETECT_THRESH, 0x0A);
        writeReg(REG_INVERT_IQ, 0x27);
        writeReg(REG_INVERT_IQ2, 0x1D);
        if (paBoost) {
            writeTxPower(17, true);
        } else {
            writeTxPower(14, false);
        }
        writeReg(REG_IRQ_FLAGS_MASK, 0x00);
        writeReg(REG_IRQ_FLAGS, 0xFF);
        writeReg(REG_OP_MODE, LORA | MODE_STANDBY);
    }

    private void writeModemConfig() throws IOException {
        writeReg(REG_MODEM_CONFIG_1,
            (bwCode << 6) | (crCode << 3) | (implicitLength != 0 ? 0x04 : 0x00) | (crcOn ? 0x02 : 0x00) | ldro);
        writeReg(REG_MODEM_CONFIG_2, (sf << 4) | 0x04 | ((symbTimeout >> 8) & 0x03));
    }

    private void writeFrequency(long hz) throws IOException {
        long frf = (hz * 524_288L + FXOSC.intdiv(2)).intdiv(FXOSC);
        writeReg(REG_FRF_MSB, (int) ((frf >> 16) & 0xFF));
        writeReg(REG_FRF_MID, (int) ((frf >> 8) & 0xFF));
        writeReg(REG_FRF_LSB, (int) (frf & 0xFF));
    }

    protected void setFrequency(long hz) throws IOException {
        checkFrequency(hz);
        standby();
        writeFrequency(hz);
        frequencyHz = hz;
    }

    private void writeTxPower(int powerDbm, boolean boost) throws IOException {
        if (boost) {
            if (powerDbm >= 20) {
                writeReg(REG_PA_DAC, 0x87);
                writeReg(REG_OCP, 0x3B);
                writeReg(REG_PA_CONFIG, 0x8F);
            } else {
                int p = Math.max(2, Math.min(17, powerDbm));
                writeReg(REG_PA_DAC, 0x84);
                writeReg(REG_OCP, 0x2B);
                writeReg(REG_PA_CONFIG, 0x80 | (p - 2));
            }
        } else {
            int p = Math.max(-1, Math.min(14, powerDbm));
            writeReg(REG_PA_DAC, 0x84);
            writeReg(REG_OCP, 0x2B);
            writeReg(REG_PA_CONFIG, p + 1);
        }
    }

    protected void setTxPower(int powerDbm, Boolean boost) throws IOException {
        boolean pin = boost == null ? paBoost : boost;
        writeTxPower(powerDbm, pin);
        paBoost = pin;
    }

    protected void configure(int spreading, int bandwidthKhz, int codingRate, boolean crc, int implicitLen) throws IOException {
        int code;
        switch (bandwidthKhz) {
            case 125: code = 0; break;
            case 250: code = 1; break;
            case 500: code = 2; break;
            default: throw new IllegalArgumentException("bandwidthKhz must be 125, 250 or 500");
        }
        if (spreading < 6 || spreading > maxSf) {
            throw new IllegalArgumentException("sf " + spreading + " out of range [6, " + maxSf + "]");
        }
        if (codingRate < 5 || codingRate > 8) {
            throw new IllegalArgumentException("codingRate must be in [5, 8]");
        }
        if (implicitLen < 0 || implicitLen > 255) {
            throw new IllegalArgumentException("implicitLength must be in [0, 255]");
        }
        if (spreading == 6 && implicitLen == 0) {
            throw new IllegalArgumentException("SF6 requires implicit header (implicitLength > 0)");
        }
        standby();
        sf = spreading;
        bwCode = code;
        bwKhz = bandwidthKhz;
        crCode = codingRate - 4;
        crcOn = crc;
        implicitLength = implicitLen;
        ldro = (1 << spreading) >= 16 * bandwidthKhz ? 1 : 0;
        writeModemConfig();
        int detect = readReg(REG_DETECT_OPTIMIZE);
        if (spreading == 6) {
            writeReg(REG_DETECT_OPTIMIZE, (detect & 0x78) | 0x05);
            writeReg(REG_DETECT_THRESH, 0x0C);
        } else {
            writeReg(REG_DETECT_OPTIMIZE, (detect & 0x78) | 0x03);
            writeReg(REG_DETECT_THRESH, 0x0A);
        }
        if (implicitLen != 0) {
            writeReg(REG_PAYLOAD_LENGTH, implicitLen);
        }
    }

    protected void setPreambleLength(int symbols) throws IOException {
        if (symbols < 6 || symbols > 65535) {
            throw new IllegalArgumentException("symbols must be in [6, 65535]");
        }
        writeReg(REG_PREAMBLE_MSB, (symbols >> 8) & 0xFF);
        writeReg(REG_PREAMBLE_LSB, symbols & 0xFF);
        preamble = symbols;
    }

    protected void setSyncWord(int syncWord) throws IOException {
        writeReg(REG_SYNC_WORD, syncWord);
    }

    protected void setInvertIq(boolean rx, boolean tx) throws IOException {
        writeReg(REG_INVERT_IQ, 0x26 | (tx ? 0x00 : 0x01) | (rx ? 0x40 : 0x00));
        writeReg(REG_INVERT_IQ2, (rx || tx) ? 0x19 : 0x1D);
    }

    private double symbolTimeS() {
        return (double) (1L << sf) / (bwKhz * 1000.0);
    }

    protected double timeOnAir(int length) {
        int ih = implicitLength != 0 ? 1 : 0;
        int crc = crcOn ? 1 : 0;
        int num = 8 * length - 4 * sf + 28 + 16 * crc - 20 * ih;
        int den = 4 * (sf - 2 * ldro);
        int blocks = num > 0 ? (num + den - 1).intdiv(den) : 0;
        int nPay = 8 + blocks * (crCode + 4);
        return (preamble + 4.25 + nPay) * symbolTimeS();
    }

    protected void standby() throws IOException {
        writeReg(REG_OP_MODE, LORA | MODE_STANDBY);
    }

    protected void sleep() throws IOException {
        writeReg(REG_OP_MODE, LORA | MODE_SLEEP);
    }

    protected int version() throws IOException {
        return readReg(REG_VERSION);
    }

    private void startOperation(int dio0) throws IOException {
        standby();
        writeReg(REG_IRQ_FLAGS, 0xFF);
        writeReg(REG_DIO_MAPPING_1, dio0);
        rxPending = false;
    }

    /**
     * Transmit one packet and wait for it to leave the antenna.
     *
     * @param data payload, 1–255 bytes (exactly {@code implicitLength} bytes in implicit header mode)
     * @throws IllegalArgumentException if the length is not allowed
     * @throws IOException              if TxDone does not arrive within 2 × time on air + 100 ms
     */
    public void send(byte[] data) throws IOException {
        int n = data.length;
        if (n < 1 || n > 255) {
            throw new IllegalArgumentException("payload length " + n + " not in 1..255");
        }
        if (implicitLength != 0 && n != implicitLength) {
            throw new IllegalArgumentException("implicit header mode needs exactly " + implicitLength + " bytes");
        }
        startOperation(DIO0_TX_DONE);
        writeReg(REG_FIFO_ADDR_PTR, 0x00);
        byte[] frame = new byte[n + 1];
        frame[0] = (byte) (REG_FIFO | 0x80);
        System.arraycopy(data, 0, frame, 1, n);
        connection.write(frame);
        writeReg(REG_PAYLOAD_LENGTH, n);
        writeReg(REG_OP_MODE, LORA | MODE_TX);

        long limit = (long) (2000.0 * timeOnAir(n)) + 100;
        long start = System.nanoTime();
        while (true) {
            if ((readReg(REG_IRQ_FLAGS) & SOURCE_TX_DONE) != 0) {
                break;
            }
            if (elapsedMs(start) > limit) {
                standby();
                throw new IOException("SX1272 TX timeout");
            }
            sleepMs(1);
        }
        writeReg(REG_IRQ_FLAGS, SOURCE_TX_DONE);
        standby();
    }

    private static long elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos).intdiv(1_000_000L);
    }

    /**
     * Receive a single packet.
     *
     * @param timeoutMs receive timeout in milliseconds
     * @return the payload, or {@code null} on timeout or payload CRC error
     * @throws IOException on a bus error
     */
    public byte[] receive(int timeoutMs) throws IOException {
        return receiveInternal(timeoutMs, null);
    }

    protected byte[] receiveInternal(int timeoutMs, InputPin pin) throws IOException {
        startOperation(DIO0_RX_DONE);
        int symbols = (int) Math.ceil(timeoutMs / 1000.0 / symbolTimeS());
        symbols = Math.max(4, Math.min(1023, symbols));
        symbTimeout = symbols;
        writeReg(REG_MODEM_CONFIG_2, (sf << 4) | 0x04 | ((symbols >> 8) & 0x03));
        writeReg(REG_SYMB_TIMEOUT, symbols & 0xFF);
        writeReg(REG_FIFO_ADDR_PTR, 0x00);
        if (implicitLength != 0) {
            writeReg(REG_PAYLOAD_LENGTH, implicitLength);
        }
        writeReg(REG_OP_MODE, LORA | MODE_RX_SINGLE);

        long guard = timeoutMs + (long) (1000.0 * timeOnAir(255)) + 1;
        long start = System.nanoTime();
        while (true) {
            int flags = readReg(REG_IRQ_FLAGS);
            if (pin != null && !pin.isHigh()) {
                flags &= SOURCE_RX_TIMEOUT;
            }
            if ((flags & SOURCE_RX_DONE) != 0) {
                writeReg(REG_IRQ_FLAGS, 0xFF);
                if ((flags & SOURCE_PAYLOAD_CRC_ERROR) != 0) {
                    return null;
                }
                return readPayload();
            }
            if ((flags & SOURCE_RX_TIMEOUT) != 0) {
                writeReg(REG_IRQ_FLAGS, SOURCE_RX_TIMEOUT);
                if (elapsedMs(start) >= timeoutMs) {
                    return null;
                }
                writeReg(REG_FIFO_ADDR_PTR, 0x00);
                writeReg(REG_OP_MODE, LORA | MODE_RX_SINGLE);
            }
            if (elapsedMs(start) > guard) {
                standby();
                return null;
            }
            sleepMs(1);
        }
    }

    private byte[] readPayload() throws IOException {
        int current = readReg(REG_FIFO_RX_CURRENT);
        writeReg(REG_FIFO_ADDR_PTR, current);
        int n = readReg(REG_RX_NB_BYTES);
        if (n == 0) {
            return new byte[0];
        }
        return Arrays.copyOf(connection.writeRead(new byte[] { (byte) (REG_FIFO & 0x7F) }, n), n);
    }

    protected void receiveContinuous() throws IOException {
        startOperation(DIO0_RX_DONE);
        writeReg(REG_FIFO_ADDR_PTR, 0x00);
        if (implicitLength != 0) {
            writeReg(REG_PAYLOAD_LENGTH, implicitLength);
        }
        writeReg(REG_OP_MODE, LORA | MODE_RX_CONT);
    }

    protected byte[] readPacket() throws IOException {
        int flags = readReg(REG_IRQ_FLAGS);
        if ((flags & SOURCE_RX_DONE) == 0 && !rxPending) {
            return null;
        }
        rxPending = false;
        if (flags != 0) {
            writeReg(REG_IRQ_FLAGS, flags);
        }
        if ((flags & SOURCE_PAYLOAD_CRC_ERROR) != 0) {
            return null;
        }
        return readPayload();
    }

    protected void stopReceive() throws IOException {
        standby();
    }

    protected boolean channelActive() throws IOException {
        startOperation(DIO0_CAD_DONE);
        writeReg(REG_OP_MODE, LORA | MODE_CAD);
        long limit = 100 + (long) (8000.0 * symbolTimeS());
        long start = System.nanoTime();
        int flags;
        while (true) {
            flags = readReg(REG_IRQ_FLAGS);
            if ((flags & SOURCE_CAD_DONE) != 0) {
                break;
            }
            if (elapsedMs(start) > limit) {
                standby();
                throw new IOException("SX1272 CAD timeout");
            }
            sleepMs(1);
        }
        writeReg(REG_IRQ_FLAGS, SOURCE_CAD_DONE | SOURCE_CAD_DETECTED);
        standby();
        return (flags & SOURCE_CAD_DETECTED) != 0;
    }

    protected float rssi() throws IOException {
        return -139.0f + readReg(REG_RSSI);
    }

    protected float lastPacketSnr() throws IOException {
        return (byte) readReg(REG_PKT_SNR) / 4.0f;
    }

    protected float lastPacketRssi() throws IOException {
        int raw = readReg(REG_PKT_RSSI);
        float snr = lastPacketSnr();
        return snr < 0 ? -139.0f + raw + snr : -139.0f + raw;
    }

    protected int pollInterrupt() throws IOException {
        int flags = readReg(REG_IRQ_FLAGS);
        if (flags != 0) {
            writeReg(REG_IRQ_FLAGS, flags);
        }
        if ((flags & SOURCE_RX_DONE) != 0 && (flags & SOURCE_PAYLOAD_CRC_ERROR) == 0) {
            rxPending = true;
        }
        return flags;
    }
}
