package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn

/**
 * IL0398 black/white e-paper controller — full driver.
 *
 * Extends [Il0398Minimal] with drawing helpers, partial-window updates,
 * pixel mode / scan direction, power and VCOM settings, frame
 * rate, user LUTs and the read commands (status, temperature, revision, VCOM,
 * low power, OTP).
 *
 * Register layouts follow the IL0389 datasheet; see `specs/display/il0398.md`. The `read*`
 * methods need a half-duplex wire mode; with a SIMPLEX connection they throw
 * [UnsupportedOperationException].
 *
 * @param connection display connection
 * @param width pixels per row, a multiple of 8, 8..400
 * @param height rows, 1..300
 * @param busyTimeoutMs limit for every BUSY_N wait, `<= 0` for no limit
 */
open class Il0398Full @JvmOverloads constructor(
    connection: DisplayConn,
    width: Int = MAX_WIDTH,
    height: Int = MAX_HEIGHT,
    busyTimeoutMs: Long = 30_000L,
) : Uc8176Full(connection, width, height, busyTimeoutMs) {

    companion object {
        const val BLACK = Uc8176Minimal.BLACK
        const val WHITE = Uc8176Minimal.WHITE
        const val RED = Uc8176Minimal.RED
        const val MODE_KW = Uc8176Minimal.MODE_KW
        const val MODE_KWR = Uc8176Minimal.MODE_KWR
        const val MAX_WIDTH = Uc8176Minimal.MAX_WIDTH
        const val MAX_HEIGHT = Uc8176Minimal.MAX_HEIGHT
    }

    override val chipName: String get() = "IL0398"
}
