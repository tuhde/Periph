'use strict';

const { guard } = require('../../background');
const { TimeoutError } = require('../../errors');

/**
 * SX1272 / SX1273 LoRa transceiver driver (Semtech, 860–1020 MHz), LoRa mode only.
 *
 * The register layout differs from the SX1276 used by the RFM9x modules, so
 * this driver shares no code with `rfm9x.js`. The SPI address byte has the
 * write bit in bit 7 (1 = write), the reverse of the RegisterConnection
 * convention, so the driver takes a plain SPI connection and builds the
 * address byte itself.
 *
 * `_SX1272Base` owns all register logic and the Minimal API (`init`, `send`,
 * `receive`). `SX1272Minimal` / `SX1273Minimal` supply the maximum spreading
 * factor. The Full API (reset, configure, CAD, RSSI/SNR, interrupt, …) lives
 * only in `_SX1272FullMixin`, applied as
 * `class SX1272Full extends _SX1272FullMixin(SX1272Minimal) {}`.
 *
 * Regulation: the default +17 dBm exceeds what some bands allow (for example
 * 14 dBm ERP in most of the EU 863–870 MHz band). The user is responsible for
 * transmit power and duty cycle. Which of RFO and PA_BOOST reaches the antenna
 * depends on the board; the wrong choice gives very short range without an
 * error.
 */

const _REG_FIFO            = 0x00;
const _REG_OP_MODE         = 0x01;
const _REG_FRF_MSB         = 0x06;
const _REG_FRF_MID         = 0x07;
const _REG_FRF_LSB         = 0x08;
const _REG_PA_CONFIG       = 0x09;
const _REG_OCP             = 0x0B;
const _REG_LNA             = 0x0C;
const _REG_FIFO_ADDR_PTR   = 0x0D;
const _REG_FIFO_TX_BASE    = 0x0E;
const _REG_FIFO_RX_BASE    = 0x0F;
const _REG_FIFO_RX_CURRENT = 0x10;
const _REG_IRQ_FLAGS_MASK  = 0x11;
const _REG_IRQ_FLAGS       = 0x12;
const _REG_RX_NB_BYTES     = 0x13;
const _REG_PKT_SNR         = 0x19;
const _REG_PKT_RSSI        = 0x1A;
const _REG_RSSI            = 0x1B;
const _REG_MODEM_CONFIG_1  = 0x1D;
const _REG_MODEM_CONFIG_2  = 0x1E;
const _REG_SYMB_TIMEOUT    = 0x1F;
const _REG_PREAMBLE_MSB    = 0x20;
const _REG_PREAMBLE_LSB    = 0x21;
const _REG_PAYLOAD_LENGTH  = 0x22;
const _REG_MAX_PAYLOAD_LEN = 0x23;
const _REG_HOP_PERIOD      = 0x24;
const _REG_DETECT_OPTIMIZE = 0x31;
const _REG_INVERT_IQ       = 0x33;
const _REG_DETECT_THRESH   = 0x37;
const _REG_SYNC_WORD       = 0x39;
const _REG_INVERT_IQ2      = 0x3B;
const _REG_DIO_MAPPING_1   = 0x40;
const _REG_VERSION         = 0x42;
const _REG_PA_DAC          = 0x5A;

const _EXPECTED_VERSION = 0x22;
const _FXOSC = 32000000;

const _LORA          = 0x80;
const _MODE_SLEEP    = 0x00;
const _MODE_STANDBY  = 0x01;
const _MODE_TX       = 0x03;
const _MODE_RX_CONT  = 0x05;
const _MODE_RX_SINGLE = 0x06;
const _MODE_CAD      = 0x07;

const _DIO0_RX_DONE  = 0x00;
const _DIO0_TX_DONE  = 0x40;
const _DIO0_CAD_DONE = 0x80;

