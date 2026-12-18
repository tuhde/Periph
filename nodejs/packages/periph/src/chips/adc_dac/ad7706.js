'use strict';

/**
 * AD7706 3-channel, 16-bit sigma-delta ADC driver (SPI).
 *
 * Three pseudo-differential channels (AIN1, AIN2, AIN3), each measured
 * relative to a single shared `COMMON` pin. Two-phase register-access
 * protocol: write the Communication Register (selects target register +
 * read/write direction + channel), then transfer the data bytes in a
 * single CS-held transaction. DRDY is polled over SPI by inspecting bit 7
 * of the Communication Register, matching the datasheet's 3-wire
 * microcontroller interface technique (no dedicated DRDY GPIO required).
 *
 * Minimal default configuration: gain 1, bipolar, unbuffered, 50 Hz
 * output rate on a 2.4576/4.9152 MHz clock (or 20 Hz on 1/2 MHz), with
 * Channel 1 self-calibrated once at construction.
 */

const MCLK_1MHZ      = 1000000;
const MCLK_2MHZ      = 2000000;
const MCLK_2_4576MHZ = 2457600;
const MCLK_4_9152MHZ = 4915200;
const VALID_MCLK = new Set([MCLK_1MHZ, MCLK_2MHZ, MCLK_2_4576MHZ, MCLK_4_9152MHZ]);

const REG_COMM    = 0x00;
const REG_SETUP   = 0x10;
const REG_CLOCK   = 0x20;
const REG_DATA    = 0x30;
const REG_OFFSET  = 0x60;
const REG_GAIN    = 0x70;

const RW_WRITE = 0x00;
const RW_READ  = 0x08;

const CH1 = 0x00;
const CH2 = 0x01;
const CH3 = 0x03;

const MODE_NORMAL   = 0x00;
const MODE_SELF_CAL = 0x40;
const MODE_ZERO_SYS = 0x80;
const MODE_FULL_SYS = 0xC0;

const GAIN_BITS = [0x00, 0x08, 0x10, 0x18, 0x20, 0x28, 0x30, 0x38];
const GAIN_TO_IDX = { 1: 0, 2: 1, 4: 2, 8: 3, 16: 4, 32: 5, 64: 6, 128: 7 };

const BIPOLAR    = 0x00;
const UNIPOLAR   = 0x04;
const UNBUFFERED = 0x00;
const BUFFERED   = 0x02;
const FSYNC_RUN  = 0x00;
const STBY_RUN   = 0x00;
const STBY_SLEEP = 0x04;
const DRDY_MASK  = 0x80;

const FS_RATES_1MHZ   = [20, 25, 100, 200];
const FS_RATES_2_4MHZ = [50, 60, 250, 500];

// Channel number → Communication Register code; `channels` is 3 (AD7706) or 2 (AD7705).
function channelConst(c, channels) {
    if (c === 1) return CH1;
    if (c === 2) return CH2;
    if (c === 3 && channels === 3) return CH3;
    throw new Error(channels === 3 ? 'channel must be 1, 2, or 3' : 'channel must be 1 or 2');
}

function commByte(reg, read, channel) {
    return (reg | (read ? RW_READ : RW_WRITE) | (channel & 0x03)) & 0xFF;
}

async function waitDrdy(conn) {
    while (true) {
        const r = await conn.writeRead(Buffer.from([commByte(REG_COMM, true, CH1)]), 1);
        if (!(r[0] & DRDY_MASK)) return;
    }
}

async function writeRegChannel(conn, reg, value, channel, nBytes) {
    const buf = Buffer.alloc(1 + nBytes);
    buf[0] = commByte(reg, false, channel);
    for (let i = nBytes - 1; i >= 0; i--) {
        buf[1 + (nBytes - 1 - i)] = (value >> (8 * i)) & 0xFF;
    }
    await conn.write(buf);
}

