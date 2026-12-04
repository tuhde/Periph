package it.uhde.periph.chips.magnetometer

import it.uhde.periph.connection.EdgeHandler
import it.uhde.periph.connection.EdgeTrigger
import it.uhde.periph.connection.InputPin
import it.uhde.periph.connection.RegisterConnection
import java.io.IOException
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToLong

/**
 * MAG3110 full interface — data rate, standby/active, triggered measurement, fast read, raw mode,
 * user offsets, die temperature, sensor reset, heading and the INT1 data-ready interrupt.
 * Extends [MAG3110Minimal].
 *
 * [onInterrupt] uses `connection.intPin()` if wired (INT1 rising edge), otherwise a polling thread
 * at the ODR period; the callback receives the field in µT.
 *
 * @param connection register connection bound to 0x0E; an optional `intPin()` (INT1) is used by [onInterrupt]
 */
open class MAG3110Full(connection: RegisterConnection) : MAG3110Minimal(connection) {

    private companion object {
        val OVERSAMPLING = intArrayOf(16, 32, 64, 128)
        const val OFFSET_LIMIT = 10000

        fun odrOf(dr: Int, os: Int): Double = 80.0 / (1 shl (dr + os))
    }

    private var callback: ((Double, Double, Double) -> Unit)? = null
    private var intPin: InputPin? = null
    @Volatile private var polling = false
    private var pollThread: Thread? = null
    private val edgeHandler = EdgeHandler { handleEdge() }

    private fun writeCtrl1(value: Int) {
        val c = readByte(REG_CTRL_REG1)
        if (c and CTRL1_AC != 0) write(REG_CTRL_REG1, c and CTRL1_AC.inv())
        write(REG_CTRL_REG1, value)
    }

    private fun writeCtrl2(extra: Int) {
        write(REG_CTRL_REG2, CTRL2_AUTO_MRST_EN or (if (rawMode) CTRL2_RAW else 0) or extra)
    }

    /**
     * Selects the DR code whose ODR (80 / 2^(DR + OS) Hz) is nearest to [odrHz]; the chip passes
     * through STANDBY and its mode is restored.
     *
     * @param odrHz requested output data rate in Hz (> 0)
     * @param oversampling 16, 32, 64 or 128
     * @throws IllegalArgumentException on an invalid oversampling ratio or a rate ≤ 0
     */
    @Synchronized
    fun setRate(odrHz: Double, oversampling: Int = 16) {
        val os = OVERSAMPLING.indexOf(oversampling)
        require(os >= 0) { "oversampling must be 16, 32, 64 or 128" }
        require(odrHz > 0) { "odrHz must be > 0" }
        var best = 0
        for (dr in 1 until 8) {
            if (abs(odrOf(dr, os) - odrHz) < abs(odrOf(best, os) - odrHz)) best = dr
        }
        val c = readByte(REG_CTRL_REG1)
        writeCtrl1((best shl 5) or (os shl 3) or (c and (CTRL1_FR or CTRL1_AC)))
        timeoutMs = maxOf(TIMEOUT_MS, (2000.0 / odrOf(best, os)).toLong())
    }

    /**
     * Reads the output data rate and oversampling ratio from CTRL_REG1.
     *
     * @return {odrHz, oversampling}
     */
    @Synchronized
    fun getRate(): DoubleArray {
        val c = readByte(REG_CTRL_REG1)
        val os = (c shr 3) and 0x03
        return doubleArrayOf(odrOf(c shr 5, os), (16 shl os).toDouble())
    }

    /** Enters STANDBY (AC ← 0). */
    @Synchronized
    fun standby() = write(REG_CTRL_REG1, readByte(REG_CTRL_REG1) and (CTRL1_AC or CTRL1_TM).inv())

    /** Enters ACTIVE: continuous measurements at the programmed ODR (AC ← 1). */
    @Synchronized
    fun active() = write(REG_CTRL_REG1, (readByte(REG_CTRL_REG1) and CTRL1_TM.inv()) or CTRL1_AC)

    /**
     * Triggered single measurement from STANDBY (TM ← 1); the chip stays in STANDBY.
     *
     * @return {x, y, z} in µT
     */
    @Synchronized
    fun trigger(): DoubleArray {
        standby()
        readData() // clear a stale ZYXDR
        write(REG_CTRL_REG1, (readByte(REG_CTRL_REG1) and CTRL1_AC.inv()) or CTRL1_TM)
        return readField()
    }

    /**
     * Enables or disables Fast Read (FR): only the MSB registers are read, so the resolution is
     * 256 counts (25.6 µT). The chip passes through STANDBY and its mode is restored.
     *
     * @param on `true` for 8-bit reads
     */
    @Synchronized
    fun setFastRead(on: Boolean) {
        var c = readByte(REG_CTRL_REG1) and (CTRL1_TM or CTRL1_FR).inv()
        if (on) c = c or CTRL1_FR
        writeCtrl1(c)
        fast = on
    }

    /**
     * Selects raw data (no user offset; the factory calibration stays applied) or
     * offset-corrected data (RAW bit).
     *
     * @param raw `true` sets RAW
     */
    @Synchronized
    fun setRawMode(raw: Boolean) {
        rawMode = raw
        writeCtrl2(0)
    }

