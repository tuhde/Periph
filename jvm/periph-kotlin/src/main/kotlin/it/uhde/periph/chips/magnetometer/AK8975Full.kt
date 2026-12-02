package it.uhde.periph.chips.magnetometer

import it.uhde.periph.connection.EdgeHandler
import it.uhde.periph.connection.EdgeTrigger
import it.uhde.periph.connection.InputPin
import it.uhde.periph.connection.RegisterConnection
import java.io.IOException

/**
 * AK8975 full driver — raw data, status, self-test, hard-iron offset, heading, calibration and the
 * DRDY interrupt. Extends [AK8975Minimal].
 *
 * [onInterrupt] uses `connection.intPin()` if wired (DRDY rising edge), otherwise a 5 ms polling
 * thread. It starts a single measurement and another after every delivery; the callback receives
 * the offset-corrected field in µT.
 *
 * @param connection register connection bound to 0x0C–0x0F; an optional `intPin()` (DRDY) is used by [onInterrupt]
 */
open class AK8975Full(connection: RegisterConnection) : AK8975Minimal(connection) {

    private val offset = doubleArrayOf(0.0, 0.0, 0.0)
    private var callback: ((Double, Double, Double) -> Unit)? = null
    private var intPin: InputPin? = null
    @Volatile private var polling = false
    private var pollThread: Thread? = null
    private val edgeHandler = EdgeHandler { handleEdge() }

    /**
     * Measures the field with the software offset subtracted.
     *
     * @return {x, y, z} in µT
     */
    @Synchronized
    override fun readField(): DoubleArray {
        val f = super.readField()
        return doubleArrayOf(f[0] - offset[0], f[1] - offset[1], f[2] - offset[2])
    }

    /**
     * Measures and returns the raw signed counts (no sensitivity adjustment).
     *
     * @return {x, y, z} counts (−4096…+4095)
     */
    @Synchronized
    fun readRaw(): IntArray = measureRaw(MODE_SINGLE)

    /**
     * Decodes ST1 and ST2 (reading ST2 clears DRDY).
     *
     * @return {drdy, hofl, derr}
     */
    @Synchronized
    fun readStatus(): BooleanArray {
        val st1 = readByte(REG_ST1)
        val st2 = readByte(REG_ST2)
        return booleanArrayOf(st1 and ST1_DRDY != 0, st2 and ST2_HOFL != 0, st2 and ST2_DERR != 0)
    }

    /** The fuse-ROM sensitivity-adjustment values read by [init]: {asax, asay, asaz}. */
    fun readSensitivity(): IntArray = asa.clone()

    /**
     * Compass heading from a fresh measurement (board flat).
     *
     * @param declinationDeg magnetic declination added to the heading, degrees
     * @return heading in degrees, 0–360
     */
    fun heading(declinationDeg: Double = 0.0): Double {
        val f = readField()
        return (Math.toDegrees(Math.atan2(f[1], f[0])) + declinationDeg + 360.0) % 360.0
    }

    /**
     * Self-test with the internal magnetic source. Passes when −100 ≤ X ≤ 100, −100 ≤ Y ≤ 100 and
     * −1000 ≤ Z ≤ −300 (sensitivity-adjusted counts).
     *
     * @return {passed (1 or 0), x, y, z}
     */
    @Synchronized
    fun selfTest(): DoubleArray {
        write(REG_CNTL, MODE_POWER_DOWN)
        sleep(1)
        write(REG_ASTC, ASTC_SELF)
        val raw = try {
            measureRaw(MODE_SELF_TEST)
        } finally {
            write(REG_ASTC, 0)
        }
        val x = adjust(raw[0], 0)
        val y = adjust(raw[1], 1)
        val z = adjust(raw[2], 2)
        val ok = x in -100.0..100.0 && y in -100.0..100.0 && z in -1000.0..-300.0
        return doubleArrayOf(if (ok) 1.0 else 0.0, x, y, z)
    }

    /** Sets power-down mode (`CNTL` ← 0x00). */
    @Synchronized
    fun powerDown() = write(REG_CNTL, MODE_POWER_DOWN)

    /** Reads the device ID (WIA, 0x48). */
    @Synchronized
    fun whoAmI(): Int = readByte(REG_WIA)