async function readRegChannel(conn, reg, channel, nBytes) {
    const comm = Buffer.from([commByte(reg, true, channel)]);
    const raw = await conn.writeRead(comm, nBytes);
    let value = 0;
    for (let i = 0; i < nBytes; i++) {
        value = (value << 8) | raw[i];
    }
    return value;
}

async function configureClock(conn, mclkHz, outputRateHz, channel) {
    const clkBit   = (mclkHz >= MCLK_2_4576MHZ) ? 0x04 : 0x00;
    const clkDivBit = (mclkHz === MCLK_2MHZ || mclkHz === MCLK_4_9152MHZ) ? 0x08 : 0x00;
    const rates = (mclkHz >= MCLK_2_4576MHZ) ? FS_RATES_2_4MHZ : FS_RATES_1MHZ;
    const fsIdx = rates.indexOf(outputRateHz);
    await writeRegChannel(conn, REG_CLOCK, clkDivBit | clkBit | fsIdx, channel, 1);
}

function codeToVoltage(code, gain, bipolar, vref) {
    if (bipolar) {
        return ((code - 32768) / 32768) * (vref / gain);
    }
    return (code / 65536) * (vref / gain);
}

function calibrationSetup(mode, gain, bipolar, buffered) {
    return mode | GAIN_BITS[GAIN_TO_IDX[gain]] | (bipolar ? BIPOLAR : UNIPOLAR) | (buffered ? BUFFERED : UNBUFFERED) | FSYNC_RUN;
}

/**
 * AD7706 minimal driver — Channel 1 voltage read with sensible defaults.
 */
class AD7706Minimal {
    /** Number of input channels; the AD7705 subclasses, which reuse this driver, have 2. */
    static get CHANNELS() { return 3; }

    /**
     * @param {object} connection - SPI connection bound to the device.
     * @param {number} vref - Externally-supplied reference voltage in V.
     * @param {number} mclkHz - Master clock frequency in Hz.
     * @param {object|null} [resetPin=null] - Optional OutputPin driving RESET.
     */
    constructor(connection, vref, mclkHz, resetPin = null) {
        if (!VALID_MCLK.has(mclkHz)) {
            throw new Error('mclkHz must be 1000000, 2000000, 2457600, or 4915200');
        }
        this._conn = connection;
        this._vref = Number(vref);
        this._mclkHz = mclkHz;
        this._resetPin = resetPin;
        this._gain = 1;
        this._bipolar = true;
        this._buffered = false;
        this._gain2 = 1;
        this._bipolar2 = true;
        this._buffered2 = false;
        this._gain3 = 1;
        this._bipolar3 = true;
        this._buffered3 = false;

        const init = [];
        if (resetPin) {
            init.push(resetPin.set(false), resetPin.set(true));
        }

        const defaultRate = (mclkHz >= MCLK_2_4576MHZ) ? FS_RATES_2_4MHZ[0] : FS_RATES_1MHZ[0];
        init.push(configureClock(connection, mclkHz, defaultRate, CH1));

        const setup = MODE_SELF_CAL | GAIN_BITS[0] | BIPOLAR | UNBUFFERED | FSYNC_RUN;
        init.push(writeRegChannel(connection, REG_SETUP, setup, CH1, 1));
        init.push(waitDrdy(connection));
        // JS constructors can't be async: the public methods wait for this.
        this._ready = Promise.all(init);
        this._ready.catch(() => {}); // surfaced by the public methods
    }

    /**
     * Block until DRDY, then read and return the raw 16-bit Data Register code on Channel 1.
     * @returns {Promise<number>} Raw 16-bit code (0–65535).
     */
    async readRaw() {
        await this._ready;
        await waitDrdy(this._conn);
        return await readRegChannel(this._conn, REG_DATA, CH1, 2);
    }

    /**
     * Block until DRDY, then return the input voltage on Channel 1 in V.
     * @returns {Promise<number>} Voltage in V.
     */
    async readVoltage() {
        await this._ready;
        const code = await this.readRaw();
        return codeToVoltage(code, this._gain, this._bipolar, this._vref);
    }
}

/**
 * AD7706 full driver — adds per-channel configuration, calibration, and power control.
 */