    /**
     * Writes the user offset registers (applied when RAW = 0).
     *
     * @param x X offset in counts (±10000)
     * @param y Y offset in counts (±10000)
     * @param z Z offset in counts (±10000)
     * @throws IllegalArgumentException if an offset is outside ±10000
     */
    @Synchronized
    fun setOffsets(x: Int, y: Int, z: Int) {
        val d = ByteArray(6)
        intArrayOf(x, y, z).forEachIndexed { i, v ->
            require(v in -OFFSET_LIMIT..OFFSET_LIMIT) { "offset must be within ±10000 counts" }
            val w = (v shl 1) and 0xFFFF
            d[2 * i] = (w shr 8).toByte()
            d[2 * i + 1] = w.toByte()
        }
        connection.write(REG_OFF_X_MSB, d)
    }

    /**
     * Reads the user offset registers.
     *
     * @return {x, y, z} offsets in counts
     */
    @Synchronized
    fun getOffsets(): IntArray {
        val d = connection.read(REG_OFF_X_MSB, 6)
        return IntArray(3) { (((d[2 * it].toInt() and 0xFF) shl 8) or (d[2 * it + 1].toInt() and 0xFF)).toShort().toInt() shr 1 }
    }

    /**
     * Hard-iron calibration: rotate the board through all orientations while it samples raw
     * readings (RAW = 1); (max + min) / 2 per axis is stored in the offset registers and the
     * previous RAW setting restored.
     *
     * @param samples number of readings (at 80 Hz, 100 samples take 1.25 s)
     * @return the stored {x, y, z} offsets in counts
     * @throws IllegalArgumentException if [samples] < 1
     */
    @Synchronized
    fun calibrateOffsets(samples: Int = 100): IntArray {
        require(samples >= 1) { "samples must be >= 1" }
        val wasRaw = rawMode
        setRawMode(true)
        val lo = intArrayOf(32767, 32767, 32767)
        val hi = intArrayOf(-32768, -32768, -32768)
        try {
            repeat(samples) {
                val r = readRaw()
                for (i in 0 until 3) {
                    lo[i] = minOf(lo[i], r[i])
                    hi[i] = maxOf(hi[i], r[i])
                }
            }
        } finally {
            setRawMode(wasRaw)
        }
        val off = IntArray(3) { ((lo[it] + hi[it]) / 2).coerceIn(-OFFSET_LIMIT, OFFSET_LIMIT) }
        setOffsets(off[0], off[1], off[2])
        return off
    }

    /**
     * Reads the die temperature (1 °C/LSB, offset not trimmed).
     *
     * @return temperature in °C
     */
    @Synchronized
    fun readTemperature(): Double = connection.read(REG_DIE_TEMP, 1)[0].toDouble()

    /** Reads DR_STATUS (ZYXOW … XDR flags). */
    @Synchronized
    fun readStatus(): Int = readByte(REG_DR_STATUS)

    /**
     * One-shot magnetic sensor reset (Mag_RST); waits until it self-clears.
     *
     * @throws MAG3110Exception if Mag_RST does not clear within 100 ms
     */
    @Synchronized
    fun sensorReset() {
        writeCtrl2(CTRL2_MAG_RST)
        var waited = 0L
        while (readByte(REG_CTRL_REG2) and CTRL2_MAG_RST != 0) {
            if (waited >= TIMEOUT_MS) throw MAG3110Exception("MAG3110 sensor reset timeout")
            sleeper(1)
            waited++
        }
    }

    /** Reads the device ID (WHO_AM_I, 0xC4). */
    @Synchronized
    fun whoAmI(): Int = readByte(REG_WHO_AM_I)

    /**
     * Compass heading from atan2(y, x) of a fresh reading (board level, no tilt compensation).
     *
     * @return heading in degrees, 0–360
     */
    @Synchronized
    fun heading(): Double {
        val f = readField()
        return (Math.toDegrees(atan2(f[1], f[0])) + 360.0) % 360.0
    }

    /** Reports whether ZYXDR is set (reads DR_STATUS only; does not clear INT1). */
    @Synchronized
    fun pollInterrupt(): Boolean = readByte(REG_DR_STATUS) and DR_ZYXDR != 0

    /**
     * Subscribes to INT1 using `connection.intPin()` (rising edge) or a polling thread at the ODR
     * period.
     *
     * @param callback receives the field in µT for every new sample
     * @param intPin INT1 pin to arm, or `null` to force the polling fallback
     */
    fun onInterrupt(callback: (Double, Double, Double) -> Unit, intPin: InputPin? = connection.intPin()) {
        offInterrupt()
        val periodMs = maxOf(1L, (1000.0 / getRate()[0]).roundToLong())
        synchronized(this) { this.callback = callback }
        if (intPin != null) {
            this.intPin = intPin
            intPin.onEdge(edgeHandler, EdgeTrigger.RISING)
            synchronized(this) { readData() } // clear a pending INT1
        } else {
            polling = true
            pollThread = Thread({
                while (polling) {
                    try {
                        if (pollInterrupt()) handleEdge()
                    } catch (_: IOException) {
                        // retry on the next period
                    }
                    try {
                        Thread.sleep(periodMs)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        return@Thread
                    }
                }
            }, "mag3110-poll").also {
                it.isDaemon = true
                it.start()
            }
        }
    }

    /** Unsubscribes and stops the polling thread. */
    fun offInterrupt() {
        synchronized(this) { callback = null }
        intPin?.offEdge(edgeHandler)
        intPin = null
        polling = false
        pollThread?.interrupt()
        pollThread = null
    }

    @Synchronized
    private fun handleEdge() {
        val cb = callback ?: return
        val f = try {
            toUt(readData())
        } catch (_: IOException) {
            return
        }
        cb(f[0], f[1], f[2])
    }
}
