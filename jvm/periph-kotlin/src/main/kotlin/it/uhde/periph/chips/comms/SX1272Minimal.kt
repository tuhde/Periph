package it.uhde.periph.chips.comms

import it.uhde.periph.connection.Connection
import it.uhde.periph.connection.InputPin
import it.uhde.periph.connection.OutputPin
import java.io.IOException

/**
 * SX1272 LoRa transceiver (860–1020 MHz) — minimal driver (Kotlin).
 *
 * The register map differs from the SX1276 (`Rfm95Minimal`): the bandwidth sits in
 * `RegModemConfig1[7:6]`, there is no `RegModemConfig3`, `RegPaDac` is at 0x5A and the RSSI offset
 * is −139 dB. Owns all register-level logic; [SX1272Full] re-exposes the Full-only operations
 * (`protected open` here) as public.
 *
 * Default configuration: SF7, 125 kHz, coding rate 4/5, explicit header, CRC on, preamble 8
 * symbols, sync word 0x12, +17 dBm on PA_BOOST (or +14 dBm on RFO), AGC on.
 *
 * **Regulation:** the default +17 dBm exceeds the limit of some bands (14 dBm ERP in most of the EU
 * 863–870 MHz band); the caller is responsible for transmit power and duty cycle.
 *
 * @param transport configured SPI connection (mode 0, at most 10 MHz); the driver sets the write
 *   bit itself
 * @param frequencyHz carrier frequency in Hz (860 MHz to 1020 MHz)
 * @param paBoost true if the antenna is wired to PA_BOOST, false for RFO
 * @throws IllegalArgumentException if [frequencyHz] is out of range
 * @throws IOException if `RegVersion` is not 0x22 or the bus fails
 */
