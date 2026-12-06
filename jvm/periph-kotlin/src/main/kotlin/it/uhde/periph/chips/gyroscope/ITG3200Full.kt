package it.uhde.periph.chips.gyroscope

import it.uhde.periph.connection.EdgeHandler
import it.uhde.periph.connection.EdgeTrigger
import it.uhde.periph.connection.InputPin
import it.uhde.periph.connection.RegisterConnection

/**
 * ITG3200 full interface — extends [ITG3200Minimal] with raw values, the temperature, sample
 * rate, low-pass filter, clock source, axis standby, sleep/reset, a software zero-rate zeroOffset and
 * the INT interrupt API.
 *
 * [onInterrupt] configures INT (push-pull, active high, latched, any-read clear), enables the
 * data-ready source and uses `connection.intPin()` on the rising edge if wired, otherwise a
 * polling thread (one sample period per poll).
 *
 * @param connection configured I²C connection bound to the device (0x68 or 0x69)
 */
class ITG3200Full(connection: RegisterConnection) : ITG3200Minimal(connection) {

    companion object {
        /** Interrupt source: new data available (`RAW_RDY`). */
        const val SOURCE_DATA_READY = 0x01

        /** Interrupt source: PLL ready after a clock change (`ITG_RDY`). */
        const val SOURCE_PLL_READY = 0x04

        private const val PWR_RESET = 0x80
        private const val PWR_SLEEP = 0x40
        private const val PWR_STBY_MASK = 0x38
        private const val PWR_CLK_MASK = 0x07
        private const val INT_ENABLE_MASK = 0x05
        private const val INT_PIN_MASK = 0xF0
        private val BANDWIDTHS = intArrayOf(256, 188, 98, 42, 20, 10, 5)

        private fun temperatureOf(raw: Int): Double = 35.0 + (raw + 13200) / 280.0
    }

    private val lock = Any()
    private val edgeHandler = EdgeHandler { handleEdge() }

    @Volatile
    private var callback: ((Int) -> Unit)? = null
    private var intPin: InputPin? = null

    @Volatile
    private var polling = false
    private var pollThread: Thread? = null

    private fun internalRate(): Double = if (dlpfCode == 0) 8000.0 else 1000.0

    private fun writePwr(clear: Int, set: Int) {
        pwr = (pwr and clear.inv() and 0xFF) or set
        writeReg(REG_PWR_MGM, pwr)
    }

    private fun writeIntCfg(clear: Int, set: Int) {
        synchronized(lock) {
            intCfg = (intCfg and clear.inv() and 0xFF) or set
            writeReg(REG_INT_CFG, intCfg)
        }
    }

    /** Read the raw rate counts `[x, y, z]` (14.375 LSB per °/s). */
    fun readRaw(): IntArray = readCounts(REG_GYRO_XOUT_H, 3)

    /** Read the die temperature in °C (`35 + (raw + 13200) / 280`); for compensation, not a calibrated thermometer. */
    fun readTemperature(): Double = temperatureOf(readCounts(REG_TEMP_OUT_H, 1)[0])

    /** Read temperature and rates in one 8-byte burst: `[°C, x, y, z]` with rates in °/s. */
    fun readAll(): DoubleArray {
        val c = readCounts(REG_TEMP_OUT_H, 4)
        return doubleArrayOf(
            temperatureOf(c[0]),
            c[1] / SENSITIVITY - zeroOffset[0],
            c[2] / SENSITIVITY - zeroOffset[1],
            c[3] / SENSITIVITY - zeroOffset[2],
        )
    }

    /**
     * Set the output sample rate via `SMPLRT_DIV` (internal rate 8 kHz at the 256 Hz low-pass,
     * 1 kHz otherwise, divided by `SMPLRT_DIV + 1`).
     *
     * @param hz rate in Hz
     * @throws IllegalArgumentException if the rate is unreachable
     */
    fun setSampleRate(hz: Double) {
        require(hz > 0) { "hz must be positive" }
        val d = Math.round(internalRate() / hz) - 1
        require(d in 0..255) { "sample rate not reachable" }
        div = d.toInt()
        writeReg(REG_SMPLRT_DIV, div)
    }

    /** The configured output sample rate in Hz (no bus access). */
    fun getSampleRate(): Double = internalRate() / (div + 1)

    /**
     * Set the low-pass bandwidth (`DLPF_CFG`), keeping the output rate; the divider is recomputed
     * and clamped to 0–255.
     *
     * @param bandwidthHz 256, 188, 98, 42, 20, 10 or 5
     * @throws IllegalArgumentException if the bandwidth is not supported
     */
    fun setDlpf(bandwidthHz: Int) {
        val code = BANDWIDTHS.indexOf(bandwidthHz)
        require(code >= 0) { "bandwidthHz must be 256, 188, 98, 42, 20, 10 or 5" }
        val rate = getSampleRate()
        dlpfCode = code
        div = (Math.round(internalRate() / rate) - 1).coerceIn(0, 255).toInt()
        writeReg(REG_DLPF_FS, FS_SEL or dlpfCode)
        writeReg(REG_SMPLRT_DIV, div)
    }

    /**
     * Select the clock source (`CLK_SEL`) and wait for the PLL.
     *
     * @param source 0 internal, 1/2/3 PLL on X/Y/Z gyro, 4 external 32.768 kHz, 5 external 19.2 MHz
     * @throws IllegalArgumentException if source is not 0–5
     */
    fun setClockSource(source: Int) {
        require(source in 0..5) { "source must be 0..5" }
        writePwr(PWR_CLK_MASK, source)
        Thread.sleep(1)
    }

