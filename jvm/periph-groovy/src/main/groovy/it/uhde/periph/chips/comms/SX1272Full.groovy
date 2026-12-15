package it.uhde.periph.chips.comms

import groovy.transform.CompileStatic
import it.uhde.periph.connection.Connection;
import it.uhde.periph.connection.EdgeHandler;
import it.uhde.periph.connection.EdgeTrigger;
import it.uhde.periph.connection.InputPin;
import it.uhde.periph.connection.OutputPin;

import java.io.IOException;
import java.util.function.IntConsumer;

/**
 * SX1272 LoRa transceiver — full interface. Extends {@link SX1272Minimal} with hardware reset,
 * complete modem configuration, TX power, frequency, preamble, sync word, IQ inversion,
 * interrupt-driven and continuous receive, channel activity detection and link-quality readouts.
 *
 * <p>DIO0 is the connection's {@link Connection#intPin()} (active high); RESET (active high) is an
 * optional constructor argument.</p>
 */
@CompileStatic
public class SX1272Full extends SX1272Minimal {

    private IntConsumer callback;
    private EdgeHandler edgeHandler;
    private InputPin edgePin;
    private Thread pollThread;
    private volatile boolean pollRunning;

    /**
     * Create the full driver without a RESET pin; see {@link SX1272Minimal}.
     *
     * @param connection  configured SPI connection; its {@code intPin()} (DIO0) is optional
     * @param frequencyHz carrier frequency in Hz (860 MHz to 1020 MHz)
     * @param paBoost     true for the PA_BOOST pin, false for RFO
     * @throws IOException if {@code RegVersion} is not 0x22 or the bus fails
     */
    public SX1272Full(Connection connection, long frequencyHz, boolean paBoost) throws IOException {
        this(connection, frequencyHz, paBoost, null);
    }

    /**
     * Create the full driver.
     *
     * @param connection  configured SPI connection; its {@code intPin()} (DIO0) is optional
     * @param frequencyHz carrier frequency in Hz (860 MHz to 1020 MHz)
     * @param paBoost     true for the PA_BOOST pin, false for RFO
     * @param resetPin    optional RESET output (active high; null if not wired)
     * @throws IOException if {@code RegVersion} is not 0x22 or the bus fails
     */
    public SX1272Full(Connection connection, long frequencyHz, boolean paBoost, OutputPin resetPin) throws IOException {
        this(connection, frequencyHz, paBoost, 12, resetPin);
    }

    SX1272Full(Connection connection, long frequencyHz, boolean paBoost, int maxSf, OutputPin resetPin) throws IOException {
        super(connection, frequencyHz, paBoost, maxSf, resetPin);
    }

    /**
     * Pulse RESET and re-run the init sequence (restores all defaults).
     *
     * @throws IllegalStateException if no reset pin was passed to the constructor
     * @throws IOException           on a bus error
     */
    public void reset() throws IOException {
        if (resetPin == null) {
            throw new IllegalStateException("reset() requires a reset pin");
        }
        pulseReset();
        initRegisters();
    }

    /**
     * Configure the LoRa modulation.
     *
     * @param sf             spreading factor 6–12 (SX1273: 6–9)
     * @param bandwidthKhz   125, 250 or 500
     * @param codingRate     coding rate denominator 5–8 (4/5 … 4/8)
     * @param crc            append and check a payload CRC
     * @param implicitLength greater than 0 selects implicit header mode with this payload length
     *                       (required for SF6)
     * @throws IllegalArgumentException if an argument is out of range
     */
    public void configure(int sf, int bandwidthKhz, int codingRate, boolean crc, int implicitLength) throws IOException {
        super.configure(sf, bandwidthKhz, codingRate, crc, implicitLength);
    }

    /** Set the carrier frequency in Hz (860 MHz to 1020 MHz); returns the chip to STDBY first. */
    @Override public void setFrequency(long frequencyHz) throws IOException { super.setFrequency(frequencyHz); }

    /**
     * Set the TX output power.
     *
     * @param powerDbm RFO: −1 to +14; PA_BOOST: +2 to +17, or +20 (high-power mode, duty cycle at
     *                 most 1 %); 18 and 19 are clamped to +17
     * @param paBoost  true for PA_BOOST, false for RFO, null keeps the current pin
     */
    @Override public void setTxPower(int powerDbm, Boolean paBoost) throws IOException { super.setTxPower(powerDbm, paBoost); }

    /** Set the preamble length in symbols (6–65535). */
    @Override public void setPreambleLength(int symbols) throws IOException { super.setPreambleLength(symbols); }

    /** Set the LoRa sync word (0x12 private networks, 0x34 LoRaWAN). */
    @Override public void setSyncWord(int syncWord) throws IOException { super.setSyncWord(syncWord); }

