package it.uhde.periph.chips.light

import it.uhde.periph.connection.RegisterConnection
import java.io.IOException

/**
 * VCNL4040 proximity sensor with ambient light sensor (Vishay) — minimal interface.
 *
 * Combines a proximity sensor (12- or 16-bit output, internal 940 nm IRED at
 * 50–200 mA), a 16-bit ambient-light sensor (0.0125–0.1 lx/count) and a white
 * channel. The I²C address is fixed at 0x60; every command code selects a
 * 16-bit register transferred low byte first. The constructor checks
 * ID = 0x0186, powers on the ALS (80 ms, 0.1 lx/count) and the PS (16 bit, duty
 * 1/160, 1T, 50 mA, white channel off) and waits 100 ms for the first ALS result.
 *
 * The VCNL4040 shares its register protocol with the VCNL4200 and reuses that driver
 * ([Vcnl4200Minimal]) with its own register addresses, value tables and defaults.
 *
 * @param connection I²C register connection bound to the device (0x60)
 * @throws IOException on bus error or an unexpected ID
 */
open class Vcnl4040Minimal(connection: RegisterConnection) : Vcnl4200Minimal(connection) {

    companion object {
        /** 7-bit I²C address (fixed). */
        const val DEFAULT_ADDRESS = 0x60
        /** Value of the ID register. */
        const val DEVICE_ID = 0x0186
        /** Interrupt source: PS dropped below PS_THDL (away). */
        const val SOURCE_PS_AWAY = 0x01
        /** Interrupt source: PS rose above PS_THDH (close). */
        const val SOURCE_PS_CLOSE = 0x02
        /** Interrupt source: ALS above ALS_THDH. */
        const val SOURCE_ALS_HIGH = 0x10
        /** Interrupt source: ALS below ALS_THDL. */
        const val SOURCE_ALS_LOW = 0x20
        /** INT_FLAG bit: the PS entered protection mode. */
        const val FLAG_PROTECTION = 0x40

        /** Percentage applied to every wait (100 = real time); shared with [Vcnl4200Minimal.waitPercent]. */
        @JvmStatic
        var waitPercent: Int
            get() = Vcnl4200Minimal.waitPercent
            set(value) {
                Vcnl4200Minimal.waitPercent = value
            }

        private val ALS_IT_MS = intArrayOf(80, 160, 320, 640)
        private val ALS_SENSITIVITY = doubleArrayOf(0.1, 0.05, 0.025, 0.0125)

        /** VCNL4040 parameters: ALS 80 ms on; PS duty 1/160, 1T, on, 16 bit; white off, 50 mA. */
        internal val CHIP = Vcnl4x00Chip(
            "VCNL4040", 0x0B, 0x0C, DEVICE_ID, 0xFFFF, 0x0000, 0x0880, 0x8000,
            ALS_IT_MS, ALS_SENSITIVITY, intArrayOf(40, 80, 160, 320), doubleArrayOf(1.0, 1.5, 2.0, 2.5, 3.0, 3.5, 4.0, 8.0),
            0x4000, 100, 20,
            "milliseconds must be 80, 160, 320 or 640", "ratio must be 40, 80, 160 or 320",
            "t must be 1, 1.5, 2, 2.5, 3, 3.5, 4 or 8",
        )

        /**
         * ALS resolution of an integration time.
         *
         * @param milliseconds 80, 160, 320 or 640
         * @return lx per count (0.1, 0.05, 0.025 or 0.0125)
         * @throws IllegalArgumentException for an invalid integration time
         */
        @JvmStatic
        fun alsSensitivity(milliseconds: Int): Double {
            val i = ALS_IT_MS.indexOf(milliseconds)
            require(i >= 0) { "milliseconds must be 80, 160, 320 or 640" }
            return ALS_SENSITIVITY[i]
        }

        /**
         * Maximum ALS detection range of an integration time.
         *
         * @param milliseconds 80, 160, 320 or 640
         * @return 65535 counts × the sensitivity, in lx (6553.5 … 819.2)
         * @throws IllegalArgumentException for an invalid integration time
         */
        @JvmStatic
        fun alsMaxRange(milliseconds: Int): Double = 65535 * alsSensitivity(milliseconds)
    }

    override val chip: Vcnl4x00Chip get() = CHIP
}
