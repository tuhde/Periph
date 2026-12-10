'use strict';

const { SSD1306Minimal, SSD1306Full, PROFILE: BASE_PROFILE } = require('./ssd1306');
const { SpiOledBus } = require('./mono_oled');

const PUMP_CODES = { 7.5: 0x12, 8.0: 0x52, 9.0: 0x72, 10.0: 0x92 };
const ADDR_CODES = { page: 0x02, vertical: 0x01, seg_page: 0x09 };

/** Pre-charge nibble of the SSD1312: units of 2 DCLK, 1..15. */
const precharge = (dclk) => Math.min(15, Math.max(1, (dclk + 1) >> 1));

/** Initialization profile: charge pump byte 0x12 (the SSD1306's 0x14 is invalid here), 20 ms wait before the reset, optional internal IREF. */
function profileFor(internalIref) {
    return Object.freeze({ ...BASE_PROFILE, pumpOn: 0x12, preResetMs: 20, extra: internalIref ? [0xAD, 0x50] : [] });
}

/**
 * SSD1312 128 x 64 OLED controller-driver — minimal interface (I²C).
 *
 * A thin subclass of `SSD1306Minimal`: framebuffer, drawing and transport are inherited. The initialization
 * differs: a 20 ms wait (t0) before the reset pulse, the charge pump byte `0x8D 0x12` (the SSD1306's `0x14` is
 * not valid here), `0xD9 0x22` in units of 2 DCLK and an optional internal IREF (`0xAD`). `show()` always uses
 * page addressing.
 *
 * @param {object} connection - I2CConnection at 0x3C or 0x3D.
 * @param {number} [width=128] - Visible columns, 1..128.
 * @param {number} [height=64] - Rows, a multiple of 8, 16..64.
 * @param {boolean} [externalVcc=false] - True when the board supplies VCC (charge pump stays off).
 * @param {boolean} [internalIref=false] - True to select the internal IREF (`0xAD 0x50`).
 * @param {object} [bus] - Internal: transport override used by the SPI classes.
 */
class SSD1312Minimal extends SSD1306Minimal {
    constructor(connection, width = 128, height = 64, externalVcc = false, internalIref = false, bus = null) {
        super(connection, width, height, externalVcc, bus, profileFor(internalIref));
    }
}

/**
 * SSD1312 OLED controller-driver — full interface (I²C).
 *
 * Extends `SSD1306Full` (inherited unchanged: drawing, display control, flip, start line, offset, multiplex,
 * clock, raw commands) and overrides what differs on the SSD1312: contrast range, pre-charge units, VCOMH mask,
 * charge pump voltages, the SEG pin configuration (`setComConfig`) and the addressing modes. The scrolling
 * commands are not documented for this chip: the scroll methods reject. New: internal IREF and command lock.
 *
 * @param {object} connection - I2CConnection at 0x3C or 0x3D.
 * @param {number} [width=128] - Visible columns, 1..128.
 * @param {number} [height=64] - Rows, a multiple of 8, 16..64.
 * @param {boolean} [externalVcc=false] - True when the board supplies VCC (charge pump off).
 * @param {boolean} [internalIref=false] - True to select the internal IREF at initialization.
 * @param {object} [bus] - Internal: transport override used by the SPI classes.
 */
class SSD1312Full extends SSD1306Full {
    constructor(connection, width = 128, height = 64, externalVcc = false, internalIref = false, bus = null) {
        super(connection, width, height, externalVcc, bus, profileFor(internalIref));
    }

    _checkRamAccess() {
        if (this._mode === 'seg_page') throw new Error('seg_page addressing is for raw data only; call setAddressingMode("page") first');
        super._checkRamAccess();
    }

    /** Set the segment output current; 0x00 is invalid on this chip and is raised to 1. @param {number} value - 1..255. @returns {Promise<void>} */
    async setContrast(value) {
        await this._ready;
        await this._command(0x81, Math.min(255, Math.max(1, value)));
    }

    /**
     * Set the pre-charge phase periods in DCLK (the chip counts units of 2 DCLK; odd values round up).
     * @param {number} phase1 - DCLKs, 2..30.
     * @param {number} phase2 - DCLKs, 2..30 (reset 4 + 4).
     * @returns {Promise<void>}
     */
    async setPrecharge(phase1, phase2) {
        await this._ready;
        await this._command(0xD9, (precharge(phase2) << 4) | precharge(phase1));
    }

    /** Set the VCOMH deselect level (only bits 5:4 used; 0x20 reset). @param {number} value - 0x00..0x30. @returns {Promise<void>} */
    async setVcomh(value) {
        await this._ready;
        await this._command(0xDB, value & 0x30);
    }

