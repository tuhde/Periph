package it.uhde.periph.chips.pressure

import it.uhde.periph.connection.RegisterConnection

/**
 * LPS33HW — full driver. Extends [Lps22hbFull] (the LPS33HW is register-compatible
 * with the LPS22HB) with the LPS33HW chip name in error messages.
 */
class Lps33hwFull(connection: RegisterConnection) : Lps22hbFull(connection) {
    override val chipName: String get() = "LPS33HW"

    companion object {
        // Register-compatible with the LPS22HB: the constants are re-exported under this class.
        const val ODR_POWER_DOWN = Lps22hbFull.ODR_POWER_DOWN
        const val ODR_1_HZ = Lps22hbFull.ODR_1_HZ
        const val ODR_10_HZ = Lps22hbFull.ODR_10_HZ
        const val ODR_25_HZ = Lps22hbFull.ODR_25_HZ
        const val ODR_50_HZ = Lps22hbFull.ODR_50_HZ
        const val ODR_75_HZ = Lps22hbFull.ODR_75_HZ
        const val LPFP_BW_ODR_9 = Lps22hbFull.LPFP_BW_ODR_9
        const val LPFP_BW_ODR_20 = Lps22hbFull.LPFP_BW_ODR_20
        const val FIFO_MODE_BYPASS = Lps22hbFull.FIFO_MODE_BYPASS
        const val FIFO_MODE_FIFO = Lps22hbFull.FIFO_MODE_FIFO
        const val FIFO_MODE_STREAM = Lps22hbFull.FIFO_MODE_STREAM
        const val FIFO_MODE_STREAM_TO_FIFO = Lps22hbFull.FIFO_MODE_STREAM_TO_FIFO
        const val FIFO_MODE_BYPASS_TO_STREAM = Lps22hbFull.FIFO_MODE_BYPASS_TO_STREAM
        const val FIFO_MODE_DYNAMIC_STREAM = Lps22hbFull.FIFO_MODE_DYNAMIC_STREAM
        const val FIFO_MODE_BYPASS_TO_FIFO = Lps22hbFull.FIFO_MODE_BYPASS_TO_FIFO
        const val INT_S_DATA_SIGNALS = Lps22hbFull.INT_S_DATA_SIGNALS
        const val INT_S_PRESSURE_HIGH = Lps22hbFull.INT_S_PRESSURE_HIGH
        const val INT_S_PRESSURE_LOW = Lps22hbFull.INT_S_PRESSURE_LOW
        const val INT_S_PRESSURE_BOTH = Lps22hbFull.INT_S_PRESSURE_BOTH
        const val STATUS_P_DA_FLAG = Lps22hbFull.STATUS_P_DA_FLAG
        const val STATUS_T_DA_FLAG = Lps22hbFull.STATUS_T_DA_FLAG
        const val STATUS_P_OR_FLAG = Lps22hbFull.STATUS_P_OR_FLAG
        const val STATUS_T_OR_FLAG = Lps22hbFull.STATUS_T_OR_FLAG
    }
}