    /** Reads the AKM device information register. */
    @Synchronized
    fun info(): Int = readByte(REG_INFO)

    /**
     * Sets the software hard-iron offset subtracted by [readField].
     *
     * @param x X offset in µT
     * @param y Y offset in µT
     * @param z Z offset in µT
     */
    @Synchronized
    fun setOffset(x: Double, y: Double, z: Double) {
        offset[0] = x
        offset[1] = y
        offset[2] = z
    }

    /** Returns the software hard-iron offset {x, y, z} in µT. */
    @Synchronized
    fun getOffset(): DoubleArray = offset.clone()

    /**
     * Min/max hard-iron calibration; rotate the board while it runs. The midpoint per axis is
     * stored as the offset.
     *
     * @param seconds duration of the calibration
     * @return the stored {x, y, z} offset in µT
     */
    @Synchronized
    fun calibrate(seconds: Double = 10.0): DoubleArray {
        offset.fill(0.0)
        var lo: DoubleArray? = null
        var hi: DoubleArray? = null
        val end = elapsedMs + (seconds * 1000).toLong()
        while (true) {
            try {
                val f = field(measureRaw(MODE_SINGLE))
                if (lo == null || hi == null) {
                    lo = f.clone()
                    hi = f.clone()
                } else {
                    for (i in 0..2) {
                        lo[i] = minOf(lo[i], f[i])
                        hi[i] = maxOf(hi[i], f[i])
                    }
                }
            } catch (_: AK8975Exception) {
                // skip invalid samples
            }
            if (elapsedMs >= end) break
            sleep(10)
        }
        if (lo != null && hi != null) {
            for (i in 0..2) offset[i] = (lo[i] + hi[i]) / 2
        }
        return offset.clone()
    }

    /**
     * Disables the I²C interface (writes 0x1B to I2CDIS). Irreversible until VDD/VID are cycled.
     *
     * @param confirm must be `true`
     * @throws IllegalArgumentException unless [confirm] is true
     */
    @Synchronized
    fun disableI2c(confirm: Boolean) {
        require(confirm) { "disableI2c requires confirm = true" }
        write(REG_I2CDIS, I2CDIS_KEY)
    }

    /** Reports whether DRDY is set (reads ST1, does not clear it). */
    @Synchronized
    fun pollInterrupt(): Boolean = readByte(REG_ST1) and ST1_DRDY != 0

    /**
     * Subscribes to DRDY using `connection.intPin()` (rising edge) or a 5 ms polling thread.
     *
     * @param callback receives the offset-corrected field in µT
     * @param intPin DRDY pin to arm, or `null` to force the polling fallback
     */
    fun onInterrupt(callback: (Double, Double, Double) -> Unit, intPin: InputPin? = connection.intPin()) {
        offInterrupt()
        synchronized(this) {
            this.callback = callback
            write(REG_CNTL, MODE_SINGLE)
        }
        if (intPin != null) {
            this.intPin = intPin
            intPin.onEdge(edgeHandler, EdgeTrigger.RISING)
        } else {
            polling = true
            pollThread = Thread({
                while (polling) {
                    try {
                        if (pollInterrupt()) handleEdge()
                    } catch (_: IOException) {
                        // retry on the next tick
                    }
                    try {
                        Thread.sleep(5)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        return@Thread
                    }
                }
            }, "ak8975-poll").also {
                it.isDaemon = true
                it.start()
            }
        }
    }

    /** Unsubscribes, stops delivery and enters power-down. */
    fun offInterrupt() {
        val active: Boolean
        synchronized(this) {
            active = callback != null
            callback = null
        }
        intPin?.offEdge(edgeHandler)
        intPin = null
        polling = false
        pollThread?.interrupt()
        pollThread = null
        if (active) {
            try {
                powerDown()
            } catch (_: IOException) {
                // best effort
            }
        }
    }

    @Synchronized
    private fun handleEdge() {
        val cb = callback ?: return
        val f = try {
            field(readData())
        } catch (_: IOException) {
            null
        }
        try {
            write(REG_CNTL, MODE_SINGLE)
        } catch (_: IOException) {
            return
        }
        if (f != null) cb(f[0] - offset[0], f[1] - offset[1], f[2] - offset[2])
    }
}
