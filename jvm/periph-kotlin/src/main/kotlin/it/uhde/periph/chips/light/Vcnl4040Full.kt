package it.uhde.periph.chips.light

import it.uhde.periph.connection.RegisterConnection
import java.io.IOException

/**
 * VCNL4040 full interface — extends [Vcnl4040Minimal] with the raw ALS and white
 * channels, ALS and PS configuration, thresholds, cancellation, active-force and
 * logic-output modes, power control, status and interrupt delivery. Fields that
 * share a word (0x03, 0x04) are changed by read-modify-write.
 *
 * @param connection I²C register connection bound to the device (0x60)
 * @throws IOException on bus error or an unexpected ID
 */
class Vcnl4040Full(connection: RegisterConnection) : Vcnl4x00Full(connection) {

    private companion object {
        const val WHITE_EN = 0x8000 // active low: 0 = white channel enabled
    }

    override val chip: Vcnl4x00Chip get() = Vcnl4040Minimal.CHIP

    /**
     * Enable or disable sunlight cancellation (PS_SC_EN).
     *
     * @param on true enables it
     * @throws IOException on bus error
     */
    fun setPsSunlightCancel(on: Boolean) = setBit(REG_PS_CONF3_MS, PS_SC_EN, on)

    /**
     * Enable or disable the white channel (WHITE_EN is active low: true writes 0).
     *
     * @param on true enables it
     * @throws IOException on bus error
     */
    fun setWhiteChannel(on: Boolean) = setBit(REG_PS_CONF3_MS, WHITE_EN, !on)
}