/** Interrupt source flags: the bits of `RegIrqFlags` reported by `pollInterrupt()`. */
const SOURCE = Object.freeze({
    RX_TIMEOUT: 0x80,
    RX_DONE: 0x40,
    PAYLOAD_CRC_ERROR: 0x20,
    VALID_HEADER: 0x10,
    TX_DONE: 0x08,
    CAD_DONE: 0x04,
    FHSS_CHANGE_CHANNEL: 0x02,
    CAD_DETECTED: 0x01,
});

class _SX1272Base {
    /**
     * @param {object} connection - SPI connection (mode 0, at most 10 MHz) with
     *   `write`, `writeRead`; optional `intPin` (InputPin wired to DIO0).
     * @param {number} frequencyHz - Carrier frequency in Hz (860 MHz to 1020 MHz).
     * @param {boolean} [paBoost=true] - true if the antenna is wired to PA_BOOST
     *   (up to +20 dBm), false for RFO (up to +14 dBm).
     * @throws {RangeError} If `frequencyHz` is outside 860–1020 MHz.
     */
    constructor(connection, frequencyHz, paBoost = true) {
        this._connection = connection;
        this._resetPin = null;
        this._paBoost = paBoost;
        this._rxPending = false;
        this._callback = null;
        this._edgeHandler = null;
        this._pollTimer = null;
        this._checkFrequency(frequencyHz);
        this._frequencyHz = frequencyHz;
        this.maxSF = this.constructor.MAX_SF;
    }

    /**
     * Reset (RESET pin or a 10 ms power-on wait), verify `RegVersion` and run
     * the init sequence.
     * @returns {Promise<void>}
     * @throws {Error} If `RegVersion` is not 0x22.
     */
    async init() {
        if (this._resetPin) {
            await this._pulseReset();
        } else {
            await this._sleep(10);
        }
        await this._initRegisters();
    }

    _sleep(ms) {
        return new Promise(r => setTimeout(r, ms));
    }

    _checkFrequency(frequencyHz) {
        const c = this.constructor;
        if (frequencyHz < c.FREQ_MIN_HZ || frequencyHz > c.FREQ_MAX_HZ) {
            throw new RangeError(`frequencyHz ${frequencyHz} out of range [${c.FREQ_MIN_HZ}, ${c.FREQ_MAX_HZ}]`);
        }
    }

    async _pulseReset() {
        // RESET is active high: drive high for >= 100 us, release, wait 5 ms.
        await this._resetPin.set(true);
        await this._sleep(1);
        await this._resetPin.set(false);
        await this._sleep(5);
    }

    async _writeReg(reg, value) {
        await this._connection.write(Buffer.from([reg | 0x80, value & 0xFF]));
    }

    async _readReg(reg) {
        return (await this._connection.writeRead(Buffer.from([reg & 0x7F]), 1))[0];
    }

    async _burstWrite(reg, data) {
        await this._connection.write(Buffer.concat([Buffer.from([reg | 0x80]), Buffer.from(data)]));
    }

    async _burstRead(reg, n) {
        return Buffer.from(await this._connection.writeRead(Buffer.from([reg & 0x7F]), n));
    }

