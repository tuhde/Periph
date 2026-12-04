package it.uhde.periph.chips.magnetometer

import it.uhde.periph.connection.OutputPin
import it.uhde.periph.connection.RegisterConnection

/**
 * IST8310 full driver — raw data, status flags, averaging, software and hardware reset,
 * hard-iron offset and heading. Extends [IST8310Minimal].
 *
 * @param connection register connection bound to 0x0C–0x0F
 * @param rstPin optional OutputPin on RSTN (active low), driven high here and pulsed by [resetPin]
 */
open class IST8310Full @JvmOverloads constructor(
    connection: RegisterConnection,
    private val rstPin: OutputPin? = null,
) : IST8310Minimal(connection) {

    private val offset = doubleArrayOf(0.0, 0.0, 0.0)

    init {
        rstPin?.set(true)
    }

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
     * Measures and returns the raw signed counts (3.3 LSB/µT).
     *
     * @return {x, y, z} counts
     */
    @Synchronized
    fun readRaw(): IntArray = measureRaw()

    /**
     * Compass heading from a fresh measurement (sensor plane level).
     *
     * @param declinationDeg magnetic declination added to the heading, degrees
     * @return heading in degrees, 0–360
     */
    @JvmOverloads
    fun heading(declinationDeg: Double = 0.0): Double {
        val f = readField()
        return (Math.toDegrees(Math.atan2(f[1], f[0])) + declinationDeg + 360.0) % 360.0
    }

    /** Reports whether a measurement is ready (STAT1 bit 0, DRDY). */
    @Synchronized
    fun dataReady(): Boolean = readByte(REG_STAT1) and STAT1_DRDY != 0

    /** Reports whether data was overwritten before being read (STAT1 bit 1, DOR). */
    @Synchronized
    fun dataOverrun(): Boolean = readByte(REG_STAT1) and STAT1_DOR != 0

    /**
     * Sets the samples averaged per measurement (AVGCNTL).
     *
     * @param xzSamples samples on X and Z: 1, 2, 4, 8 or 16
     * @param ySamples samples on Y: 1, 2, 4, 8 or 16
     * @throws IllegalArgumentException on any other count
     */
    @Synchronized
    fun setAveraging(xzSamples: Int, ySamples: Int) {
        val codes = mapOf(1 to 0, 2 to 1, 4 to 2, 8 to 3, 16 to 4)
        val xz = codes[xzSamples]
        val y = codes[ySamples]
        require(xz != null && y != null) { "averaging must be 1, 2, 4, 8 or 16 samples" }
        write(REG_AVGCNTL, (y shl 3) or xz)
    }

    /** Software reset (CNTL2 SRST), waits 50 ms and re-applies the Minimal defaults. */
    @Synchronized
    fun softReset() {
        write(REG_CNTL2, CNTL2_SRST)
        sleep(RESET_MS)
        applyDefaults()
    }

    /**
     * Pulses RSTN low, waits 50 ms and re-applies the Minimal defaults.
     *
     * @throws IllegalStateException if no RSTN pin was given
     */
    @Synchronized
    fun resetPin() {
        val pin = checkNotNull(rstPin) { "resetPin() requires an RSTN pin" }
        pin.set(false)
        sleep(1)
        pin.set(true)
        sleep(RESET_MS)
        applyDefaults()
    }

    /** Reads the device ID (WAI, 0x10). */
    @Synchronized
    fun whoAmI(): Int = readByte(REG_WAI)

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

    /** The software hard-iron offset {x, y, z} in µT. */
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
    @JvmOverloads
    fun calibrate(seconds: Double = 10.0): DoubleArray {
        offset.fill(0.0)
        var lo: DoubleArray? = null
        var hi: DoubleArray? = null
        val end = elapsedMs + (seconds * 1000).toLong()
        while (true) {
            try {
                val f = toUt(measureRaw())
                if (lo == null || hi == null) {
                    lo = f.clone()
                    hi = f.clone()
                } else {
                    for (i in 0..2) {
                        lo[i] = minOf(lo[i], f[i])
                        hi[i] = maxOf(hi[i], f[i])
                    }
                }
            } catch (e: IST8310Exception) {
                // skip timed-out samples
            }
            if (elapsedMs >= end) break
            sleep(10)
        }
        if (lo != null && hi != null) {
            for (i in 0..2) offset[i] = (lo[i] + hi[i]) / 2
        }
        return offset.clone()
    }
}