class AD7706Full extends AD7706Minimal {
    /**
     * @param {number} channel - 1, 2, or 3.
     * @returns {{gain: number, bipolar: boolean, buffered: boolean}} The gain/bipolar/buffered state last set by configure() for that channel.
     */
    _channelState(channel) {
        if (channel === 1) return { gain: this._gain, bipolar: this._bipolar, buffered: this._buffered };
        if (channel === 2) return { gain: this._gain2, bipolar: this._bipolar2, buffered: this._buffered2 };
        return { gain: this._gain3, bipolar: this._bipolar3, buffered: this._buffered3 };
    }

    /**
     * Write the Setup and Clock Registers for the given channel.
     * Does not calibrate — call selfCalibrate() (or one of the
     * system-calibration methods) afterward.
     *
     * @param {number} channel - 1, 2, or 3 (AIN1, AIN2, AIN3 — all relative to COMMON).
     * @param {number} gain - PGA gain: 1, 2, 4, 8, 16, 32, 64, or 128.
     * @param {boolean} bipolar - true for bipolar, false for unipolar.
     * @param {boolean} buffered - true to enable the analog input buffer.
     * @param {number} outputRateHz - One of the four rates in the mclkHz family.
     */
    async configure(channel, gain, bipolar, buffered, outputRateHz) {
        await this._ready;
        const ch = channelConst(channel, this.constructor.CHANNELS);
        if (!(gain in GAIN_TO_IDX)) {
            throw new Error('gain must be one of 1, 2, 4, 8, 16, 32, 64, 128');
        }
        const rates = (this._mclkHz >= MCLK_2_4576MHZ) ? FS_RATES_2_4MHZ : FS_RATES_1MHZ;
        if (!rates.includes(outputRateHz)) {
            throw new Error(`outputRateHz must be one of ${rates.join(', ')} Hz`);
        }

        await configureClock(this._conn, this._mclkHz, outputRateHz, ch);

        const buBit = bipolar ? BIPOLAR : UNIPOLAR;
        const bufBit = buffered ? BUFFERED : UNBUFFERED;
        const setup = MODE_NORMAL | GAIN_BITS[GAIN_TO_IDX[gain]] | buBit | bufBit | FSYNC_RUN;
        await writeRegChannel(this._conn, REG_SETUP, setup, ch, 1);

        if (channel === 1) {
            this._gain = gain;
            this._bipolar = bipolar;
            this._buffered = buffered;
        } else if (channel === 2) {
            this._gain2 = gain;
            this._bipolar2 = bipolar;
            this._buffered2 = buffered;
        } else {
            this._gain3 = gain;
            this._bipolar3 = bipolar;
            this._buffered3 = buffered;
        }
    }

    /**
     * Block until DRDY, then read the raw 16-bit code for the channel.
     * @param {number} channel - 1, 2, or 3.
     * @returns {Promise<number>} Raw 16-bit code (0–65535).
     */
    async readRawChannel(channel) {
        await this._ready;
        const ch = channelConst(channel, this.constructor.CHANNELS);
        await waitDrdy(this._conn);
        return await readRegChannel(this._conn, REG_DATA, ch, 2);
    }

    /**
     * Block until DRDY, then return the input voltage on the channel in V.
     * @param {number} channel - 1, 2, or 3.
     * @returns {Promise<number>} Voltage in V.
     */
    async readVoltageChannel(channel) {
        await this._ready;
        const code = await this.readRawChannel(channel);
        const { gain, bipolar } = this._channelState(channel);
        return codeToVoltage(code, gain, bipolar, this._vref);
    }

    /**
     * Run an internal self-calibration on the channel.
     * @param {number} channel - 1, 2, or 3.
     */
    async selfCalibrate(channel) {
        await this._ready;
        const ch = channelConst(channel, this.constructor.CHANNELS);
        const { gain, bipolar, buffered } = this._channelState(channel);
        const setup = calibrationSetup(MODE_SELF_CAL, gain, bipolar, buffered);
        await writeRegChannel(this._conn, REG_SETUP, setup, ch, 1);
        await waitDrdy(this._conn);
    }