open class SX1272Minimal internal constructor(
    protected val transport: Connection,
    frequencyHz: Long,
    paBoost: Boolean,
    private val maxSf: Int,
    protected val resetPin: OutputPin?,
) {
    /** Create an SX1272 driver (spreading factor up to 12) without a RESET pin. */
    constructor(transport: Connection, frequencyHz: Long, paBoost: Boolean) :
        this(transport, frequencyHz, paBoost, 12, null)

    /** Current carrier frequency in Hz. */
    var frequencyHz: Long = frequencyHz
        protected set

    protected var paBoost: Boolean = paBoost
    protected var sf = 7
    protected var bwCode = 0
    protected var bwKhz = 125
    protected var crCode = 1
    protected var crcOn = true
    protected var implicitLength = 0
    protected var preamble = 8
    protected var symbTimeout = 0x64
    protected var ldro = 0
    protected var rxPending = false

    init {
        checkFrequency(frequencyHz)
        if (resetPin != null) pulseReset() else sleepMs(10)
        initRegisters()
    }

    protected fun writeReg(reg: Int, value: Int) {
        transport.write(byteArrayOf((reg or 0x80).toByte(), (value and 0xFF).toByte()))
    }

    protected fun readReg(reg: Int): Int =
        transport.writeRead(byteArrayOf((reg and 0x7F).toByte()), 1)[0].toInt() and 0xFF

    protected fun pulseReset() {
        resetPin!!.set(true)
        sleepMs(1)
        resetPin.set(false)
        sleepMs(5)
    }

    protected fun initRegisters() {
        val version = readReg(REG_VERSION)
        if (version != EXPECTED_VERSION) {
            throw IOException(String.format(
                "SX1272 version mismatch: expected 0x%02X, got 0x%02X", EXPECTED_VERSION, version))
        }
        writeReg(REG_OP_MODE, 0x00)
        writeReg(REG_OP_MODE, LORA or MODE_SLEEP)
        writeFrequency(frequencyHz)
        writeReg(REG_FIFO_TX_BASE, 0x00)
        writeReg(REG_FIFO_RX_BASE, 0x00)
        writeReg(REG_LNA, 0x23)

        sf = 7; bwCode = 0; bwKhz = 125; crCode = 1; crcOn = true
        implicitLength = 0; preamble = 8; symbTimeout = 0x64; ldro = 0
        writeModemConfig()
        writeReg(REG_SYMB_TIMEOUT, symbTimeout and 0xFF)
        writeReg(REG_PREAMBLE_MSB, 0x00)
        writeReg(REG_PREAMBLE_LSB, 0x08)
        writeReg(REG_PAYLOAD_LENGTH, 0x01)
        writeReg(REG_MAX_PAYLOAD_LEN, 0xFF)
        writeReg(REG_HOP_PERIOD, 0x00)
        writeReg(REG_SYNC_WORD, 0x12)
        val detect = readReg(REG_DETECT_OPTIMIZE)
        writeReg(REG_DETECT_OPTIMIZE, (detect and 0x78) or 0x03)
        writeReg(REG_DETECT_THRESH, 0x0A)
        writeReg(REG_INVERT_IQ, 0x27)
        writeReg(REG_INVERT_IQ2, 0x1D)
        if (paBoost) writeTxPower(17, true) else writeTxPower(14, false)
        writeReg(REG_IRQ_FLAGS_MASK, 0x00)
        writeReg(REG_IRQ_FLAGS, 0xFF)
        writeReg(REG_OP_MODE, LORA or MODE_STANDBY)
    }

    private fun writeModemConfig() {
        writeReg(REG_MODEM_CONFIG_1,
            (bwCode shl 6) or (crCode shl 3) or (if (implicitLength != 0) 0x04 else 0) or
                (if (crcOn) 0x02 else 0) or ldro)
        writeReg(REG_MODEM_CONFIG_2, (sf shl 4) or 0x04 or ((symbTimeout shr 8) and 0x03))
    }

    private fun writeFrequency(hz: Long) {
        val frf = (hz * 524_288L + FXOSC / 2) / FXOSC
        writeReg(REG_FRF_MSB, ((frf shr 16) and 0xFF).toInt())
        writeReg(REG_FRF_MID, ((frf shr 8) and 0xFF).toInt())
        writeReg(REG_FRF_LSB, (frf and 0xFF).toInt())
    }

    protected open fun setFrequency(frequencyHz: Long) {
        checkFrequency(frequencyHz)
        standby()
        writeFrequency(frequencyHz)
        this.frequencyHz = frequencyHz
    }

    private fun writeTxPower(powerDbm: Int, boost: Boolean) {
        if (boost) {
            if (powerDbm >= 20) {
                writeReg(REG_PA_DAC, 0x87)
                writeReg(REG_OCP, 0x3B)
                writeReg(REG_PA_CONFIG, 0x8F)
            } else {
                val p = powerDbm.coerceIn(2, 17)
                writeReg(REG_PA_DAC, 0x84)
                writeReg(REG_OCP, 0x2B)
                writeReg(REG_PA_CONFIG, 0x80 or (p - 2))
            }
        } else {
            val p = powerDbm.coerceIn(-1, 14)
            writeReg(REG_PA_DAC, 0x84)
            writeReg(REG_OCP, 0x2B)
            writeReg(REG_PA_CONFIG, p + 1)
        }
    }

    protected open fun setTxPower(powerDbm: Int, paBoost: Boolean?) {
        val pin = paBoost ?: this.paBoost
        writeTxPower(powerDbm, pin)
        this.paBoost = pin
    }

    protected open fun configure(sf: Int, bandwidthKhz: Int, codingRate: Int, crc: Boolean, implicitLength: Int) {
        val code = when (bandwidthKhz) {
            125 -> 0
            250 -> 1
            500 -> 2
            else -> throw IllegalArgumentException("bandwidthKhz must be 125, 250 or 500")
        }
        require(sf in 6..maxSf) { "sf $sf out of range [6, $maxSf]" }
        require(codingRate in 5..8) { "codingRate must be in [5, 8]" }
        require(implicitLength in 0..255) { "implicitLength must be in [0, 255]" }
        require(!(sf == 6 && implicitLength == 0)) { "SF6 requires implicit header (implicitLength > 0)" }
        standby()
        this.sf = sf
        bwCode = code
        bwKhz = bandwidthKhz
        crCode = codingRate - 4
        crcOn = crc
        this.implicitLength = implicitLength
        ldro = if ((1 shl sf) >= 16 * bandwidthKhz) 1 else 0
        writeModemConfig()
        val detect = readReg(REG_DETECT_OPTIMIZE)
        if (sf == 6) {
            writeReg(REG_DETECT_OPTIMIZE, (detect and 0x78) or 0x05)
            writeReg(REG_DETECT_THRESH, 0x0C)
        } else {
            writeReg(REG_DETECT_OPTIMIZE, (detect and 0x78) or 0x03)
            writeReg(REG_DETECT_THRESH, 0x0A)
        }
        if (implicitLength != 0) writeReg(REG_PAYLOAD_LENGTH, implicitLength)
    }

    protected open fun setPreambleLength(symbols: Int) {
        require(symbols in 6..65535) { "symbols must be in [6, 65535]" }
        writeReg(REG_PREAMBLE_MSB, (symbols shr 8) and 0xFF)
        writeReg(REG_PREAMBLE_LSB, symbols and 0xFF)
        preamble = symbols
    }

    protected open fun setSyncWord(syncWord: Int) {
        writeReg(REG_SYNC_WORD, syncWord)
    }

    protected open fun setInvertIq(rx: Boolean, tx: Boolean) {
        writeReg(REG_INVERT_IQ, 0x26 or (if (tx) 0x00 else 0x01) or (if (rx) 0x40 else 0x00))
        writeReg(REG_INVERT_IQ2, if (rx || tx) 0x19 else 0x1D)
    }

    private fun symbolTimeS(): Double = (1L shl sf).toDouble() / (bwKhz * 1000.0)

    protected open fun timeOnAir(length: Int): Double {
        val ih = if (implicitLength != 0) 1 else 0
        val crc = if (crcOn) 1 else 0
        val num = 8 * length - 4 * sf + 28 + 16 * crc - 20 * ih
        val den = 4 * (sf - 2 * ldro)
        val blocks = if (num > 0) (num + den - 1) / den else 0
        val nPay = 8 + blocks * (crCode + 4)
        return (preamble + 4.25 + nPay) * symbolTimeS()
    }

    protected open fun standby() {
        writeReg(REG_OP_MODE, LORA or MODE_STANDBY)
    }

    protected open fun sleep() {
        writeReg(REG_OP_MODE, LORA or MODE_SLEEP)
    }

    protected open fun version(): Int = readReg(REG_VERSION)

    private fun startOperation(dio0: Int) {
        standby()
        writeReg(REG_IRQ_FLAGS, 0xFF)
        writeReg(REG_DIO_MAPPING_1, dio0)
        rxPending = false
    }

    private fun elapsedMs(startNanos: Long): Long = (System.nanoTime() - startNanos) / 1_000_000L

    /**
     * Transmit one packet and wait for it to leave the antenna.
     *
     * @param data payload, 1–255 bytes (exactly `implicitLength` bytes in implicit header mode)
     * @throws IllegalArgumentException if the length is not allowed
     * @throws IOException if TxDone does not arrive within 2 × time on air + 100 ms
     */
    fun send(data: ByteArray) {
        val n = data.size
        require(n in 1..255) { "payload length $n not in 1..255" }
        require(implicitLength == 0 || n == implicitLength) { "implicit header mode needs exactly $implicitLength bytes" }
        startOperation(DIO0_TX_DONE)
        writeReg(REG_FIFO_ADDR_PTR, 0x00)
        transport.write(byteArrayOf((REG_FIFO or 0x80).toByte()) + data)
        writeReg(REG_PAYLOAD_LENGTH, n)
        writeReg(REG_OP_MODE, LORA or MODE_TX)

        val limit = (2000.0 * timeOnAir(n)).toLong() + 100
        val start = System.nanoTime()
        while (true) {
            if ((readReg(REG_IRQ_FLAGS) and SOURCE_TX_DONE) != 0) break
            if (elapsedMs(start) > limit) {
                standby()
                throw IOException("SX1272 TX timeout")
            }
            sleepMs(1)
        }
        writeReg(REG_IRQ_FLAGS, SOURCE_TX_DONE)
        standby()
    }

    /**
     * Receive a single packet.
     *
     * @param timeoutMs receive timeout in milliseconds
     * @return the payload, or `null` on timeout or payload CRC error
     */
    fun receive(timeoutMs: Int): ByteArray? = receiveInternal(timeoutMs, null)

    protected fun receiveInternal(timeoutMs: Int, pin: InputPin?): ByteArray? {
        startOperation(DIO0_RX_DONE)
        val symbols = Math.ceil(timeoutMs / 1000.0 / symbolTimeS()).toInt().coerceIn(4, 1023)
        symbTimeout = symbols
        writeReg(REG_MODEM_CONFIG_2, (sf shl 4) or 0x04 or ((symbols shr 8) and 0x03))
        writeReg(REG_SYMB_TIMEOUT, symbols and 0xFF)
        writeReg(REG_FIFO_ADDR_PTR, 0x00)
        if (implicitLength != 0) writeReg(REG_PAYLOAD_LENGTH, implicitLength)
        writeReg(REG_OP_MODE, LORA or MODE_RX_SINGLE)

        val guard = timeoutMs + (1000.0 * timeOnAir(255)).toLong() + 1
        val start = System.nanoTime()
        while (true) {
            var flags = readReg(REG_IRQ_FLAGS)
            if (pin != null && !pin.isHigh()) flags = flags and SOURCE_RX_TIMEOUT
            if ((flags and SOURCE_RX_DONE) != 0) {
                writeReg(REG_IRQ_FLAGS, 0xFF)
                return if ((flags and SOURCE_PAYLOAD_CRC_ERROR) != 0) null else readPayload()
            }
            if ((flags and SOURCE_RX_TIMEOUT) != 0) {
                writeReg(REG_IRQ_FLAGS, SOURCE_RX_TIMEOUT)
                if (elapsedMs(start) >= timeoutMs) return null
                writeReg(REG_FIFO_ADDR_PTR, 0x00)
                writeReg(REG_OP_MODE, LORA or MODE_RX_SINGLE)
            }
            if (elapsedMs(start) > guard) {
                standby()
                return null
            }
            sleepMs(1)
        }
    }

    private fun readPayload(): ByteArray {
        val current = readReg(REG_FIFO_RX_CURRENT)
        writeReg(REG_FIFO_ADDR_PTR, current)
        val n = readReg(REG_RX_NB_BYTES)
        if (n == 0) return ByteArray(0)
        return transport.writeRead(byteArrayOf((REG_FIFO and 0x7F).toByte()), n).copyOf(n)
    }

    protected open fun receiveContinuous() {
        startOperation(DIO0_RX_DONE)
        writeReg(REG_FIFO_ADDR_PTR, 0x00)
        if (implicitLength != 0) writeReg(REG_PAYLOAD_LENGTH, implicitLength)
        writeReg(REG_OP_MODE, LORA or MODE_RX_CONT)
    }

    protected open fun readPacket(): ByteArray? {
        val flags = readReg(REG_IRQ_FLAGS)
        if ((flags and SOURCE_RX_DONE) == 0 && !rxPending) return null
        rxPending = false
        if (flags != 0) writeReg(REG_IRQ_FLAGS, flags)
        if ((flags and SOURCE_PAYLOAD_CRC_ERROR) != 0) return null
        return readPayload()
    }

    protected open fun stopReceive() {
        standby()
    }

    protected open fun channelActive(): Boolean {
        startOperation(DIO0_CAD_DONE)
        writeReg(REG_OP_MODE, LORA or MODE_CAD)
        val limit = 100 + (8000.0 * symbolTimeS()).toLong()
        val start = System.nanoTime()
        var flags: Int
        while (true) {
            flags = readReg(REG_IRQ_FLAGS)
            if ((flags and SOURCE_CAD_DONE) != 0) break
            if (elapsedMs(start) > limit) {
                standby()
                throw IOException("SX1272 CAD timeout")
            }
            sleepMs(1)
        }
        writeReg(REG_IRQ_FLAGS, SOURCE_CAD_DONE or SOURCE_CAD_DETECTED)
        standby()
        return (flags and SOURCE_CAD_DETECTED) != 0
    }

    protected open fun rssi(): Float = -139.0f + readReg(REG_RSSI)

    protected open fun lastPacketSnr(): Float = readReg(REG_PKT_SNR).toByte() / 4.0f

    protected open fun lastPacketRssi(): Float {
        val raw = readReg(REG_PKT_RSSI)
        val snr = lastPacketSnr()
        return if (snr < 0) -139.0f + raw + snr else -139.0f + raw
    }

    protected open fun pollInterrupt(): Int {
        val flags = readReg(REG_IRQ_FLAGS)
        if (flags != 0) writeReg(REG_IRQ_FLAGS, flags)
        if ((flags and SOURCE_RX_DONE) != 0 && (flags and SOURCE_PAYLOAD_CRC_ERROR) == 0) rxPending = true
        return flags
    }

    companion object {
        internal const val REG_FIFO = 0x00
        internal const val REG_OP_MODE = 0x01
        internal const val REG_FRF_MSB = 0x06
        internal const val REG_FRF_MID = 0x07
        internal const val REG_FRF_LSB = 0x08
        internal const val REG_PA_CONFIG = 0x09
        internal const val REG_OCP = 0x0B
        internal const val REG_LNA = 0x0C
        internal const val REG_FIFO_ADDR_PTR = 0x0D
        internal const val REG_FIFO_TX_BASE = 0x0E
        internal const val REG_FIFO_RX_BASE = 0x0F
        internal const val REG_FIFO_RX_CURRENT = 0x10
        internal const val REG_IRQ_FLAGS_MASK = 0x11
        internal const val REG_IRQ_FLAGS = 0x12
        internal const val REG_RX_NB_BYTES = 0x13
        internal const val REG_PKT_SNR = 0x19
        internal const val REG_PKT_RSSI = 0x1A
        internal const val REG_RSSI = 0x1B
        internal const val REG_MODEM_CONFIG_1 = 0x1D
        internal const val REG_MODEM_CONFIG_2 = 0x1E
        internal const val REG_SYMB_TIMEOUT = 0x1F
        internal const val REG_PREAMBLE_MSB = 0x20
        internal const val REG_PREAMBLE_LSB = 0x21
        internal const val REG_PAYLOAD_LENGTH = 0x22
        internal const val REG_MAX_PAYLOAD_LEN = 0x23
        internal const val REG_HOP_PERIOD = 0x24
        internal const val REG_DETECT_OPTIMIZE = 0x31
        internal const val REG_INVERT_IQ = 0x33
        internal const val REG_DETECT_THRESH = 0x37
        internal const val REG_SYNC_WORD = 0x39
        internal const val REG_INVERT_IQ2 = 0x3B
        internal const val REG_DIO_MAPPING_1 = 0x40
        internal const val REG_VERSION = 0x42
        internal const val REG_PA_DAC = 0x5A

        internal const val EXPECTED_VERSION = 0x22
        internal const val FXOSC = 32_000_000L

        internal const val LORA = 0x80
        internal const val MODE_SLEEP = 0x00
        internal const val MODE_STANDBY = 0x01
        internal const val MODE_TX = 0x03
        internal const val MODE_RX_CONT = 0x05
        internal const val MODE_RX_SINGLE = 0x06
        internal const val MODE_CAD = 0x07

        internal const val DIO0_RX_DONE = 0x00
        internal const val DIO0_TX_DONE = 0x40
        internal const val DIO0_CAD_DONE = 0x80

        /** Lowest carrier frequency in Hz. */
        const val FREQ_MIN_HZ = 860_000_000L

        /** Highest carrier frequency in Hz. */
        const val FREQ_MAX_HZ = 1_020_000_000L

        /** RegIrqFlags bit: receive timeout. */
        const val SOURCE_RX_TIMEOUT = 0x80

        /** RegIrqFlags bit: packet received. */
        const val SOURCE_RX_DONE = 0x40

        /** RegIrqFlags bit: payload CRC error. */
        const val SOURCE_PAYLOAD_CRC_ERROR = 0x20

        /** RegIrqFlags bit: valid header received. */
        const val SOURCE_VALID_HEADER = 0x10

        /** RegIrqFlags bit: transmission done. */
        const val SOURCE_TX_DONE = 0x08

        /** RegIrqFlags bit: channel activity detection done. */
        const val SOURCE_CAD_DONE = 0x04

        /** RegIrqFlags bit: FHSS channel change. */
        const val SOURCE_FHSS_CHANGE_CHANNEL = 0x02

        /** RegIrqFlags bit: channel activity detected. */
        const val SOURCE_CAD_DETECTED = 0x01

        internal fun checkFrequency(frequencyHz: Long) {
            require(frequencyHz in FREQ_MIN_HZ..FREQ_MAX_HZ) {
                "frequencyHz $frequencyHz out of range [$FREQ_MIN_HZ, $FREQ_MAX_HZ]"
            }
        }

        internal fun sleepMs(ms: Long) {
            try {
                Thread.sleep(ms)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }
}
