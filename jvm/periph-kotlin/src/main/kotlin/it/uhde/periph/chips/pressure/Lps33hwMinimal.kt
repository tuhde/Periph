package it.uhde.periph.chips.pressure

import it.uhde.periph.connection.RegisterConnection

/**
 * LPS33HW — water-resistant MEMS absolute pressure sensor (minimal driver).
 *
 * Register- and wire-compatible with the LPS22HB; this class only changes the
 * chip name used in error messages. I²C address 0x5C (SA0=GND) or 0x5D (SA0=VDD).
 */
open class Lps33hwMinimal(connection: RegisterConnection) : Lps22hbMinimal(connection) {
    override val chipName: String get() = "LPS33HW"

    companion object {
        // Register-compatible with the LPS22HB: the constants are re-exported under this class.
        const val REG_INTERRUPT_CFG = Lps22hbMinimal.REG_INTERRUPT_CFG
        const val REG_THS_P_L = Lps22hbMinimal.REG_THS_P_L
        const val REG_THS_P_H = Lps22hbMinimal.REG_THS_P_H
        const val REG_WHO_AM_I = Lps22hbMinimal.REG_WHO_AM_I
        const val REG_CTRL_REG1 = Lps22hbMinimal.REG_CTRL_REG1
        const val REG_CTRL_REG2 = Lps22hbMinimal.REG_CTRL_REG2
        const val REG_CTRL_REG3 = Lps22hbMinimal.REG_CTRL_REG3
        const val REG_FIFO_CTRL = Lps22hbMinimal.REG_FIFO_CTRL
        const val REG_REF_P_XL = Lps22hbMinimal.REG_REF_P_XL
        const val REG_REF_P_L = Lps22hbMinimal.REG_REF_P_L
        const val REG_REF_P_H = Lps22hbMinimal.REG_REF_P_H
        const val REG_RPDS_L = Lps22hbMinimal.REG_RPDS_L
        const val REG_RPDS_H = Lps22hbMinimal.REG_RPDS_H
        const val REG_RES_CONF = Lps22hbMinimal.REG_RES_CONF
        const val REG_INT_SOURCE = Lps22hbMinimal.REG_INT_SOURCE
        const val REG_FIFO_STATUS = Lps22hbMinimal.REG_FIFO_STATUS
        const val REG_STATUS = Lps22hbMinimal.REG_STATUS
        const val REG_PRESS_XL = Lps22hbMinimal.REG_PRESS_XL
        const val REG_PRESS_L = Lps22hbMinimal.REG_PRESS_L
        const val REG_PRESS_H = Lps22hbMinimal.REG_PRESS_H
        const val REG_TEMP_L = Lps22hbMinimal.REG_TEMP_L
        const val REG_TEMP_H = Lps22hbMinimal.REG_TEMP_H
        const val REG_LPFP_RES = Lps22hbMinimal.REG_LPFP_RES
        const val CHIP_ID = Lps22hbMinimal.CHIP_ID
        const val STATUS_P_DA = Lps22hbMinimal.STATUS_P_DA
        const val STATUS_T_DA = Lps22hbMinimal.STATUS_T_DA
        const val CTRL_REG1_DEFAULT = Lps22hbMinimal.CTRL_REG1_DEFAULT
        const val CTRL_REG2_RESET = Lps22hbMinimal.CTRL_REG2_RESET
        const val CTRL_REG2_DEFAULT = Lps22hbMinimal.CTRL_REG2_DEFAULT
    }
}
