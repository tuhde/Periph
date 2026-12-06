package it.uhde.periph.chips.gyroscope

import it.uhde.periph.connection.EdgeHandler
import it.uhde.periph.connection.EdgeTrigger
import it.uhde.periph.connection.InputPin
import it.uhde.periph.connection.RegisterConnection
import java.io.IOException

/**
 * FXAS21002C full driver — extends [FXAS21002CMinimal] with ODR / full scale /
 * filter configuration, power modes, temperature, self-test, FIFO,
 * rate-threshold detection and interrupts.
 *
 * Registers the chip only accepts in Standby or Ready mode are changed by
 * briefly dropping to Standby and then restoring the previous mode.
 *
 * @param connection RegisterConnection (I²C, SMBus or SPI) bound to the device
 */
class FXAS21002CFull constructor(
    connection: RegisterConnection
) : FXAS21002CMinimal(connection) {

    companion object {
        /** Interrupt source: new sample ready (`SRC_DRDY`). */
        const val SOURCE_DATA_READY = 0x01
        /** Interrupt source: rate-threshold event (`SRC_RT`). */
        const val SOURCE_RATE_THRESHOLD = 0x02
        /** Interrupt source: FIFO watermark or overflow (`SRC_FIFO`). */
        const val SOURCE_FIFO = 0x04

        /** Power mode: Standby (register access only). */
        const val MODE_STANDBY = "standby"
        /** Power mode: Ready (drive circuits running, no measurement). */
        const val MODE_READY = "ready"
        /** Power mode: Active (measuring). */
        const val MODE_ACTIVE = "active"

        /** FIFO mode: disabled. */
        const val FIFO_OFF = "off"
        /** FIFO mode: circular buffer. */
        const val FIFO_CIRCULAR = "circular"
        /** FIFO mode: stop when full. */
        const val FIFO_STOP = "stop"

        private val ODR_TABLE = doubleArrayOf(800.0, 400.0, 200.0, 100.0, 50.0, 25.0, 12.5)
    }

    @Volatile private var callback: ((Int) -> Unit)? = null
    private var intPinUsed: InputPin? = null
    @Volatile private var polling = false
    private var pollThread: Thread? = null

    /**
     * Fixed edge handler instance, reused across onEdge()/offEdge() calls — a
     * fresh lambda per call would not be guaranteed to evaluate to the same
     * object each time, so offEdge() could silently fail to remove it.
     */
    private val edgeHandler = EdgeHandler { handleEdge() }

    /** Drop to Standby; returns the previous mode bits for [restore]. */
    private fun enterStandby(): Int {
        val ctrl1 = readReg(REG_CTRL_REG1)
        val prev = ctrl1 and MODE_MASK
        if (prev != 0) {
            writeReg(REG_CTRL_REG1, ctrl1 and MODE_MASK.inv() and 0xFF)
        }
        return prev
    }

    /** Return to the mode bits saved by [enterStandby]. */
    private fun restore(prev: Int) {
        if (prev == 0) return
        val ctrl1 = readReg(REG_CTRL_REG1)
        writeReg(REG_CTRL_REG1, (ctrl1 and MODE_MASK.inv() and 0xFF) or prev)
        sleepMs(if (prev and ACTIVE != 0) activeWaitMs(false) else 5)
    }

    /**
     * Configure ODR, full scale, low-pass bandwidth and range doubling. Goes
     * to Standby, writes `CTRL_REG0` / `CTRL_REG3` / `DR` and returns to the
     * previous mode.
     *
     * @param odr output data rate in Hz: 12.5, 25, 50, 100, 200, 400 or 800
     * @param fullScale full scale in dps: 250, 500, 1000 or 2000
     * @param bandwidth low-pass cutoff code 0-2 (`BW`; 0 = widest)
     * @param doubleRange true to double every full scale (`FS_DOUBLE`)
     * @throws IOException on bus error
     * @throws IllegalArgumentException if an argument is out of range
     */
    fun configure(odr: Double, fullScale: Int, bandwidth: Int, doubleRange: Boolean) {
        val dr = ODR_TABLE.indexOfFirst { Math.abs(it - odr) < 0.01 }
        require(dr >= 0) { "odr must be 12.5, 25, 50, 100, 200, 400 or 800" }
        val fs = when (fullScale) {
            250 -> 3
            500 -> 2
            1000 -> 1
            2000 -> 0
            else -> throw IllegalArgumentException("fullScale must be 250, 500, 1000 or 2000")
        }
        require(bandwidth in 0..2) { "bandwidth must be 0..2" }
        val prev = enterStandby()
        modify(REG_CTRL_REG0, 0xC3, (bandwidth shl 6) or fs)
        modify(REG_CTRL_REG3, 0x01, if (doubleRange) 1 else 0)
        modify(REG_CTRL_REG1, 0x1C, dr shl 2)
        this.fullScale = fullScale
        this.doubleRange = doubleRange
        this.odr = odr
        restore(prev)
    }

    /**
     * Set the power mode, waiting the datasheet transition time when entering
     * Active (1/ODR + 60 ms from Standby, 1/ODR + 5 ms from Ready).
     *
     * @param mode [MODE_STANDBY], [MODE_READY] or [MODE_ACTIVE]
     * @throws IOException on bus error
     * @throws IllegalArgumentException if the mode name is invalid
     */
    fun setMode(mode: String) {
        val bits = when (mode) {
            MODE_STANDBY -> 0
            MODE_READY -> READY
            MODE_ACTIVE -> ACTIVE
            else -> throw IllegalArgumentException("mode must be 'standby', 'ready' or 'active'")
        }
        val ctrl1 = readReg(REG_CTRL_REG1)
        val was = ctrl1 and MODE_MASK
        writeReg(REG_CTRL_REG1, (ctrl1 and MODE_MASK.inv() and 0xFF) or bits)
        if (bits and ACTIVE != 0) {
            sleepMs(activeWaitMs(was and READY != 0 && was and ACTIVE == 0))
        } else if (bits != 0) {
            sleepMs(5)
        }
    }

    /**
     * Software-reset the chip and re-apply the Minimal defaults. The device
     * does not acknowledge the `RST` write, so the resulting error is ignored;
     * the boot is awaited by polling `WHO_AM_I`. The chip is left in Standby;
     * call `setMode(MODE_ACTIVE)` to resume measurement.
     *
     * @throws IOException on bus error after the reset
     */
    fun reset() {
        try {
            writeReg(REG_CTRL_REG1, 0x40)
        } catch (e: IOException) {
            // The chip resets immediately and does not ACK the write.
        }
        for (i in 0 until 20) {
            sleepMs(5)
            try {
                if (readReg(REG_WHO_AM_I) == WHO_AM_I_VALUE) break
            } catch (e: IOException) {
                // still booting
            }
        }
        fullScale = 250
        doubleRange = false
        odr = 100.0
        writeReg(REG_CTRL_REG0, CTRL_REG0_DEFAULT)
        writeReg(REG_CTRL_REG1, CTRL_REG1_DEFAULT)
    }

    /** Read the device ID register (`WHO_AM_I`, 0xD7). */
    fun whoAmI(): Int = readReg(REG_WHO_AM_I)

    /** Read the raw signed 16-bit counts `[x, y, z]`. */
    fun gyroRaw(): IntArray = readCounts()

    /** Read the angular rate `[x, y, z]` in degrees per second. */
    fun gyroDps(): DoubleArray {
        val raw = readCounts()
        val s = sensitivityMdps() * 1e-3
        return doubleArrayOf(raw[0] * s, raw[1] * s, raw[2] * s)
    }

    /** Read the die temperature in °C (`TEMP`, 1 °C/LSB, valid only in Active mode). */
    fun temperature(): Int = readReg(REG_TEMP).toByte().toInt()

    /** True if `DR_STATUS[ZYXDR]` reports a new sample on all axes. */
    fun dataReady(): Boolean = readReg(REG_DR_STATUS) and 0x08 != 0

    /** Read `DR_STATUS` (data-ready and overwrite flags). */
    fun readStatus(): Int = readReg(REG_DR_STATUS)

    /**
     * Run the built-in self-test: measure at ±2000 dps with `ST` = 0 and
     * `ST` = 1 and return the per-axis difference. The datasheet expects an
     * absolute delta of 7000-25000 counts; the device must be stationary. The
     * configuration and mode are restored afterwards.
     *
     * @return `[dx, dy, dz]` raw count deltas
     * @throws IOException on bus error
     */
    fun selfTest(): IntArray {
        val wasMode = enterStandby()
        val reg0 = readReg(REG_CTRL_REG0)
        val reg3 = readReg(REG_CTRL_REG3)
        val base = readReg(REG_CTRL_REG1) and MODE_MASK.inv() and 0x20.inv() and 0xFF
        writeReg(REG_CTRL_REG0, reg0 and 0xFC)
        writeReg(REG_CTRL_REG3, reg3 and 0xFE)
        val samples = ArrayList<IntArray>()
        for (st in intArrayOf(0x00, 0x20)) {
            writeReg(REG_CTRL_REG1, base or st)
            writeReg(REG_CTRL_REG1, base or st or ACTIVE)
            sleepMs(activeWaitMs(false))
            samples.add(readCounts())
            writeReg(REG_CTRL_REG1, base or st)
        }
        writeReg(REG_CTRL_REG1, base)
        writeReg(REG_CTRL_REG0, reg0)
        writeReg(REG_CTRL_REG3, reg3)
        restore(wasMode)
        return IntArray(3) { samples[1][it] - samples[0][it] }
    }

    /**
     * Enable or disable the high-pass filter and select its cutoff.
     *
     * @param enable true to enable (`HPF_EN`)
     * @param cutoff `SEL` code 0-3 (0 = highest cutoff)
     * @throws IllegalArgumentException if [cutoff] is not 0..3
     */
    fun setHighPass(enable: Boolean, cutoff: Int) {
        require(cutoff in 0..3) { "cutoff must be 0..3" }
        val prev = enterStandby()
        modify(REG_CTRL_REG0, 0x1C, (cutoff shl 3) or (if (enable) 0x04 else 0))
        restore(prev)
    }

    /**
     * Configure the 32-sample FIFO.
     *
     * @param mode [FIFO_OFF], [FIFO_CIRCULAR] or [FIFO_STOP]
     * @param watermark watermark 0-32 (0 = no watermark flag)
     * @throws IllegalArgumentException if an argument is out of range
     */
    fun setFifo(mode: String, watermark: Int) {
        val code = when (mode) {
            FIFO_OFF -> 0
            FIFO_CIRCULAR -> 1
            FIFO_STOP -> 2
            else -> throw IllegalArgumentException("mode must be 'off', 'circular' or 'stop'")
        }
        require(watermark in 0..32) { "watermark must be 0..32" }
        val prev = enterStandby()
        // Stop mode may only be left via the disabled state.
        writeReg(REG_F_SETUP, 0x00)
        if (code != 0) {
            writeReg(REG_F_SETUP, (code shl 6) or (watermark and 0x3F))
        }
        restore(prev)
    }

    /** Number of samples in the FIFO (`F_STATUS[F_CNT]`, 0-32). */
    fun fifoCount(): Int = readReg(REG_F_STATUS) and 0x3F

    /**
     * Drain the FIFO, one 6-byte burst per sample (each burst starts at
     * `OUT_X_MSB`, so the head sample is exposed and then advances).
     *
     * @return samples in rad/s, oldest first; each entry is `[x, y, z]`
     */
    fun readFifo(): List<DoubleArray> {
        val n = fifoCount()
        return List(n) { gyro() }
    }

    /**
     * Select where the register auto-increment wraps after `OUT_Z_LSB`.
     *
     * @param enable true to wrap to `OUT_X_MSB` (0x01), false to wrap to `STATUS`
     */
    fun setWrapToOne(enable: Boolean) {
        val prev = enterStandby()
        modify(REG_CTRL_REG3, 0x08, if (enable) 0x08 else 0)
        restore(prev)
    }

    /**
     * Configure rate-threshold detection. `THS` = round(threshold / (256 ×
     * sensitivity)) − 1, clamped 0-127.
     *
     * @param thresholdDps threshold in °/s (absolute value)
     * @param axes subset of `"xyz"`
     * @param count debounce count in ODR periods, 0-255
     * @param latch true to latch events until [readRateThreshold] (`ELE`)
     * @param clearOnBelow true to reset the debounce counter when the rate falls below the threshold (`DBCNTM`)
     * @throws IllegalArgumentException if an argument is out of range
     */
    fun setRateThreshold(thresholdDps: Double, axes: String, count: Int, latch: Boolean, clearOnBelow: Boolean) {
        require(count in 0..255) { "count must be 0..255" }
        var mask = 0
        for (ch in axes) {
            mask = mask or when (ch) {
                'x' -> 0x01
                'y' -> 0x02
                'z' -> 0x04
                else -> throw IllegalArgumentException("axes must be a subset of 'xyz'")
            }
        }
        val ths = (Math.round(Math.abs(thresholdDps) / (256 * sensitivityMdps() * 1e-3)).toInt() - 1)
            .coerceIn(0, 127)
        val prev = enterStandby()
        writeReg(REG_RT_CFG, mask or (if (latch) 0x08 else 0))
        writeReg(REG_RT_THS, (if (clearOnBelow) 0x80 else 0) or ths)
        writeReg(REG_RT_COUNT, count)
        restore(prev)
    }

    /** Read `RT_SRC`; this clears latched events. */
    fun readRateThreshold(): Int = readReg(REG_RT_SRC)

    /**
     * Configure the INT1/INT2 polarity and driver (`IPOL`, `PP_OD`).
     *
     * @param activeHigh true for active-high (default active-low)
     * @param openDrain true for open-drain (open-source when active-high)
     */
    fun setInterruptPin(activeHigh: Boolean, openDrain: Boolean) {
        modify(REG_CTRL_REG2, 0x03, (if (activeHigh) 0x02 else 0) or (if (openDrain) 0x01 else 0))
    }

    private fun sourceBits(source: Int): IntArray = when (source) {
        SOURCE_DATA_READY -> intArrayOf(0x04, 0x08)
        SOURCE_RATE_THRESHOLD -> intArrayOf(0x10, 0x20)
        SOURCE_FIFO -> intArrayOf(0x40, 0x80)
        else -> throw IllegalArgumentException("source must be a single SOURCE_* constant")
    }

    /**
     * Enable one interrupt source and route it to INT1 or INT2.
     *
     * @param source one `SOURCE_*` constant
     * @param pin 1 for INT1, 2 for INT2
     * @throws IllegalArgumentException if the source or pin is invalid
     */
    fun enableInterrupt(source: Int, pin: Int) {
        require(pin == 1 || pin == 2) { "pin must be 1 or 2" }
        val b = sourceBits(source)
        modify(REG_CTRL_REG2, b[0] or b[1], b[0] or (if (pin == 1) b[1] else 0))
    }

    /**
     * Disable one interrupt source.
     *
     * @param source one `SOURCE_*` constant
     * @throws IllegalArgumentException if the source is invalid
     */
    fun disableInterrupt(source: Int) {
        modify(REG_CTRL_REG2, sourceBits(source)[0], 0)
    }

    /**
     * Read `INT_SRC_FLAG` and return the source bits. Data-ready clears by
     * reading the output registers; a latched rate threshold by [readRateThreshold].
     *
     * @return a mask of `SOURCE_*` constants
     */
    fun pollInterrupt(): Int = readReg(REG_INT_SRC_FLAG) and 0x07

    /**
     * Subscribe to the INT1 or INT2 line. The edge follows the configured
     * polarity. Without an INT pin on the connection a 5 ms polling thread
     * takes over.
     *
     * @param callback receives the [pollInterrupt] mask
     * @param pin 1 for INT1, 2 for INT2 (the line wired as the connection's INT pin)
     * @throws IllegalArgumentException if the pin is not 1 or 2
     */
    fun onInterrupt(callback: (Int) -> Unit, pin: Int = 1) {
        require(pin == 1 || pin == 2) { "pin must be 1 or 2" }
        offInterrupt()
        this.callback = callback
        val pinIn = connection.intPin()
        if (pinIn != null) {
            val activeHigh = readReg(REG_CTRL_REG2) and 0x02 != 0
            intPinUsed = pinIn
            pinIn.onEdge(edgeHandler, if (activeHigh) EdgeTrigger.RISING else EdgeTrigger.FALLING)
        } else {
            startPolling()
        }
    }

    /** Unsubscribe and stop delivery. */
    fun offInterrupt() {
        callback = null
        intPinUsed?.offEdge(edgeHandler)
        intPinUsed = null
        stopPolling()
    }

    private fun startPolling() {
        var last = pollInterrupt()
        polling = true
        pollThread = Thread({
            while (polling) {
                try {
                    val status = pollInterrupt()
                    if (status != last) {
                        last = status
                        callback?.invoke(status)
                    }
                    Thread.sleep(5)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                } catch (e: IOException) {
                    // bus error; wait for the next tick rather than propagating
                }
            }
        }, "fxas21002c-poll").also {
            it.isDaemon = true
            it.start()
        }
    }

    private fun stopPolling() {
        polling = false
        pollThread?.interrupt()
        pollThread = null
    }

    private fun handleEdge() {
        try {
            val status = pollInterrupt()
            if (status != 0) callback?.invoke(status)
        } catch (e: IOException) {
            // bus error; wait for the next edge rather than propagating
        }
    }
}
