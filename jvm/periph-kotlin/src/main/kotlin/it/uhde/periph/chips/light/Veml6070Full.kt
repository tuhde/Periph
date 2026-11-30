package it.uhde.periph.chips.light

import it.uhde.periph.connection.Connection
import it.uhde.periph.connection.EdgeHandler
import it.uhde.periph.connection.EdgeTrigger
import it.uhde.periph.connection.InputPin
import java.io.IOException

/**
 * VEML6070 — full driver: integration time, shutdown, the ACK (alert) output with its 102/145-step
 * threshold, irradiance and refresh-time conversions for a given RSET, and the interrupt API built
 * on the I²C Alert Response Address (0x18). Extends [Veml6070Minimal].
 *
 * The command register cannot be read back; the driver keeps a shadow copy ([command]).
 *
 * @param connection I²C connection bound to 0x38
 * @param connectionMsb I²C connection bound to 0x39
 * @param ara I²C connection bound to the Alert Response Address 0x18, or `null`; [pollInterrupt]
 *   needs it
 */
class Veml6070Full @JvmOverloads constructor(
    connection: Connection,
    connectionMsb: Connection,
    private val ara: Connection? = null,
) : Veml6070Minimal(connection, connectionMsb) {

    private val integrationTimes = doubleArrayOf(0.5, 1.0, 2.0, 4.0)

    @Volatile private var callback: ((Int) -> Unit)? = null
    private var intPin: InputPin? = null
    @Volatile private var polling = false
    private var pollThread: Thread? = null
    /** Fixed handler instance so offEdge() removes exactly what onEdge() registered. */
    private val edgeHandler = EdgeHandler { handleEdge() }

    /** Clear a pending ACK (one ARA read, if an ARA connection was given; a NACK is ignored), then write 0x06. */
    override fun init() {
        if (ara != null) {
            try {
                ara.read(1)
            } catch (e: IOException) {
                // no device was alerting: the ARA read is not acknowledged
            }
        }
        super.init()
    }

    /**
     * Refresh time in seconds for the current integration time and an RSET value in kΩ
     * (1T = RSET / 2.4 ms: 300 kΩ → 0.125 s).
     *
     * @throws IllegalArgumentException if [rsetKohm] is not positive
     */
    fun refreshTime(rsetKohm: Double = 300.0): Double {
        require(rsetKohm > 0) { "rsetKohm must be > 0" }
        return rsetKohm / 2.4 * getIntegrationTime() / 1000.0
    }

    /**
     * Read the UVA value and convert it to irradiance in W/m²: 5 µW/cm² per step (0.05 W/m²) at
     * RSET = 240 kΩ, 1T (refresh 100 ms), scaled inversely with the refresh time (inferred from
     * the datasheet; needs confirmation on hardware).
     */
    fun readIrradiance(rsetKohm: Double = 300.0): Double {
        val refreshMs = refreshTime(rsetKohm) * 1000.0
        return readUva() * 0.05 * (100.0 / refreshMs)
    }

    /**
     * Set the integration time (`IT` bits).
     *
     * @param factor 0.5, 1, 2 or 4
     * @throws IllegalArgumentException for any other factor
     */
    fun setIntegrationTime(factor: Double) {
        val code = integrationTimes.indexOfFirst { it == factor }
        require(code >= 0) { "integration time factor must be 0.5, 1, 2 or 4" }
        writeCommand((commandByte and IT_MASK.inv()) or (code shl IT_SHIFT))
    }

    /** The integration time factor (0.5, 1, 2 or 4) from the shadow command. */
    fun getIntegrationTime(): Double = integrationTimes[(commandByte and IT_MASK) shr IT_SHIFT]

    /** Enter the 1 µA shutdown mode (`SD` = 1). */
    fun shutdown() = writeCommand(commandByte or BIT_SD)

    /** Leave shutdown (`SD` = 0); wait one refresh time before reading. */
    fun wake() = writeCommand(commandByte and BIT_SD.inv())

    /**
     * Configure the ACK (alert) output.
     *
     * @param enabled `true` to enable ACK activity
     * @param thresholdSteps 102 or 145 (`ACK_THD`)
     * @throws IllegalArgumentException for another threshold
     */
    @JvmOverloads
    fun setAck(enabled: Boolean, thresholdSteps: Int = 102) {
        require(thresholdSteps == 102 || thresholdSteps == 145) { "thresholdSteps must be 102 or 145" }
        var cmd = commandByte and (BIT_ACK or BIT_ACK_THD).inv()
        if (enabled) cmd = cmd or BIT_ACK
        if (thresholdSteps == 145) cmd = cmd or BIT_ACK_THD
        writeCommand(cmd)
    }

    /** The last written command byte (the chip has no read-back; 0x06 after [init]). */
    fun command(): Int = commandByte

    /**
     * Subscribe to ACK assertions (falling edge on [pin], default `connection.intPin()`), or a
     * 5 ms thread polling the ARA if no pin is wired. On an edge the ARA is read (when available)
     * to release the line; [callback] receives 1 when the sensor asserted ACK.
     *
     * @throws UnsupportedOperationException if there is neither a pin nor an ARA connection
     */
    @JvmOverloads
    fun onInterrupt(callback: (Int) -> Unit, pin: InputPin? = connection.intPin()) {
        if (pin == null && ara == null) {
            throw UnsupportedOperationException("VEML6070 interrupts need an ACK pin or an ARA connection")
        }
        offInterrupt()
        this.callback = callback
        if (pin != null) {
            intPin = pin
            pin.onEdge(edgeHandler, EdgeTrigger.FALLING)
        } else {
            polling = true
            pollThread = Thread({
                while (polling) {
                    handleEdge()
                    try {
                        Thread.sleep(5)
                    } catch (e: InterruptedException) {
                        Thread.currentThread().interrupt()
                        break
                    }
                }
            }, "veml6070-poll").apply { isDaemon = true; start() }
        }
    }

    /** Unsubscribe and stop delivery. */
    fun offInterrupt() {
        callback = null
        intPin?.offEdge(edgeHandler)
        intPin = null
        polling = false
        pollThread?.interrupt()
        pollThread = null
    }

    private fun handleEdge() {
        val status = if (ara != null) pollInterrupt() else 1
        val cb = callback
        if (status != 0 && cb != null) cb(status)
    }

    /**
     * Read the Alert Response Address once; this releases ACK.
     *
     * @return 1 if a device acknowledged the read (the VEML6070 was alerting), 0 otherwise
     * @throws UnsupportedOperationException if no ARA connection was given
     */
    fun pollInterrupt(): Int {
        val a = ara ?: throw UnsupportedOperationException("pollInterrupt needs an ARA connection (address 0x18)")
        return try {
            a.read(1)
            1
        } catch (e: IOException) {
            0
        }
    }

    /** Enable the ACK output with a threshold (`setAck(true, thresholdSteps)`), 102 or 145. */
    @JvmOverloads
    fun enableInterrupt(thresholdSteps: Int = 102) = setAck(true, thresholdSteps)

    /** Disable the ACK output (`ACK` = 0; the threshold bit is kept). */
    fun disableInterrupt() = writeCommand(commandByte and BIT_ACK.inv())
}
