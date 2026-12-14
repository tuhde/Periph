'use strict';

const { ST756xCore, withFull, spiVariant } = require('./st7565');

const _CMD_RATIO = 0x20;        // | RR
const _CMD_APC0 = 0xFA;         // + TC << 7 | 0x10 | WA (UC1701x only)
const _CONTRAST_LIMIT = Object.freeze({ 5: 62, 6: 48, 7: 37 });

const spiBus = (connection) => spiVariant(connection, {}).bus;

function checkRatioCode(ratio) {
    if (!(Number.isInteger(ratio) && ratio >= 0 && ratio <= 7)) throw new RangeError('resistorRatio must be 0..7');
    return ratio;
}

/** `setResistorRatio()` of the UC1701 and NT7534 Full classes. */
const withResistorRatio = (Base) => class extends Base {
    /** Hook: wait after the software reset of `refresh()`, in milliseconds. */
    get _refreshWaitMs() { return 10; }

    /**
     * Set the voltage regulator resistor ratio (coarse contrast).
     * @param {number} ratio - Ratio code 0..7; the resulting ratio differs between the chips.
     *   UC1701: rejected if the current contrast exceeds the VLCD limit of the new ratio.
     * @returns {Promise<void>}
     */
    async setResistorRatio(ratio) {
        checkRatioCode(ratio);
        this._checkDrive(ratio, this._contrast);
        this._rr = ratio;
        await this._ready;
        await this._command(_CMD_RATIO | ratio);
    }
};

/**
 * UC1701x 132 x 65 LCD controller-driver — minimal interface (4-wire SPI).
 *
 * Drives a monochrome LCD (by default the 102 x 64 EA DOGS102) through a display connection. All
 * drawing goes into a framebuffer of width * height / 8 bytes; `show()` sends it page by page. The
 * chip cannot be read. LCD drive voltage: V = K[resistorRatio] * (1 - (63 - contrast) / 162) * 1.68 V,
 * to be kept under 11.5 V: ratio 5 allows contrast up to 62, ratio 6 up to 48 and ratio 7 up to 37.
 * A 128 x 64 module needs at least width 128 and a matching columnOffset (commonly 0, unverified).
 *
 * @param {object} connection - DisplayConnection (4-wire, D/C = CD, RES = RST).
 * @param {number} [width=102] - Visible columns, 1..132.
 * @param {number} [height=64] - Rows, a multiple of 8 and at most 64.
 * @param {number} [columnOffset=30] - First SEG output wired to the panel.
 * @param {number} [bias=9] - LCD bias, 7 or 9.
 * @param {number} [resistorRatio=7] - Regulator resistor ratio code 0..7.
 * @param {number} [contrast=16] - Electronic volume 0..63 (within the VLCD limit).
 * @param {boolean} [segReverse=true] - Reverse the SEG direction.
 * @param {boolean} [comReverse=false] - Reverse the COM direction.
 */
class UC1701Minimal extends ST756xCore {
    constructor(connection, width = 102, height = 64, columnOffset = 30, bias = 9, resistorRatio = 7, contrast = 16,
                segReverse = true, comReverse = false) {
        super(spiBus(connection), width, height, columnOffset, bias, checkRatioCode(resistorRatio), contrast,
              segReverse, comReverse, { _apc0: 0x90 });
    }

    get _resetWaitMs() { return 120; }

    _checkDrive(ratioCode, contrast) {
        const limit = _CONTRAST_LIMIT[ratioCode] ?? 63;
        if (contrast > limit) {
            throw new RangeError(`contrast must be at most ${limit} at resistor ratio ${ratioCode} (VLCD limit)`);
        }
    }

    _driveCommands() {
        return [...super._driveCommands(), _CMD_APC0, this._apc0];
    }
}

/**
 * UC1701x LCD controller-driver — full interface (4-wire SPI).
 *
 * The Full methods of the ST7565 family (without booster and float regulation ratio),
 * setResistorRatio() and setTempCompensation(). Constructor arguments are those of UC1701Minimal.
 * `sleep()` enters power save; before cutting power call `sendCommand(0xE2)` and wait 3 ms so the
 * LCD capacitors discharge.
 */
class UC1701Full extends withResistorRatio(withFull(UC1701Minimal)) {
    /**
     * Set the temperature compensation of the LCD voltage.
     * @param {number} percentPerC - -0.05 or -0.11 (percent per degree Celsius).
     * @returns {Promise<void>}
     */
    async setTempCompensation(percentPerC) {
        if (percentPerC !== -0.05 && percentPerC !== -0.11) throw new RangeError('percentPerC must be -0.05 or -0.11');
        this._apc0 = percentPerC === -0.11 ? 0x90 : 0x10;
        await this._ready;
        await this._command(_CMD_APC0, this._apc0);
    }
}

/**
 * NT7534 132 x 65 LCD controller-driver — minimal interface (4-wire SPI).
 *
 * LCD drive voltage: V = K[resistorRatio] * (1 - (63 - contrast) / 162) * 2.1 V with K = 3.0 .. 6.0
 * (codes 0..6) and 6.4 (code 7). The default geometry and orientation are not verified on a module.
 *
 * @param {object} connection - DisplayConnection (4-wire, D/C = A0, RES = RES).
 * @param {number} [width=128] - Visible columns, 1..132.
 * @param {number} [height=64] - Rows, a multiple of 8 and at most 64.
 * @param {number} [columnOffset=0] - First SEG output wired to the panel.
 * @param {number} [bias=9] - LCD bias, 7 or 9.
 * @param {number} [resistorRatio=4] - Regulator resistor ratio code 0..7.
 * @param {number} [contrast=32] - Electronic volume 0..63.
 * @param {boolean} [segReverse=false] - Reverse the SEG direction.
 * @param {boolean} [comReverse=true] - Reverse the COM direction.
 */
class NT7534Minimal extends ST756xCore {
    constructor(connection, width = 128, height = 64, columnOffset = 0, bias = 9, resistorRatio = 4, contrast = 32,
                segReverse = false, comReverse = true) {
        super(spiBus(connection), width, height, columnOffset, bias, checkRatioCode(resistorRatio), contrast,
              segReverse, comReverse, { _nLine: 0 });
    }

    async _refreshExtra() {
        if (this._nLine) await this._command(0x85, this._nLine - 1);
    }
}

/**
 * NT7534 LCD controller-driver — full interface (4-wire SPI).
 *
 * The Full methods of the ST7565 family (without booster and float regulation ratio),
 * setResistorRatio() and setNLine(). Constructor arguments are those of NT7534Minimal.
 */
class NT7534Full extends withResistorRatio(withFull(NT7534Minimal)) {
    /**
     * Set N-line inversion.
     * @param {number} lines - 1..32 lines, or 0 for frame inversion.
     * @returns {Promise<void>}
     */
    async setNLine(lines) {
        if (!(lines >= 0 && lines <= 32)) throw new RangeError('lines must be 0..32');
        this._nLine = lines;
        await this._ready;
        if (lines) await this._command(0x85, lines - 1);
        else await this._command(0x84);
    }
}

module.exports = { UC1701Minimal, UC1701Full, NT7534Minimal, NT7534Full };
