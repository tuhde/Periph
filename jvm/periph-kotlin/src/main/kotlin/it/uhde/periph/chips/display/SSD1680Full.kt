package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn
import java.io.IOException

/**
 * SSD1680 black/white/red e-paper controller — full driver.
 *
 * Extends [SSD1680Minimal] with drawing helpers, RAM-window updates, update mode,
 * mirroring and gate scan order, gate/source/VCOM voltages, border, soft start,
 * temperature sensor, a user waveform and a raw command.
 *
 * @param connection display connection
 * @param width pixels per row, a multiple of 8, 8..176
 * @param height rows, 1..296
 * @param busyTimeoutMs limit for every BUSY wait, `<= 0` for no limit
 */
open class SSD1680Full @JvmOverloads constructor(
    connection: DisplayConn,
    width: Int = MAX_WIDTH,
    height: Int = MAX_HEIGHT,
    busyTimeoutMs: Long = 30_000L,
) : SSD1681Full(connection, width, height, busyTimeoutMs, MAX_WIDTH, MAX_HEIGHT) {

    companion object {
        const val BLACK = SSD1681Minimal.BLACK
        const val WHITE = SSD1681Minimal.WHITE
        const val RED = SSD1681Minimal.RED
        const val MODE_COLOR = SSD1681Minimal.MODE_COLOR
        const val MODE_BW = SSD1681Minimal.MODE_BW
        const val MAX_WIDTH = 176
        const val MAX_HEIGHT = 296
        const val CMD_UPDATE_CTRL1 = 0x21
    }

    override val chipName: String get() = "SSD1680"

    /** Source output range: `false` for S0..S175, `true` for S8..S167. */
    fun setSourceOutputMode(narrow: Boolean) {
        command(CMD_UPDATE_CTRL1, 0x00, if (narrow) 0x80 else 0x00)
    }
}