    async _initRegisters() {
        const version = await this._readReg(_REG_VERSION);
        if (version !== _EXPECTED_VERSION) {
            throw new Error(`SX1272 version mismatch: expected 0x22, got 0x${version.toString(16).padStart(2, '0')}`);
        }
        // LongRangeMode is writable only in SLEEP.
        await this._writeReg(_REG_OP_MODE, 0x00);
        await this._writeReg(_REG_OP_MODE, _LORA | _MODE_SLEEP);
        await this._writeFrequency(this._frequencyHz);
        await this._writeReg(_REG_FIFO_TX_BASE, 0x00);
        await this._writeReg(_REG_FIFO_RX_BASE, 0x00);
        await this._writeReg(_REG_LNA, 0x23);

        this._sf = 7;
        this._bwCode = 0;
        this._bwKhz = 125;
        this._crCode = 1;
        this._crcOn = true;
        this._implicitLength = 0;
        this._preamble = 8;
        this._symbTimeout = 0x64;
        this._ldro = 0;
        await this._writeModemConfig();
        await this._writeReg(_REG_SYMB_TIMEOUT, this._symbTimeout & 0xFF);
        await this._writeReg(_REG_PREAMBLE_MSB, 0x00);
        await this._writeReg(_REG_PREAMBLE_LSB, 0x08);
        await this._writeReg(_REG_PAYLOAD_LENGTH, 0x01);
        await this._writeReg(_REG_MAX_PAYLOAD_LEN, 0xFF);
        await this._writeReg(_REG_HOP_PERIOD, 0x00);
        await this._writeReg(_REG_SYNC_WORD, 0x12);
        // AutomaticIFOn (bit 7) must be cleared after every reset.
        const detect = await this._readReg(_REG_DETECT_OPTIMIZE);
        await this._writeReg(_REG_DETECT_OPTIMIZE, (detect & 0x78) | 0x03);
        await this._writeReg(_REG_DETECT_THRESH, 0x0A);
        await this._writeReg(_REG_INVERT_IQ, 0x27);
        await this._writeReg(_REG_INVERT_IQ2, 0x1D);
        await this._writeTxPower(this._paBoost ? 17 : 14, this._paBoost);
        await this._writeReg(_REG_IRQ_FLAGS_MASK, 0x00);
        await this._writeReg(_REG_IRQ_FLAGS, 0xFF);
        await this._writeReg(_REG_OP_MODE, _LORA | _MODE_STANDBY);
    }

    async _writeModemConfig() {
        await this._writeReg(_REG_MODEM_CONFIG_1,
            (this._bwCode << 6) | (this._crCode << 3) | (this._implicitLength ? 0x04 : 0x00) |
            (this._crcOn ? 0x02 : 0x00) | this._ldro);
        await this._writeReg(_REG_MODEM_CONFIG_2,
            (this._sf << 4) | 0x04 | ((this._symbTimeout >> 8) & 0x03));
    }

    async _writeFrequency(frequencyHz) {
        const frf = Math.round(frequencyHz * 524288 / _FXOSC);
        await this._writeReg(_REG_FRF_MSB, (frf >> 16) & 0xFF);
        await this._writeReg(_REG_FRF_MID, (frf >> 8) & 0xFF);
        await this._writeReg(_REG_FRF_LSB, frf & 0xFF);
    }

    async _setFrequency(frequencyHz) {
        this._checkFrequency(frequencyHz);
        await this._standby();
        await this._writeFrequency(frequencyHz);
        this._frequencyHz = frequencyHz;
    }

    async _writeTxPower(powerDbm, paBoost) {
        let power = Math.round(powerDbm);
        if (paBoost) {
            if (power >= 20) {
                await this._writeReg(_REG_PA_DAC, 0x87);
                await this._writeReg(_REG_OCP, 0x3B);
                await this._writeReg(_REG_PA_CONFIG, 0x80 | 0x0F);
            } else {
                power = Math.max(2, Math.min(17, power));
                await this._writeReg(_REG_PA_DAC, 0x84);
                await this._writeReg(_REG_OCP, 0x2B);
                await this._writeReg(_REG_PA_CONFIG, 0x80 | (power - 2));
            }
        } else {
            power = Math.max(-1, Math.min(14, power));
            await this._writeReg(_REG_PA_DAC, 0x84);
            await this._writeReg(_REG_OCP, 0x2B);
            await this._writeReg(_REG_PA_CONFIG, power + 1);
        }
    }

    async _setTxPower(powerDbm, paBoost) {
        const pin = (paBoost === null || paBoost === undefined) ? this._paBoost : paBoost;
        await this._writeTxPower(powerDbm, pin);
        this._paBoost = pin;
    }

