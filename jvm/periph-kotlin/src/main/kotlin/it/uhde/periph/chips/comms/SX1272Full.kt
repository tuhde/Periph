package it.uhde.periph.chips.comms

import it.uhde.periph.connection.Connection
import it.uhde.periph.connection.EdgeHandler
import it.uhde.periph.connection.EdgeTrigger
import it.uhde.periph.connection.InputPin
import it.uhde.periph.connection.OutputPin
import java.io.IOException

/**
 * SX1272 LoRa transceiver — full driver (Kotlin). Extends [SX1272Minimal] with hardware reset,
 * complete modem configuration, TX power, frequency, preamble, sync word, IQ inversion,
 * interrupt-driven and continuous receive, channel activity detection and link-quality readouts.
 *
 * DIO0 is the connection's `intPin()` (active high); RESET (active high) is an optional
 * constructor argument.
 *
 * @param transport configured SPI connection; its `intPin()` (DIO0) is optional
 * @param frequencyHz carrier frequency in Hz (860 MHz to 1020 MHz)
 * @param paBoost true for the PA_BOOST pin, false for RFO
 * @param resetPin optional RESET output (active high; null if not wired)
 */
open class SX1272Full internal constructor(
    transport: Connection,
    frequencyHz: Long,
    paBoost: Boolean,
    maxSf: Int,
    resetPin: OutputPin?,
) : SX1272Minimal(transport, frequencyHz, paBoost, maxSf, resetPin) {

    /** Create the full SX1272 driver (spreading factor up to 12). */
    constructor(transport: Connection, frequencyHz: Long, paBoost: Boolean, resetPin: OutputPin? = null) :
        this(transport, frequencyHz, paBoost, 12, resetPin)

    private var callback: ((Int) -> Unit)? = null
    private var edgeHandler: EdgeHandler? = null
    private var edgePin: InputPin? = null

    @Volatile
    private var pollRunning = false

    /**
     * Pulse RESET and re-run the init sequence (restores all defaults).
     *
     * @throws IllegalStateException if no reset pin was passed to the constructor
     */
    fun reset() {
        check(resetPin != null) { "reset() requires a reset pin" }
        pulseReset()
        initRegisters()
    }

    /**
     * Configure the LoRa modulation.
     *
     * @param sf spreading factor 6–12 (SX1273: 6–9)
     * @param bandwidthKhz 125, 250 or 500
     * @param codingRate coding rate denominator 5–8 (4/5 … 4/8)
     * @param crc append and check a payload CRC
     * @param implicitLength greater than 0 selects implicit header mode with this payload length
     *   (required for SF6)
     */
    public override fun configure(sf: Int, bandwidthKhz: Int, codingRate: Int, crc: Boolean, implicitLength: Int) =
        super.configure(sf, bandwidthKhz, codingRate, crc, implicitLength)

    /** Set the carrier frequency in Hz (860 MHz to 1020 MHz); returns the chip to STDBY first. */
    public override fun setFrequency(frequencyHz: Long) = super.setFrequency(frequencyHz)

    /**
     * Set the TX output power.
     *
     * @param powerDbm RFO: −1 to +14; PA_BOOST: +2 to +17, or +20 (high-power mode, duty cycle at
     *   most 1 %); 18 and 19 are clamped to +17
     * @param paBoost true for PA_BOOST, false for RFO, null keeps the current pin
     */
    public override fun setTxPower(powerDbm: Int, paBoost: Boolean?) = super.setTxPower(powerDbm, paBoost)

    /** Set the preamble length in symbols (6–65535). */
    public override fun setPreambleLength(symbols: Int) = super.setPreambleLength(symbols)

    /** Set the LoRa sync word (0x12 private networks, 0x34 LoRaWAN). */
    public override fun setSyncWord(syncWord: Int) = super.setSyncWord(syncWord)

    /** Invert the I and Q signals on the receive and/or transmit path. */
    public override fun setInvertIq(rx: Boolean, tx: Boolean) = super.setInvertIq(rx, tx)

    /**
     * Receive a single packet.
     *
     * @param timeoutMs receive timeout in milliseconds
     * @param useInterrupt true to wait on the DIO0 level (`intPin()`) instead of polling RxDone
     * @return the payload, or null on timeout or payload CRC error
     * @throws IllegalStateException if [useInterrupt] is true and the connection has no int pin
     */
    fun receive(timeoutMs: Int, useInterrupt: Boolean): ByteArray? {
        var pin: InputPin? = null
        if (useInterrupt) {
            pin = transport.intPin()
            checkNotNull(pin) { "useInterrupt=true requires connection.intPin()" }
        }
        return receiveInternal(timeoutMs, pin)
    }

    /** Enter continuous receive mode; fetch packets with [readPacket]. */
    public override fun receiveContinuous() = super.receiveContinuous()

    /** Fetch the next packet received in continuous mode; null if none is waiting or it had a CRC error. */
    public override fun readPacket(): ByteArray? = super.readPacket()

    /** Leave receive mode and return to STDBY. */
    public override fun stopReceive() = super.stopReceive()

    /** Run channel activity detection; true if a LoRa preamble was detected. */
    public override fun channelActive(): Boolean = super.channelActive()

    /** Time on air in seconds of a packet of [length] payload bytes with the current settings. */
    public override fun timeOnAir(length: Int): Double = super.timeOnAir(length)

    /** Current channel RSSI in dBm (valid in RX modes). */
    public override fun rssi(): Float = super.rssi()

    /** RSSI of the last received packet in dBm. */
    public override fun lastPacketRssi(): Float = super.lastPacketRssi()

    /** SNR of the last received packet in dB (0.25 dB resolution). */
    public override fun lastPacketSnr(): Float = super.lastPacketSnr()

    /** Enter SLEEP mode (lowest power; FIFO contents are lost). */
    public override fun sleep() = super.sleep()

    /** Enter STANDBY mode (crystal on, FIFO accessible). */
    public override fun standby() = super.standby()

    /** Read `RegVersion`; 0x22 for the SX1272 and SX1273. */
    public override fun version(): Int = super.version()

    /**
     * Read and clear `RegIrqFlags`; test the result against the `SOURCE_*` constants. A packet
     * received without CRC error is remembered for [readPacket].
     */
    public override fun pollInterrupt(): Int = super.pollInterrupt()

    /**
     * Subscribe to DIO0 (RxDone, TxDone or CadDone, whichever is running). Delivery is a rising
     * edge on `intPin()`; without one, a 5 ms polling thread.
     *
     * @param callback receives the `RegIrqFlags` value read at the interrupt
     */
    @Synchronized
    fun onInterrupt(callback: (Int) -> Unit) {
        offInterrupt()
        this.callback = callback
        val pin = transport.intPin()
        if (pin != null) {
            val handler = EdgeHandler { dispatch() }
            edgePin = pin
            edgeHandler = handler
            pin.onEdge(handler, EdgeTrigger.RISING)
            return
        }
        pollRunning = true
        val thread = Thread({
            while (pollRunning) {
                try {
                    val flags = readReg(REG_IRQ_FLAGS)
                    if ((flags and (SOURCE_RX_DONE or SOURCE_TX_DONE or SOURCE_CAD_DONE)) != 0) dispatch()
                } catch (e: IOException) {
                    return@Thread
                }
                sleepMs(5)
            }
        }, "sx1272-poll")
        thread.isDaemon = true
        thread.start()
    }

    /** Remove the subscription made by [onInterrupt]. */
    @Synchronized
    fun offInterrupt() {
        val pin = edgePin
        val handler = edgeHandler
        if (pin != null && handler != null) pin.offEdge(handler)
        edgePin = null
        edgeHandler = null
        pollRunning = false
        callback = null
    }

    private fun dispatch() {
        val cb = callback ?: return
        try {
            cb(pollInterrupt())
        } catch (e: IOException) {
            // bus error inside an interrupt context: drop this event
        }
    }
}
