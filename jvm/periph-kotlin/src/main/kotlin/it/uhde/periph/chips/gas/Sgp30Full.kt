package it.uhde.periph.chips.gas

import it.uhde.periph.connection.Connection
import kotlin.math.floor

/**
 * Raw SGP30 H₂ and ethanol signals.
 *
 * @property h2 H₂ signal, raw ticks
 * @property ethanol ethanol signal, raw ticks
 */
data class Sgp30RawSignals(val h2: Int, val ethanol: Int)

/**
 * SGP30 algorithm baseline words.
 *
 * @property co2eq CO₂eq baseline
 * @property tvoc TVOC baseline
 */
data class Sgp30Baseline(val co2eq: Int, val tvoc: Int)

/**
 * SGP30 — full driver: extends [Sgp30Minimal] with single values, the raw H₂/ethanol signals,
 * baseline read-out and restore, absolute-humidity compensation (direct or from relative humidity
 * and temperature), the self-test, feature set, serial ID, the general-call soft reset and raw
 * command access.
 *
 * @param connection plain I²C connection bound to address 0x58
 */
open class Sgp30Full(connection: Connection) : Sgp30Minimal(connection) {

    /**
     * Measures and returns the CO₂ equivalent (one air-quality measurement).
     *
     * @return CO₂eq in ppm (400–60000)
     */
    fun readCo2eq(): Int = read().co2eqPpm

    /**
     * Measures and returns the total VOC (one air-quality measurement).
     *
     * @return TVOC in ppb (0–60000)
     */
    fun readTvoc(): Int = read().tvocPpb

    /**
     * Reads the raw signals (`Measure_raw_signals`, 0x2050, 25 ms);
     * `ln(c / c_ref) = (s_ref - s_out) / 512`.
     *
     * @return H₂ and ethanol signal ticks
     */
    @Synchronized
    fun readRaw(): Sgp30RawSignals {
        val w = readWords(CMD_MEASURE_RAW, 2, RAW_MS)
        return Sgp30RawSignals(w[0], w[1])
    }

    /**
     * Reads the algorithm baseline (`Get_baseline`, 0x2015, 10 ms). Store it in non-volatile
     * memory and restore it with [setBaseline] after [initAirQuality].
     *
     * @return CO₂eq and TVOC baseline words
     */
    @Synchronized
    fun getBaseline(): Sgp30Baseline {
        val w = readWords(CMD_GET_BASELINE, 2, BASELINE_MS)
        return Sgp30Baseline(w[0], w[1])
    }

    /**
     * Restores the algorithm baseline (`Set_baseline`, 0x201E, 10 ms); only valid after
     * `Init_air_quality`. The chip takes (TVOC, CO₂eq); the driver hides the swap.
     *
     * @param co2eq CO₂eq baseline word from [getBaseline]
     * @param tvoc TVOC baseline word from [getBaseline]
     * @throws IllegalArgumentException if a value is not 0–0xFFFF
     */
    @Synchronized
    fun setBaseline(co2eq: Int, tvoc: Int) {
        require(co2eq in 0..0xFFFF && tvoc in 0..0xFFFF) { "baseline values must be 0..0xFFFF" }
        command(CMD_SET_BASELINE, tvoc, co2eq)
        sleep(BASELINE_MS)
    }

    /**
     * Sets the absolute humidity for compensation (`Set_humidity`, 0x2061), sent as
     * `round(g/m³ × 256)` (8.8 fixed point); 0 turns the compensation off.
     *
     * @param absoluteHumidityGM3 absolute humidity in g/m³, 0 or 1/256–255.996
     * @throws IllegalArgumentException if the value does not fit the 8.8 word
     */
    @Synchronized
    fun setHumidity(absoluteHumidityGM3: Double) {
        require(absoluteHumidityGM3 >= 0) { "absoluteHumidityGM3 must be 0..255.996" }
        val scaled = floor(absoluteHumidityGM3 * 256.0 + 0.5)
        require(scaled <= 0xFFFF) { "absoluteHumidityGM3 must be 0..255.996" }
        command(CMD_SET_HUMIDITY, scaled.toInt())
        sleep(HUMIDITY_MS)
    }

