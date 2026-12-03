package it.uhde.periph.chips.display

import it.uhde.periph.connection.Connection

/**
 * PCF8566 — full driver: extends [PCF8566Minimal] with display enable, drive mode and bias,
 * power-saving mode, blinking, RAM bank selection and device select for cascaded drivers.
 *
 * Every mode-set command is rebuilt from the driver's copy of E, LP, bias and drive mode, so
 * changing one field keeps the others.
 *
 * @param connection plain I2C connection bound to 0x3E or 0x3F
 */
class PCF8566Full(connection: Connection) : PCF8566Minimal(connection) {

    companion object {
        /** Blink off. */
        const val BLINK_OFF = 0
        /** Blink at about 2 Hz. */
        const val BLINK_2_HZ = 1
        /** Blink at about 1 Hz. */
        const val BLINK_1_HZ = 2
        /** Blink at about 0.5 Hz. */
        const val BLINK_0_5_HZ = 3
        /** 1/3 bias. */
        const val BIAS_1_3 = 0
        /** 1/2 bias. */
        const val BIAS_1_2 = 1
    }

    private var enabled = true
    private var powerSaving = false
    private var bias = BIAS_1_3

    private fun sendMode() {
        var mode = CMD_MODE_SET or MODE_CODES[backplanes]
        if (powerSaving) mode = mode or MODE_LP
        if (enabled) mode = mode or MODE_E
        if (bias == BIAS_1_2) mode = mode or MODE_B
        writeCmd(mode)
    }

    /** Enables the display (mode set with E = 1). */
    fun enable() {
        enabled = true
        sendMode()
    }

    /** Blanks the display (E = 0); the RAM contents are kept. */
    fun disable() {
        enabled = false
        sendMode()
    }

    /**
     * Sets the drive mode and bias; display enable and power-saving are kept.
     *
     * @param backplanes 1 (static), 2 (1:2), 3 (1:3) or 4 (1:4 multiplex)
     * @param bias [BIAS_1_3] (default) or [BIAS_1_2]
     * @throws IllegalArgumentException if an argument is out of range
     */
    fun setMode(backplanes: Int, bias: Int = BIAS_1_3) {
        require(backplanes in 1..4) { "backplanes must be 1..4" }
        require(bias == BIAS_1_3 || bias == BIAS_1_2) { "bias must be 0 or 1" }
        this.backplanes = backplanes
        this.bias = bias
        sendMode()
    }

    /**
     * Switches power-saving mode (LP bit) on or off.
     *
     * @param on true for power-saving mode, false for normal mode
     */
    fun setPowerSaving(on: Boolean) {
        powerSaving = on
        sendMode()
    }

    /**
     * Sets blinking.
     *
     * @param frequency 0 = off, 1 ≈ 2 Hz, 2 ≈ 1 Hz, 3 ≈ 0.5 Hz (at 200 kHz)
     * @param alternateBank alternate-RAM-bank blinking (static and 1:2 only)
     * @throws IllegalArgumentException if [frequency] is outside 0–3
     */
    fun setBlink(frequency: Int, alternateBank: Boolean = false) {
        require(frequency in 0..3) { "frequency must be 0..3" }
        writeCmd(CMD_BLINK or (if (alternateBank) 0x04 else 0) or frequency)
    }

    /**
     * Selects the RAM bank written to and the bank displayed (static and 1:2 only).
     *
     * @param inputBank 0 or 1: bank that stores arriving display data
     * @param outputBank 0 or 1: bank that is displayed
     * @throws IllegalArgumentException if a bank is not 0 or 1
     */
    fun setBank(inputBank: Int, outputBank: Int) {
        require(inputBank in 0..1 && outputBank in 0..1) { "bank must be 0 or 1" }
        writeCmd(CMD_BANK_SELECT or (inputBank shl 1) or outputBank)
    }

    /**
     * Sets the subaddress counter (cascaded drivers).
     *
     * @param subaddress 0–7; must match the A0–A2 pins of the target device
     * @throws IllegalArgumentException if [subaddress] is outside 0–7
     */
    fun deviceSelect(subaddress: Int) {
        require(subaddress in 0..7) { "subaddress must be 0..7" }
        writeCmd(CMD_DEVICE_SELECT or subaddress)
    }

    /**
     * Returns the RAM columns one data byte covers in the current mode.
     *
     * @return 8 (static), 4 (1:2), 3 (1:3) or 2 (1:4)
     */
    fun columnsPerByte(): Int = COLUMNS_PER_BYTE[backplanes]
}