    async _configure(sf, bandwidthKhz, codingRate, crc, implicitLength) {
        let bwCode;
        if (bandwidthKhz === 125) bwCode = 0;
        else if (bandwidthKhz === 250) bwCode = 1;
        else if (bandwidthKhz === 500) bwCode = 2;
        else throw new RangeError('bandwidthKhz must be 125, 250 or 500');
        if (sf < 6 || sf > this.maxSF) throw new RangeError(`sf ${sf} out of range [6, ${this.maxSF}]`);
        if (codingRate < 5 || codingRate > 8) throw new RangeError('codingRate must be in [5, 8]');
        if (implicitLength < 0 || implicitLength > 255) throw new RangeError('implicitLength must be in [0, 255]');
        if (sf === 6 && implicitLength === 0) throw new RangeError('SF6 requires implicit header (implicitLength > 0)');

        await this._standby();
        this._sf = sf;
        this._bwCode = bwCode;
        this._bwKhz = bandwidthKhz;
        this._crCode = codingRate - 4;
        this._crcOn = !!crc;
        this._implicitLength = implicitLength;
        // LowDataRateOptimize when T_sym = 2**SF / BW >= 16 ms.
        this._ldro = (2 ** sf) >= 16 * bandwidthKhz ? 1 : 0;
        await this._writeModemConfig();
        const detect = await this._readReg(_REG_DETECT_OPTIMIZE);
        if (sf === 6) {
            await this._writeReg(_REG_DETECT_OPTIMIZE, (detect & 0x78) | 0x05);
            await this._writeReg(_REG_DETECT_THRESH, 0x0C);
        } else {
            await this._writeReg(_REG_DETECT_OPTIMIZE, (detect & 0x78) | 0x03);
            await this._writeReg(_REG_DETECT_THRESH, 0x0A);
        }
        if (implicitLength) await this._writeReg(_REG_PAYLOAD_LENGTH, implicitLength);
    }

    _symbolTimeS() {
        return (2 ** this._sf) / (this._bwKhz * 1000);
    }

    _timeOnAir(length) {
        const sf = this._sf;
        const ih = this._implicitLength ? 1 : 0;
        const crc = this._crcOn ? 1 : 0;
        const num = 8 * length - 4 * sf + 28 + 16 * crc - 20 * ih;
        const den = 4 * (sf - 2 * this._ldro);
        const nPay = 8 + Math.max(Math.ceil(num / den) * (this._crCode + 4), 0);
        return (this._preamble + 4.25 + nPay) * this._symbolTimeS();
    }

    async _standby() {
        await this._writeReg(_REG_OP_MODE, _LORA | _MODE_STANDBY);
    }

    async _sleepMode() {
        await this._writeReg(_REG_OP_MODE, _LORA | _MODE_SLEEP);
    }

    async _startOperation(dio0) {
        await this._standby();
        await this._writeReg(_REG_IRQ_FLAGS, 0xFF);
        await this._writeReg(_REG_DIO_MAPPING_1, dio0);
        this._rxPending = false;
    }

    /**
     * Transmit one packet and wait for it to leave the antenna.
     * @param {Buffer|Uint8Array|number[]} data - Payload, 1–255 bytes; in implicit
     *   header mode exactly `implicitLength` bytes.
     * @returns {Promise<void>}
     * @throws {RangeError} If the length is invalid.
     * @throws {Error} If TxDone does not arrive within 2 × time on air + 100 ms.
     */
    async send(data) {
        const n = data.length;
        if (n < 1 || n > 255) throw new RangeError(`payload length ${n} not in 1..255`);
        if (this._implicitLength && n !== this._implicitLength) {
            throw new RangeError(`implicit header mode needs exactly ${this._implicitLength} bytes`);
        }
        await this._startOperation(_DIO0_TX_DONE);
        await this._writeReg(_REG_FIFO_ADDR_PTR, 0x00);
        await this._burstWrite(_REG_FIFO, data);
        await this._writeReg(_REG_PAYLOAD_LENGTH, n);
        await this._writeReg(_REG_OP_MODE, _LORA | _MODE_TX);

        const limit = Math.floor(2000 * this._timeOnAir(n)) + 100;
        const start = Date.now();
        for (;;) {
            if ((await this._readReg(_REG_IRQ_FLAGS)) & SOURCE.TX_DONE) break;
            if (Date.now() - start > limit) {
                await this._standby();
                throw new TimeoutError('SX1272 TX timeout');
            }
            await this._sleep(1);
        }
        await this._writeReg(_REG_IRQ_FLAGS, SOURCE.TX_DONE);
        await this._standby();
    }