    /** Invert the I and Q signals on the receive and/or transmit path. */
    @Override public void setInvertIq(boolean rx, boolean tx) throws IOException { super.setInvertIq(rx, tx); }

    /**
     * Receive a single packet.
     *
     * @param timeoutMs    receive timeout in milliseconds
     * @param useInterrupt true to wait on the DIO0 level ({@code connection.intPin()}) instead of
     *                     polling RxDone
     * @return the payload, or null on timeout or payload CRC error
     * @throws IllegalStateException if {@code useInterrupt} is true and the connection has no int pin
     */
    public byte[] receive(int timeoutMs, boolean useInterrupt) throws IOException {
        InputPin pin = null;
        if (useInterrupt) {
            pin = connection.intPin();
            if (pin == null) {
                throw new IllegalStateException("useInterrupt=true requires connection.intPin()");
            }
        }
        return receiveInternal(timeoutMs, pin);
    }

    /** Enter continuous receive mode; fetch packets with {@link #readPacket()}. */
    @Override public void receiveContinuous() throws IOException { super.receiveContinuous(); }

    /** Fetch the next packet received in continuous mode; null if none is waiting or it had a CRC error. */
    @Override public byte[] readPacket() throws IOException { return super.readPacket(); }

    /** Leave receive mode and return to STDBY. */
    @Override public void stopReceive() throws IOException { super.stopReceive(); }

    /**
     * Run channel activity detection.
     *
     * @return true if a LoRa preamble was detected on the channel
     * @throws IOException if CadDone does not arrive in time
     */
    @Override public boolean channelActive() throws IOException { return super.channelActive(); }

    /**
     * Time on air of a packet with the current settings.
     *
     * @param length payload length in bytes
     * @return duration in seconds
     */
    @Override public double timeOnAir(int length) { return super.timeOnAir(length); }

    /** Current channel RSSI in dBm (valid in RX modes). */
    @Override public float rssi() throws IOException { return super.rssi(); }

    /** RSSI of the last received packet in dBm. */
    @Override public float lastPacketRssi() throws IOException { return super.lastPacketRssi(); }

    /** SNR of the last received packet in dB (0.25 dB resolution). */
    @Override public float lastPacketSnr() throws IOException { return super.lastPacketSnr(); }

    /** Enter SLEEP mode (lowest power; FIFO contents are lost). */
    @Override public void sleep() throws IOException { super.sleep(); }

    /** Enter STANDBY mode (crystal on, FIFO accessible). */
    @Override public void standby() throws IOException { super.standby(); }

    /** Read {@code RegVersion}; 0x22 for the SX1272 and SX1273. */
    @Override public int version() throws IOException { return super.version(); }

    /**
     * Read and clear {@code RegIrqFlags}; test the result against the {@code SOURCE_*} constants. A
     * packet received without CRC error is remembered for {@link #readPacket()}.
     */
    @Override public int pollInterrupt() throws IOException { return super.pollInterrupt(); }

    /**
     * Subscribe to DIO0 (RxDone, TxDone or CadDone, whichever is running). Delivery is a rising
     * edge on {@code connection.intPin()}; without one, a 5 ms polling thread.
     *
     * @param callback receives the {@code RegIrqFlags} value read at the interrupt
     */
    public synchronized void onInterrupt(IntConsumer callback) {
        offInterrupt();
        this.callback = callback;
        InputPin pin = connection.intPin();
        if (pin != null) {
            edgePin = pin;
            edgeHandler = this::dispatch;
            pin.onEdge(edgeHandler, EdgeTrigger.RISING);
            return;
        }
        pollRunning = true;
        pollThread = new Thread(() -> {
            while (pollRunning) {
                try {
                    int flags = readReg(REG_IRQ_FLAGS);
                    if ((flags & (SOURCE_RX_DONE | SOURCE_TX_DONE | SOURCE_CAD_DONE)) != 0) {
                        dispatch();
                    }
                } catch (IOException e) {
                    return;
                }
                sleepMs(5);
            }
        }, "sx1272-poll");
        pollThread.setDaemon(true);
        pollThread.start();
    }

    /** Remove the subscription made by {@link #onInterrupt(IntConsumer)}. */
    public synchronized void offInterrupt() {
        if (edgePin != null && edgeHandler != null) {
            edgePin.offEdge(edgeHandler);
        }
        edgePin = null;
        edgeHandler = null;
        pollRunning = false;
        pollThread = null;
        callback = null;
    }

    private void dispatch() {
        IntConsumer cb = callback;
        if (cb == null) {
            return;
        }
        try {
            cb.accept(pollInterrupt());
        } catch (IOException e) {
            // bus error inside an interrupt context: drop this event
        }
    }
}