    /**
     * Enable or disable the internal charge pump (takes effect with the display on; send before `setDisplay(true)`).
     * @param {boolean} enabled - True for the internal pump, false to disable it (external VCC).
     * @param {number} [voltage=7.5] - Pump output 7.5, 8.0, 9.0 or 10.0 V.
     * @returns {Promise<void>}
     * @throws {RangeError} If voltage is not one of the four values.
     */
    async setChargePump(enabled, voltage = 7.5) {
        if (!(voltage in PUMP_CODES)) throw new RangeError('voltage must be 7.5, 8.0, 9.0 or 10.0');
        await this._ready;
        await this._command(0x8D, enabled ? PUMP_CODES[voltage] : 0x10);
    }

    /**
     * Select the SEG pin hardware configuration (`0xDA`; the name is kept for API compatibility).
     * @param {boolean} [alternative=true] - True for odd / even (reset), false for sequential.
     * @param {boolean} [swap=false] - True to swap SEG left / right.
     * @returns {Promise<void>}
     */
    async setComConfig(alternative = true, swap = false) {
        await this._ready;
        await this._command(0xDA, (alternative ? 0x10 : 0) | (swap ? 0x20 : 0));
    }

    /**
     * Select the RAM addressing mode. 'vertical' is COM-Page H-mode (`show()` then uses the vertical procedure);
     * 'seg_page' is SEG-Page H-mode for raw data only (`show()` rejects until 'page' is selected again).
     * @param {string} mode - 'page' (reset default), 'vertical' or 'seg_page'.
     * @returns {Promise<void>}
     * @throws {RangeError} If mode is 'horizontal' (not defined on this chip) or unknown.
     */
    async setAddressingMode(mode) {
        if (!(mode in ADDR_CODES)) throw new RangeError('mode must be page, vertical or seg_page (horizontal is not defined on the SSD1312)');
        await this._ready;
        this._mode = mode;
        await this._command(0x20, ADDR_CODES[mode]);
    }

    /** Not supported: the scrolling commands are not documented for the SSD1312. @returns {Promise<void>} @throws {Error} Always. */
    async setScrollHorizontal() { throw new Error('scrolling is not documented for the SSD1312'); }

    /** Not supported (see `setScrollHorizontal`). @returns {Promise<void>} @throws {Error} Always. */
    async setScrollVertical() { throw new Error('scrolling is not documented for the SSD1312'); }

    /** Not supported (see `setScrollHorizontal`). @returns {Promise<void>} @throws {Error} Always. */
    async setScrollArea() { throw new Error('scrolling is not documented for the SSD1312'); }

    /** Not supported (see `setScrollHorizontal`). @returns {Promise<void>} @throws {Error} Always. */
    async scrollStart() { throw new Error('scrolling is not documented for the SSD1312'); }

    /** Not supported (see `setScrollHorizontal`). @returns {Promise<void>} @throws {Error} Always. */
    async scrollStop() { throw new Error('scrolling is not documented for the SSD1312'); }

    /**
     * Select the internal or the external IREF (send with the display off).
     * @param {boolean} enabled - True for the internal IREF (0xAD 0x50), false for the external IREF (0xAD 0x40).
     * @returns {Promise<void>}
     */
    async setInternalIref(enabled) {
        await this._ready;
        await this._command(0xAD, enabled ? 0x50 : 0x40);
    }

    /**
     * Lock or unlock the command interface; while locked the chip ignores everything except the unlock (0xFD 0x12).
     * @param {boolean} lock - True to lock (0x16), false to unlock (0x12).
     * @returns {Promise<void>}
     */
    async setCommandLock(lock) {
        await this._ready;
        await this._command(0xFD, lock ? 0x16 : 0x12);
    }
}

/**
 * SSD1312 over 4-wire SPI — minimal interface (see `SSD1312Minimal`).
 * SPI mode 0, up to 20 MHz (4 MHz recommended); every command byte is sent with D/C low.
 *
 * @param {object} connection - DisplayConnection.
 * @param {number} [width=128] - Visible columns, 1..128.
 * @param {number} [height=64] - Rows, a multiple of 8, 16..64.
 * @param {boolean} [externalVcc=false] - True when the board supplies VCC (charge pump off).
 * @param {boolean} [internalIref=false] - True to select the internal IREF at initialization.
 */
class SSD1312SpiMinimal extends SSD1312Minimal {
    constructor(connection, width = 128, height = 64, externalVcc = false, internalIref = false) {
        super(null, width, height, externalVcc, internalIref, new SpiOledBus(connection));
    }
}

/**
 * SSD1312 over 4-wire SPI — full interface (see `SSD1312Full`).
 *
 * @param {object} connection - DisplayConnection.
 * @param {number} [width=128] - Visible columns, 1..128.
 * @param {number} [height=64] - Rows, a multiple of 8, 16..64.
 * @param {boolean} [externalVcc=false] - True when the board supplies VCC (charge pump off).
 * @param {boolean} [internalIref=false] - True to select the internal IREF at initialization.
 */
class SSD1312SpiFull extends SSD1312Full {
    constructor(connection, width = 128, height = 64, externalVcc = false, internalIref = false) {
        super(null, width, height, externalVcc, internalIref, new SpiOledBus(connection));
    }
}

module.exports = { SSD1312Minimal, SSD1312Full, SSD1312SpiMinimal, SSD1312SpiFull };