    /**
     * Receive a single packet.
     * @param {number} [timeoutMs=2000] - Receive timeout in milliseconds.
     * @returns {Promise<Buffer|null>} Payload, or null on timeout or payload CRC error.
     */
    async receive(timeoutMs = 2000) {
        return this._receive(timeoutMs, null);
    }

    async _receive(timeoutMs, pin) {
        await this._startOperation(_DIO0_RX_DONE);
        const symbols = Math.max(4, Math.min(1023, Math.ceil(timeoutMs / 1000 / this._symbolTimeS())));
        this._symbTimeout = symbols;
        await this._writeReg(_REG_MODEM_CONFIG_2, (this._sf << 4) | 0x04 | ((symbols >> 8) & 0x03));
        await this._writeReg(_REG_SYMB_TIMEOUT, symbols & 0xFF);
        await this._writeReg(_REG_FIFO_ADDR_PTR, 0x00);
        if (this._implicitLength) await this._writeReg(_REG_PAYLOAD_LENGTH, this._implicitLength);
        await this._writeReg(_REG_OP_MODE, _LORA | _MODE_RX_SINGLE);

        const guard = timeoutMs + Math.floor(1000 * this._timeOnAir(255)) + 1;
        const start = Date.now();
        for (;;) {
            let flags = await this._readReg(_REG_IRQ_FLAGS);
            // Only RxDone is mapped to DIO0; a timeout shows in the register.
            if (pin && !(await pin.isHigh())) flags &= SOURCE.RX_TIMEOUT;
            if (flags & SOURCE.RX_DONE) {
                await this._writeReg(_REG_IRQ_FLAGS, 0xFF);
                if (flags & SOURCE.PAYLOAD_CRC_ERROR) return null;
                return this._readPayload();
            }
            if (flags & SOURCE.RX_TIMEOUT) {
                await this._writeReg(_REG_IRQ_FLAGS, SOURCE.RX_TIMEOUT);
                if (Date.now() - start >= timeoutMs) return null;
                // Timeout longer than 1023 symbols: arm RXSINGLE again.
                await this._writeReg(_REG_FIFO_ADDR_PTR, 0x00);
                await this._writeReg(_REG_OP_MODE, _LORA | _MODE_RX_SINGLE);
            }
            if (Date.now() - start > guard) {
                await this._standby();
                return null;
            }
            await this._sleep(1);
        }
    }

    async _readPayload() {
        const current = await this._readReg(_REG_FIFO_RX_CURRENT);
        await this._writeReg(_REG_FIFO_ADDR_PTR, current);
        const length = await this._readReg(_REG_RX_NB_BYTES);
        if (length === 0) return Buffer.alloc(0);
        return this._burstRead(_REG_FIFO, length);
    }

    async _receiveContinuous() {
        await this._startOperation(_DIO0_RX_DONE);
        await this._writeReg(_REG_FIFO_ADDR_PTR, 0x00);
        if (this._implicitLength) await this._writeReg(_REG_PAYLOAD_LENGTH, this._implicitLength);
        await this._writeReg(_REG_OP_MODE, _LORA | _MODE_RX_CONT);
    }