    /**
     * Run a zero-scale system calibration. The caller must present the zero-scale voltage at AIN first.
     * @param {number} channel - 1, 2, or 3.
     */
    async systemCalibrateZero(channel) {
        await this._ready;
        const ch = channelConst(channel, this.constructor.CHANNELS);
        const { gain, bipolar, buffered } = this._channelState(channel);
        const setup = calibrationSetup(MODE_ZERO_SYS, gain, bipolar, buffered);
        await writeRegChannel(this._conn, REG_SETUP, setup, ch, 1);
        await waitDrdy(this._conn);
    }

    /**
     * Run a full-scale system calibration. The caller must present the full-scale voltage at AIN first.
     * @param {number} channel - 1, 2, or 3.
     */
    async systemCalibrateFull(channel) {
        await this._ready;
        const ch = channelConst(channel, this.constructor.CHANNELS);
        const { gain, bipolar, buffered } = this._channelState(channel);
        const setup = calibrationSetup(MODE_FULL_SYS, gain, bipolar, buffered);
        await writeRegChannel(this._conn, REG_SETUP, setup, ch, 1);
        await waitDrdy(this._conn);
    }

    /**
     * Read the 24-bit Zero-Scale Calibration Register for the channel.
     * @param {number} channel - 1, 2, or 3.
     * @returns {Promise<number>} 24-bit unsigned offset coefficient.
     */
    async getOffsetCalibration(channel) {
        await this._ready;
        const ch = channelConst(channel, this.constructor.CHANNELS);
        return await readRegChannel(this._conn, REG_OFFSET, ch, 3);
    }

    /**
     * Write a 24-bit Zero-Scale Calibration Register for the channel.
     * @param {number} value - 24-bit unsigned offset coefficient.
     * @param {number} channel - 1, 2, or 3.
     */
    async setOffsetCalibration(value, channel) {
        await this._ready;
        const ch = channelConst(channel, this.constructor.CHANNELS);
        await writeRegChannel(this._conn, REG_OFFSET, value & 0xFFFFFF, ch, 3);
    }

    /**
     * Read the 24-bit Full-Scale Calibration Register for the channel.
     * @param {number} channel - 1, 2, or 3.
     * @returns {Promise<number>} 24-bit unsigned gain coefficient.
     */
    async getGainCalibration(channel) {
        await this._ready;
        const ch = channelConst(channel, this.constructor.CHANNELS);
        return await readRegChannel(this._conn, REG_GAIN, ch, 3);
    }

    /**
     * Write a 24-bit Full-Scale Calibration Register for the channel.
     * @param {number} value - 24-bit unsigned gain coefficient.
     * @param {number} channel - 1, 2, or 3.
     */
    async setGainCalibration(value, channel) {
        await this._ready;
        const ch = channelConst(channel, this.constructor.CHANNELS);
        await writeRegChannel(this._conn, REG_GAIN, value & 0xFFFFFF, ch, 3);
    }

    /**
     * Enter standby (~10 µA, registers retained).
     */
    async standby() {
        await this._ready;
        const comm = Buffer.from([(commByte(REG_COMM, false, CH1) | STBY_SLEEP) & 0xFF]);
        await this._conn.write(comm);
    }

    /**
     * Exit standby and block until a fresh conversion is available.
     */
    async wakeup() {
        await this._ready;
        const comm = Buffer.from([(commByte(REG_COMM, false, CH1) | STBY_RUN) & 0xFF]);
        await this._conn.write(comm);
        await waitDrdy(this._conn);
    }

    /**
     * Pulse the hardware RESET line. Requires a resetPin to have been supplied.
     */
    async reset() {
        await this._ready;
        if (!this._resetPin) {
            throw new Error('reset() requires a resetPin to have been supplied at construction');
        }
        this._resetPin.set(false);
        this._resetPin.set(true);
    }
}

module.exports = { AD7706Minimal, AD7706Full };