    /**
     * Converts relative humidity and temperature to absolute humidity ([absoluteHumidity]) and
     * sets it.
     *
     * @param humidityRh relative humidity, %RH (0–100)
     * @param temperatureC temperature, °C
     * @return the absolute humidity sent, g/m³
     */
    @Synchronized
    fun setHumidityFromRh(humidityRh: Double, temperatureC: Double): Double {
        val ah = absoluteHumidity(humidityRh, temperatureC)
        setHumidity(ah)
        return ah
    }

    /** Sends `Init_air_quality` (0x2003, 10 ms); restarts the 15 s initialisation phase. */
    @Synchronized
    fun initAirQuality() = initAirQualityCommand()

    /**
     * Runs the on-chip self-test (`Measure_test`, 0x2032, 220 ms). Production test — it disturbs
     * the running algorithm, so call [initAirQuality] afterwards.
     *
     * @return true if the result is 0xD400
     */
    @Synchronized
    fun selfTest(): Boolean = readWords(CMD_MEASURE_TEST, 1, TEST_MS)[0] == SELF_TEST_PASSED

    /**
     * Reads the feature-set version (0x202F, 10 ms).
     *
     * @return feature-set word, e.g. 0x0020
     */
    @Synchronized
    fun featureSet(): Int = readWords(CMD_GET_FEATURE_SET, 1, FEATURE_MS)[0]

    /**
     * Reads the 48-bit serial ID (0x3682, 0.5 ms).
     *
     * @return `word0 << 32 | word1 << 16 | word2`
     */
    @Synchronized
    fun serialId(): Long {
        val w = readWords(CMD_GET_SERIAL_ID, 3, SERIAL_MS)
        return (w[0].toLong() shl 32) or (w[1].toLong() shl 16) or w[2].toLong()
    }

    /**
     * Sends the general-call soft reset (0x06 to address 0x00), waits 1 ms and re-runs
     * [initAirQuality]. The reset reaches every device on the bus that supports the general call
     * — use a dedicated bus.
     *
     * @param generalCall plain connection bound to I²C address 0x00
     * @throws Sgp30Exception if no general-call connection is given
     */
    @Synchronized
    fun softReset(generalCall: Connection?) {
        if (generalCall == null) throw Sgp30Exception("SGP30 soft reset needs a connection bound to address 0x00")
        generalCall.write(byteArrayOf(GENERAL_CALL_RESET.toByte()))
        sleep(RESET_MS)
        initAirQualityCommand()
    }

    /**
     * Raw read: writes a 16-bit command, waits 10 ms and reads one CRC-checked word.
     *
     * @param command 16-bit command code
     * @return the response word
     * @throws IllegalArgumentException if command is not 0–0xFFFF
     */
    @Synchronized
    fun readWord(command: Int): Int {
        require(command in 0..0xFFFF) { "command must be 0..0xFFFF" }
        return readWords(command, 1, CMD_MS)[0]
    }

    /**
     * Raw write: a 16-bit command followed by parameter words, each with its CRC appended by the
     * driver; waits 10 ms.
     *
     * @param command 16-bit command code
     * @param data parameter bytes without CRCs (MSB-first words), an even number
     * @throws IllegalArgumentException if command is not 0–0xFFFF or data has an odd length
     */
    @Synchronized
    @JvmOverloads
    fun writeCommand(command: Int, data: ByteArray = ByteArray(0)) {
        require(command in 0..0xFFFF) { "command must be 0..0xFFFF" }
        require(data.size % 2 == 0) { "data must hold whole 16-bit words" }
        val words = IntArray(data.size / 2) { ((data[2 * it].toInt() and 0xFF) shl 8) or (data[2 * it + 1].toInt() and 0xFF) }
        command(command, *words)
        sleep(CMD_MS)
    }
}