    async _readPacket() {
        const flags = await this._readReg(_REG_IRQ_FLAGS);
        if (!(flags & SOURCE.RX_DONE) && !this._rxPending) return null;
        this._rxPending = false;
        if (flags) await this._writeReg(_REG_IRQ_FLAGS, flags);
        if (flags & SOURCE.PAYLOAD_CRC_ERROR) return null;
        return this._readPayload();
    }

    async _channelActive() {
        await this._startOperation(_DIO0_CAD_DONE);
        await this._writeReg(_REG_OP_MODE, _LORA | _MODE_CAD);
        const limit = 100 + Math.floor(8000 * this._symbolTimeS());
        const start = Date.now();
        let flags;
        for (;;) {
            flags = await this._readReg(_REG_IRQ_FLAGS);
            if (flags & SOURCE.CAD_DONE) break;
            if (Date.now() - start > limit) {
                await this._standby();
                throw new TimeoutError('SX1272 CAD timeout');
            }
            await this._sleep(1);
        }
        await this._writeReg(_REG_IRQ_FLAGS, SOURCE.CAD_DONE | SOURCE.CAD_DETECTED);
        await this._standby();
        return (flags & SOURCE.CAD_DETECTED) !== 0;
    }

    async _lastPacketSnr() {
        let raw = await this._readReg(_REG_PKT_SNR);
        if (raw & 0x80) raw -= 0x100;
        return raw / 4;
    }
}

/**
 * Mixin that adds the Full-stage API to a Minimal class.
 * Usage: `class SX1272Full extends _SX1272FullMixin(SX1272Minimal) {}`.
 * @param {typeof _SX1272Base} Base - A `*Minimal` class.
 * @returns {typeof _SX1272Base} A subclass with the Full API added.
 */