    /** Put individual gyro axes into standby. */
    fun setStandby(x: Boolean, y: Boolean, z: Boolean) {
        writePwr(PWR_STBY_MASK, (if (x) 0x20 else 0) or (if (y) 0x10 else 0) or (if (z) 0x08 else 0))
    }

    /** Enter sleep mode (`SLEEP` = 1). */
    fun sleep() = writePwr(0, PWR_SLEEP)

    /** Leave sleep mode (`SLEEP` = 0). */
    fun wake() = writePwr(PWR_SLEEP, 0)

    /** Reset the device (`H_RESET`), wait 50 ms and re-apply the defaults. */
    fun reset() {
        writeReg(REG_PWR_MGM, PWR_RESET)
        Thread.sleep(50)
        applyDefaults()
    }

    /**
     * Average the rate at rest and store it as the zero-rate zeroOffset (replacing the old one).
     *
     * @param samples number of readings (at least 1)
     * @return the new zeroOffset `[x, y, z]` in °/s
     * @throws IllegalArgumentException if samples is below 1
     */
    fun calibrate(samples: Int = 100): DoubleArray {
        require(samples >= 1) { "samples must be >= 1" }
        val period = Math.max(1L, Math.round(1000.0 / getSampleRate()))
        val sum = DoubleArray(3)
        repeat(samples) {
            val c = readCounts(REG_GYRO_XOUT_H, 3)
            for (k in 0..2) sum[k] += c[k].toDouble()
            Thread.sleep(period)
        }
        for (k in 0..2) zeroOffset[k] = sum[k] / samples / SENSITIVITY
        return zeroOffset.clone()
    }

    /** Set the software zero-rate zeroOffset (°/s) subtracted from every rate. */
    fun setOffset(x: Double, y: Double, z: Double) {
        zeroOffset[0] = x
        zeroOffset[1] = y
        zeroOffset[2] = z
    }

    /** The software zero-rate zeroOffset `[x, y, z]` in °/s. */
    fun getOffset(): DoubleArray = zeroOffset.clone()

    /** Read `WHO_AM_I` (0x68 at `AD0` = 0; bits 6:1 hold the I²C address). */
    fun whoAmI(): Int = readReg(REG_WHO_AM_I)

    /**
     * Configure the INT pin without changing the enabled sources.
     *
     * @param activeLow true for an active-low level
     * @param openDrain true for an open-drain output
     * @param latch true to latch until cleared, false for a 50 µs pulse
     * @param anyReadClear true to clear on any register read, false on `INT_STATUS` only
     */
    fun configureInterrupt(
        activeLow: Boolean = false,
        openDrain: Boolean = false,
        latch: Boolean = true,
        anyReadClear: Boolean = true,
    ) {
        writeIntCfg(
            INT_PIN_MASK,
            (if (activeLow) 0x80 else 0) or (if (openDrain) 0x40 else 0) or
                (if (latch) 0x20 else 0) or (if (anyReadClear) 0x10 else 0),
        )
    }

    /**
     * Enable an interrupt source.
     *
     * @param source [SOURCE_DATA_READY] or [SOURCE_PLL_READY]
     * @throws IllegalArgumentException if source is not a single `SOURCE_*` constant
     */
    fun enableInterrupt(source: Int) {
        checkSource(source)
        writeIntCfg(0, source)
    }

    /**
     * Disable an interrupt source.
     *
     * @param source [SOURCE_DATA_READY] or [SOURCE_PLL_READY]
     * @throws IllegalArgumentException if source is not a single `SOURCE_*` constant
     */
    fun disableInterrupt(source: Int) {
        checkSource(source)
        writeIntCfg(source, 0)
    }

    private fun checkSource(source: Int) {
        require(source == SOURCE_DATA_READY || source == SOURCE_PLL_READY) {
            "source must be SOURCE_DATA_READY or SOURCE_PLL_READY"
        }
    }

    /** Read `INT_STATUS` (this clears it); returns a mask of `SOURCE_*` constants. */
    fun pollInterrupt(): Int = readReg(REG_INT_STATUS) and INT_ENABLE_MASK

    /**
     * Subscribe to data-ready events. With an [intPin] the callback runs on the rising edge;
     * with none (and no `connection.intPin()`) a polling thread is used.
     *
     * @param callback called with the [pollInterrupt] mask
     * @param intPin INT pin overriding `connection.intPin()`
     */
    fun onInterrupt(callback: (Int) -> Unit, intPin: InputPin? = connection.intPin()) {
        offInterrupt()
        this.callback = callback
        configureInterrupt(false, false, true, true)
        enableInterrupt(SOURCE_DATA_READY)
        if (intPin != null) {
            this.intPin = intPin
            intPin.onEdge(edgeHandler, EdgeTrigger.RISING)
        } else {
            startPolling()
        }
    }

    /** Unsubscribe and stop delivery; the interrupt sources stay as configured. */
    fun offInterrupt() {
        callback = null
        intPin?.offEdge(edgeHandler)
        intPin = null
        polling = false
        pollThread?.interrupt()
        pollThread = null
    }

    private fun startPolling() {
        polling = true
        pollThread = Thread({
            while (polling) {
                try {
                    val status = pollInterrupt()
                    val cb = callback
                    if (status != 0 && cb != null) cb(status)
                } catch (e: java.io.IOException) {
                    // bus error; retry on the next tick
                }
                try {
                    Thread.sleep(Math.max(1L, Math.round(1000.0 / getSampleRate())))
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return@Thread
                }
            }
        }, "itg3200-poll").also {
            it.isDaemon = true
            it.start()
        }
    }

    private fun handleEdge() {
        try {
            val status = pollInterrupt()
            val cb = callback
            if (status != 0 && cb != null) cb(status)
        } catch (e: java.io.IOException) {
            // bus error; wait for the next edge rather than propagating
        }
    }
}
