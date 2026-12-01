package it.uhde.periph.chips.light

import it.uhde.periph.connection.RegisterConnection
import java.io.IOException

/**
 * VEML6075 full interface — extends [Veml6075Minimal] with the single channels,
 * the compensation channels, irradiance, integration time, the high-dynamic
 * setting, shutdown, active-force mode and trigger, the UV-index coefficients and
 * the device ID. UV_CONF fields are changed by read-modify-write; the reserved
 * bits and UV_TRIG are written as 0.
 *
 * @param connection I²C register connection bound to the device (0x10)
 * @throws IOException on bus error or an unexpected ID
 */
class Veml6075Full(connection: RegisterConnection) : Veml6075Minimal(connection) {

    companion object {
        private const val UV_IT_MASK = 0x0070
        private const val HD = 0x0008
        private const val UV_TRIG = 0x0004
        private const val UV_AF = 0x0002
        private const val SD = 0x0001
        private const val CONF_MASK = 0x007F

        /** Integration times in ms, indexed by UV_IT (codes 5–7 are reserved). */
        private val IT_MS = intArrayOf(50, 100, 200, 400, 800)

        /** Datasheet responsivity at 50 ms in counts per µW/cm². */
        private const val UVA_RESPONSIVITY = 0.93
        private const val UVB_RESPONSIVITY = 2.1
        private const val RESPONSIVITY_IT_MS = 50.0

        /** 1 µW/cm² = 0.01 W/m². */
        private const val UW_CM2_TO_W_M2 = 0.01
    }

    private fun updateConf(mask: Int, value: Int) {
        val conf = readWord(REG_UV_CONF) and CONF_MASK and UV_TRIG.inv()
        writeWord(REG_UV_CONF, (conf and mask.inv()) or (value and mask))
    }

    private fun irradiance(counts: Int, responsivity: Double): Double =
        counts / (responsivity * itMs / RESPONSIVITY_IT_MS) * UW_CM2_TO_W_M2

    /**
     * Read the raw UVA output.
     *
     * @return UVA_DATA counts (0–65535)
     * @throws IOException on bus error
     */
    fun readUva(): Int = readWord(REG_UVA_DATA)

    /**
     * Read the raw UVB output.
     *
     * @return UVB_DATA counts (0–65535)
     * @throws IOException on bus error
     */
    fun readUvb(): Int = readWord(REG_UVB_DATA)

    /**
     * Read the two compensation channels.
     *
     * @return (uvcomp1, uvcomp2) counts — visible and infrared response
     * @throws IOException on bus error
     */
    fun readComp(): Pair<Int, Int> = Pair(readWord(REG_UVCOMP1_DATA), readWord(REG_UVCOMP2_DATA))

    /**
     * Read the four raw data channels.
     *
     * @return UVA, UVB, UVcomp1 and UVcomp2 counts
     * @throws IOException on bus error
     */
    fun readAll(): Channels = readChannels()

    /**
     * Read the compensated UV index.
     *
     * @return dimensionless UV index
     * @throws IOException on bus error
     */
    fun readUvIndex(): Double = uvIndex(readChannels())

    /**
     * Read the UVA irradiance from the datasheet responsivity (0.93 counts per
     * µW/cm² at 50 ms, scaled by the integration time); not compensated.
     *
     * @return irradiance in W/m²
     * @throws IOException on bus error
     */
    fun readUvaIrradiance(): Double = irradiance(readUva(), UVA_RESPONSIVITY)

    /**
     * Read the UVB irradiance from the datasheet responsivity (2.1 counts per
     * µW/cm² at 50 ms, scaled by the integration time); not compensated.
     *
     * @return irradiance in W/m²
     * @throws IOException on bus error
     */
    fun readUvbIrradiance(): Double = irradiance(readUvb(), UVB_RESPONSIVITY)

    /**
     * Set the integration time (UV_IT). Wait one integration time before the next read.
     *
     * @param milliseconds 50, 100, 200, 400 or 800
     * @throws IllegalArgumentException for other values
     * @throws IOException on bus error
     */
    fun setIntegrationTime(milliseconds: Int) {
        val code = IT_MS.indexOf(milliseconds)
        require(code >= 0) { "milliseconds must be 50, 100, 200, 400 or 800" }
        updateConf(UV_IT_MASK, code shl 4)
        itMs = milliseconds
    }

    /**
     * Read the integration time (UV_IT).
     *
     * @return 50, 100, 200, 400 or 800 ms
     * @throws IOException on bus error or a reserved UV_IT code
     */
    fun getIntegrationTime(): Int {
        val code = (readWord(REG_UV_CONF) and UV_IT_MASK) shr 4
        if (code >= IT_MS.size) throw IOException("VEML6075: UV_IT holds a reserved code")
        itMs = IT_MS[code]
        return itMs
    }

    /**
     * Select the high (`true`) or normal (`false`) dynamic setting (HD).
     *
     * @param on true for the high dynamic setting
     * @throws IOException on bus error
     */
    fun setHighDynamic(on: Boolean) = updateConf(HD, if (on) HD else 0)

    /**
     * Power the sensor on (SD = 0); wait one integration time before reading.
     *
     * @throws IOException on bus error
     */
    fun powerOn() = updateConf(SD, 0)

    /**
     * Shut the sensor down (SD = 1, 0.8 µA); the last results are kept.
     *
     * @throws IOException on bus error
     */
    fun shutdown() = updateConf(SD, SD)

    /**
     * Select active-force mode (`true`, measure only on trigger) or continuous mode (UV_AF).
     *
     * @param on true for active-force mode
     * @throws IOException on bus error
     */
    fun setActiveForce(on: Boolean) = updateConf(UV_AF, if (on) UV_AF else 0)

    /**
     * Trigger one measurement in active-force mode (UV_TRIG = 1, cleared by the
     * chip), wait one integration time and read the four channels.
     *
     * @return UVA, UVB, UVcomp1 and UVcomp2 counts
     * @throws IOException on bus error
     */
    fun trigger(): Channels {
        updateConf(UV_TRIG, UV_TRIG)
        sleepMeasurement(itMs)
        return readChannels()
    }

    /**
     * Override the UV-index coefficients; the responses apply at 100 ms and are
     * scaled to the current integration time.
     *
     * @param a UVcomp1 weight in the UVA compensation (default 2.22)
     * @param b UVcomp2 weight in the UVA compensation (default 1.33)
     * @param c UVcomp1 weight in the UVB compensation (default 2.95)
     * @param d UVcomp2 weight in the UVB compensation (default 1.74)
     * @param uvaResponse UV index per compensated UVA count (default 0.001461)
     * @param uvbResponse UV index per compensated UVB count (default 0.002591)
     */
    fun setCompensationCoefficients(a: Double, b: Double, c: Double, d: Double, uvaResponse: Double, uvbResponse: Double) {
        this.a = a
        this.b = b
        this.c = c
        this.d = d
        this.uvaResponse = uvaResponse
        this.uvbResponse = uvbResponse
    }

    /**
     * Read the ID register.
     *
     * @return the full ID word (low byte 0x26; the high byte carries the company
     *   code, slave-address bits and version code)
     * @throws IOException on bus error
     */
    fun deviceId(): Int = readWord(REG_ID)
}