const _SX1272FullMixin = (Base) => class extends Base {
    /**
     * @param {object} connection - SPI connection; its `intPin` (InputPin wired to
     *   DIO0, active high) is optional.
     * @param {number} frequencyHz - Carrier frequency in Hz (860 MHz to 1020 MHz).
     * @param {boolean} [paBoost=true] - true for the PA_BOOST pin, false for RFO.
     * @param {import('../../connection/output_pin').OutputPin|null} [resetPin=null] -
     *   Optional OutputPin wired to RESET (active high). The driver drives it low
     *   after the pulse; a board that can float the pin may do so instead.
     */
    constructor(connection, frequencyHz, paBoost = true, resetPin = null) {
        super(connection, frequencyHz, paBoost);
        this._resetPin = resetPin;
    }

    /**
     * Pulse RESET and re-run the init sequence (restores all defaults).
     * @returns {Promise<void>}
     * @throws {Error} If no `resetPin` was passed to the constructor.
     */
    async reset() {
        if (!this._resetPin) throw new Error('reset() requires a resetPin');
        await this._pulseReset();
        await this._initRegisters();
    }

    /**
     * Configure the LoRa modulation parameters.
     * @param {number} sf - Spreading factor 6–12 (SX1273: 6–9).
     * @param {number} bandwidthKhz - 125, 250 or 500.
     * @param {number} codingRate - Denominator 5–8 (4/5 … 4/8).
     * @param {boolean} [crc=true] - Append and check a payload CRC.
     * @param {number} [implicitLength=0] - Greater than 0 selects implicit header
     *   mode with this payload length; required for SF6.
     * @returns {Promise<void>}
     * @throws {RangeError} If an argument is out of range.
     */
    async configure(sf, bandwidthKhz, codingRate, crc = true, implicitLength = 0) {
        await this._configure(sf, bandwidthKhz, codingRate, crc, implicitLength);
    }

    /**
     * Set the carrier frequency (returns to STDBY first).
     * @param {number} frequencyHz - Carrier frequency in Hz (860 MHz to 1020 MHz).
     * @returns {Promise<void>}
     * @throws {RangeError} If out of range.
     */
    async setFrequency(frequencyHz) {
        await this._setFrequency(frequencyHz);
    }

    /**
     * Set the TX output power.
     * @param {number} powerDbm - RFO: −1…+14 dBm. PA_BOOST: +2…+17, or +20
     *   (high power, duty cycle at most 1 %); 18 and 19 are clamped to 17.
     * @param {boolean|null} [paBoost=null] - true PA_BOOST, false RFO, null keeps the pin.
     * @returns {Promise<void>}
     */
    async setTxPower(powerDbm, paBoost = null) {
        await this._setTxPower(powerDbm, paBoost);
    }

    /**
     * Set the preamble length.
     * @param {number} symbols - 6–65535.
     * @returns {Promise<void>}
     * @throws {RangeError} If out of range.
     */
    async setPreambleLength(symbols) {
        if (symbols < 6 || symbols > 65535) throw new RangeError('symbols must be in [6, 65535]');
        await this._writeReg(_REG_PREAMBLE_MSB, (symbols >> 8) & 0xFF);
        await this._writeReg(_REG_PREAMBLE_LSB, symbols & 0xFF);
        this._preamble = symbols;
    }

    /**
     * Set the LoRa sync word.
     * @param {number} syncWord - 0x12 private (default), 0x34 LoRaWAN.
     * @returns {Promise<void>}
     */
    async setSyncWord(syncWord) {
        await this._writeReg(_REG_SYNC_WORD, syncWord);
    }

    /**
     * Invert the I and Q signals on the receive and/or transmit path.
     * @param {boolean} [rx=false] - Invert the RX path.
     * @param {boolean} [tx=false] - Invert the TX path.
     * @returns {Promise<void>}
     */
    async setInvertIq(rx = false, tx = false) {
        await this._writeReg(_REG_INVERT_IQ, 0x26 | (tx ? 0x00 : 0x01) | (rx ? 0x40 : 0x00));
        await this._writeReg(_REG_INVERT_IQ2, (rx || tx) ? 0x19 : 0x1D);
    }

    /**
     * Receive a single packet.
     * @param {number} [timeoutMs=2000] - Receive timeout in milliseconds.
     * @param {boolean} [useInterrupt=false] - Wait on the DIO0 level (`connection.intPin`)
     *   instead of polling RegIrqFlags for RxDone.
     * @returns {Promise<Buffer|null>} Payload, or null on timeout or payload CRC error.
     * @throws {Error} If `useInterrupt` is true and the connection has no `intPin`.
     */
    async receive(timeoutMs = 2000, useInterrupt = false) {
        let pin = null;
        if (useInterrupt) {
            pin = this._connection.intPin || null;
            if (!pin) throw new Error('useInterrupt=true requires connection.intPin');
        }
        return this._receive(timeoutMs, pin);
    }

    /**
     * Enter continuous receive mode; fetch packets with `readPacket()`.
     * @returns {Promise<void>}
     */
    async receiveContinuous() {
        await this._receiveContinuous();
    }

    /**
     * Fetch the next packet received in continuous mode.
     * @returns {Promise<Buffer|null>} Payload, or null if none is waiting or it had a CRC error.
     */
    async readPacket() {
        return this._readPacket();
    }

    /**
     * Leave receive mode and return to STDBY.
     * @returns {Promise<void>}
     */
    async stopReceive() {
        await this._standby();
    }

    /**
     * Run channel activity detection.
     * @returns {Promise<boolean>} true if a LoRa preamble was detected.
     * @throws {Error} If CadDone does not arrive in time.
     */
    async channelActive() {
        return this._channelActive();
    }

    /**
     * Time on air of a packet with the current settings.
     * @param {number} length - Payload length in bytes.
     * @returns {number} Duration in seconds.
     */
    timeOnAir(length) {
        return this._timeOnAir(length);
    }

    /**
     * Current channel RSSI in dBm (valid in RX modes).
     * @returns {Promise<number>}
     */
    async rssi() {
        return -139 + await this._readReg(_REG_RSSI);
    }

    /**
     * RSSI of the last received packet in dBm.
     * @returns {Promise<number>}
     */
    async lastPacketRssi() {
        const raw = await this._readReg(_REG_PKT_RSSI);
        const snr = await this._lastPacketSnr();
        return snr < 0 ? -139 + raw + snr : -139 + raw;
    }

    /**
     * SNR of the last received packet in dB (0.25 dB resolution).
     * @returns {Promise<number>}
     */
    async lastPacketSnr() {
        return this._lastPacketSnr();
    }

    /**
     * Enter SLEEP mode (lowest power; FIFO contents are lost).
     * @returns {Promise<void>}
     */
    async sleep() {
        await this._sleepMode();
    }

    /**
     * Enter STANDBY mode (crystal on, FIFO accessible).
     * @returns {Promise<void>}
     */
    async standby() {
        await this._standby();
    }

    /**
     * Read `RegVersion` (0x22 for the SX1272 and SX1273).
     * @returns {Promise<number>}
     */
    async version() {
        return this._readReg(_REG_VERSION);
    }

    /**
     * Subscribe to DIO0 (RxDone, TxDone or CadDone, whichever is running):
     * rising edge on `connection.intPin`, or a 5 ms polling timer without one.
     * @param {function(number): void} callback - Called with the `RegIrqFlags`
     *   value read at the interrupt (test it against `SOURCE`).
     * @returns {Promise<void>}
     */
    async onInterrupt(callback) {
        this._callback = callback;
        const dispatch = async () => {
            const status = await this.pollInterrupt();
            if (status && this._callback) this._callback(status);
        };
        if (this._connection.intPin) {
            this._edgeHandler = guard(this, dispatch);
            await this._connection.intPin.onEdge(this._edgeHandler, 'rising');
        } else {
            this._pollTimer = setInterval(guard(this, dispatch), 5);
        }
    }

    /**
     * Unsubscribe from DIO0.
     * @returns {Promise<void>}
     */
    async offInterrupt() {
        if (this._connection.intPin && this._edgeHandler) {
            await this._connection.intPin.offEdge(this._edgeHandler);
            this._edgeHandler = null;
        }
        if (this._pollTimer) {
            clearInterval(this._pollTimer);
            this._pollTimer = null;
        }
        this._callback = null;
    }

    /**
     * Read and clear `RegIrqFlags`. An RxDone without a payload CRC error is
     * remembered, so a following `readPacket()` still returns the packet.
     * @returns {Promise<number>} The flags before clearing (test against `SOURCE`).
     */
    async pollInterrupt() {
        const flags = await this._readReg(_REG_IRQ_FLAGS);
        if (flags) {
            await this._writeReg(_REG_IRQ_FLAGS, flags);
            if (flags & SOURCE.RX_DONE) this._rxPending = !(flags & SOURCE.PAYLOAD_CRC_ERROR);
        }
        return flags;
    }
};

/** SX1272 minimal driver: send and receive LoRa packets (SF 6–12). */
class SX1272Minimal extends _SX1272Base {}
SX1272Minimal.FREQ_MIN_HZ = 860000000;
SX1272Minimal.FREQ_MAX_HZ = 1020000000;
SX1272Minimal.MAX_SF = 12;

/** SX1273 minimal driver: send and receive LoRa packets (SF 6–9). */
class SX1273Minimal extends _SX1272Base {}
SX1273Minimal.FREQ_MIN_HZ = 860000000;
SX1273Minimal.FREQ_MAX_HZ = 1020000000;
SX1273Minimal.MAX_SF = 9;

/** SX1272 full driver: complete LoRa configuration, CAD, RSSI/SNR, interrupt. */
class SX1272Full extends _SX1272FullMixin(SX1272Minimal) {}

/** SX1273 full driver: complete LoRa configuration, CAD, RSSI/SNR, interrupt. */
class SX1273Full extends _SX1272FullMixin(SX1273Minimal) {}

module.exports = { SX1272Minimal, SX1273Minimal, SX1272Full, SX1273Full, SOURCE };
