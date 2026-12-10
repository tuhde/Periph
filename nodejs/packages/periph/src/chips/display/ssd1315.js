'use strict';

const { SSD1306Minimal, SSD1306Full, PROFILE: BASE_PROFILE, sleepMs } = require('./ssd1306');
const { SpiOledBus } = require('./mono_oled');

const PUMP_CODES = { 7.5: 0x14, 8.5: 0x94, 9.0: 0x95 };
const FADE_CODES = { off: 0x00, fade: 0x20, blink: 0x30 };

/** Pre-charge nibble of the SSD1315: units of 2 DCLK, 1..15. */
const precharge = (dclk) => Math.min(15, Math.max(1, (dclk + 1) >> 1));

/** Initialization profile: 20 ms wait before the reset (t0) and the optional internal IREF byte pair. */
function profileFor(internalIref) {
    if (internalIref !== null && internalIref !== 0 && internalIref !== 1) {
        throw new RangeError('internalIref must be null, 0 (19 uA) or 1 (30 uA)');
    }
    return Object.freeze({ ...BASE_PROFILE, preResetMs: 20, extra: internalIref === null ? [] : [0xAD, internalIref ? 0x30 : 0x10] });
}

/**
 * SSD1315 128 x 64 OLED controller-driver — minimal interface (I²C).
 *
 * A thin subclass of `SSD1306Minimal`: the chip is command-compatible with the SSD1306, so framebuffer,
 * drawing and transport are inherited. The initialization differs in three places: a 20 ms wait (t0) before
 * the reset pulse, the pre-charge byte `0xD9 0x22` meaning 4 + 4 DCLK (units of 2 DCLK), and an optional
 * internal IREF (`0xAD`).
 *
 * @param {object} connection - I2CConnection at 0x3C or 0x3D.
 * @param {number} [width=128] - Visible columns, 1..128.
 * @param {number} [height=64] - Rows, a multiple of 8, 16..64.
 * @param {boolean} [externalVcc=false] - True when the board supplies VCC (charge pump stays off).
 * @param {?number} [internalIref=null] - null keeps the external IREF resistor (reset state), 0 selects the
 *   internal IREF of 19 uA, 1 the internal IREF of 30 uA.
 * @param {object} [bus] - Internal: transport override used by the SPI classes.
 */
class SSD1315Minimal extends SSD1306Minimal {
    constructor(connection, width = 128, height = 64, externalVcc = false, internalIref = null, bus = null) {
        super(connection, width, height, externalVcc, bus, profileFor(internalIref));
    }
}

/**
 * SSD1315 OLED controller-driver — full interface (I²C).
 *
 * Extends `SSD1306Full` (inherited unchanged: drawing, display control, flip, start line, offset, multiplex,
 * clock, COM configuration, addressing mode, scroll area, scroll start / stop, raw commands) and overrides what
 * differs on the SSD1315: contrast range, pre-charge units, VCOMH mask, charge pump voltages and the two
 * column-windowed scroll setups. New: internal IREF, content scroll, fade / blink and zoom.
 *
 * @param {object} connection - I2CConnection at 0x3C or 0x3D.
 * @param {number} [width=128] - Visible columns, 1..128.
 * @param {number} [height=64] - Rows, a multiple of 8, 16..64.
 * @param {boolean} [externalVcc=false] - True when the board supplies VCC (charge pump off).
 * @param {?number} [internalIref=null] - null (external IREF), 0 (internal 19 uA) or 1 (internal 30 uA).
 * @param {object} [bus] - Internal: transport override used by the SPI classes.
 */
class SSD1315Full extends SSD1306Full {
    constructor(connection, width = 128, height = 64, externalVcc = false, internalIref = null, bus = null) {
        super(connection, width, height, externalVcc, bus, profileFor(internalIref));
        this._comAlternative = height > 32;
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
     * 8.5 V needs VBAT >= 3.6 V, 9.0 V needs VBAT >= 3.8 V.
     * @param {boolean} enabled - True for the internal pump, false to disable it (external VCC).
     * @param {number} [voltage=7.5] - Pump output 7.5, 8.5 or 9.0 V.
     * @returns {Promise<void>}
     * @throws {RangeError} If voltage is not one of the three values.
     */
    async setChargePump(enabled, voltage = 7.5) {
        if (!(voltage in PUMP_CODES)) throw new RangeError('voltage must be 7.5, 8.5 or 9.0');
        await this._ready;
        await this._command(0x8D, enabled ? PUMP_CODES[voltage] : 0x10);
    }

    /**
     * Select the COM pin hardware configuration (zoom needs the alternative one; the choice is remembered).
     * @param {boolean} alternative - True for alternative (reset), false for sequential.
     * @param {boolean} [remap=false] - True to enable the COM left / right remap.
     * @returns {Promise<void>}
     */
    async setComConfig(alternative, remap = false) {
        this._comAlternative = !!alternative;
        await super.setComConfig(alternative, remap);
    }

    /**
     * Set up a continuous horizontal scroll, one column per step (start it with `scrollStart`). Do not call while scrolling.
     * @param {boolean} right - True to scroll right.
     * @param {number} startPage - 0..7.
     * @param {number} endPage - startPage..7.
     * @param {number} interval - Table index 0..7 = 6, 32, 64, 128, 3, 4, 5, 2 frames per step.
     * @param {number} [startCol=0] - First scrolled column, 0..127.
     * @param {number} [endCol=127] - Last scrolled column, startCol..127.
     * @returns {Promise<void>}
     */
    async setScrollHorizontal(right, startPage, endPage, interval, startCol = 0, endCol = 127) {
        await this._ready;
        await this._command(right ? 0x26 : 0x27, 0x00, startPage & 7, interval & 7, endPage & 7, startCol & 0x7F, endCol & 0x7F);
    }

    /**
     * Set up a continuous vertical + horizontal scroll (start it with `scrollStart`).
     * @param {boolean} right - True to scroll right.
     * @param {number} startPage - 0..7.
     * @param {number} endPage - startPage..7.
     * @param {number} interval - Table index 0..7 (see `setScrollHorizontal`).
     * @param {number} rows - Vertical rows per step, 0..63 (0 = pure horizontal).
     * @param {number} [columns=1] - 1 to also scroll one column per step, 0 for none.
     * @param {number} [startCol=0] - First scrolled column, 0..127.
     * @param {number} [endCol=127] - Last scrolled column, startCol..127.
     * @returns {Promise<void>}
     */
    async setScrollVertical(right, startPage, endPage, interval, rows, columns = 1, startCol = 0, endCol = 127) {
        await this._ready;
        await this._command(right ? 0x29 : 0x2A, columns ? 1 : 0, startPage & 7, interval & 7, endPage & 7,
            rows & 0x3F, startCol & 0x7F, endCol & 0x7F);
    }

    /**
     * Select the internal or the external IREF (send with the display off).
     * @param {boolean} enabled - True for the internal IREF, false for the external IREF resistor.
     * @param {number} [microamps=19] - Internal IREF value 19 (ISEG max 150 uA) or 30 (240 uA).
     * @returns {Promise<void>}
     */
    async setInternalIref(enabled, microamps = 19) {
        await this._ready;
        await this._command(0xAD, (enabled ? 0x10 : 0x00) | (microamps === 30 ? 0x20 : 0x00));
    }

    /**
     * Scroll the RAM content of a window by exactly one column; the host then writes the new column at the window
     * edge. Waits 20 ms (two frame periods) so consecutive calls are safe.
     * @param {boolean} right - True to scroll right.
     * @param {number} startPage - First page of the window, 0..7.
     * @param {number} endPage - Last page of the window, startPage..7.
     * @param {number} startCol - First column of the window, 0..127.
     * @param {number} endCol - Last column of the window, > startCol.
     * @returns {Promise<void>}
     */
    async scrollContent(right, startPage, endPage, startCol, endCol) {
        await this._ready;
        await this._command(right ? 0x2C : 0x2D, 0x00, startPage & 7, 0x01, endPage & 7, startCol & 0x7F, endCol & 0x7F);
        await sleepMs(20);
    }

    /**
     * Select fade out / blinking of the whole display.
     * @param {string} mode - 'off' (restores the RAM output), 'fade' or 'blink'.
     * @param {number} [interval=0] - 0..15, one fade step takes 8 * (interval + 1) frames.
     * @returns {Promise<void>}
     * @throws {RangeError} If mode is not one of the three names.
     */
    async setFade(mode, interval = 0) {
        if (!(mode in FADE_CODES)) throw new RangeError('mode must be off, fade or blink');
        await this._ready;
        await this._command(0x23, FADE_CODES[mode] | (interval & 0x0F));
    }

    /**
     * Zoom in: rows 0..31 are shown on two display rows each (fills the 64-row panel).
     * @param {boolean} on - True to zoom in, false for the normal display.
     * @returns {Promise<void>}
     * @throws {Error} If the sequential COM configuration is active (zoom needs the alternative one).
     */
    async setZoom(on) {
        if (on && !this._comAlternative) throw new Error('zoom needs the alternative COM configuration; call setComConfig(true)');
        await this._ready;
        await this._command(0xD6, on ? 1 : 0);
    }
}

/**
 * SSD1315 over 4-wire SPI — minimal interface (see `SSD1315Minimal`).
 * SPI mode 0, up to 10 MHz (4 MHz recommended); every command byte is sent with D/C low.
 *
 * @param {object} connection - DisplayConnection.
 * @param {number} [width=128] - Visible columns, 1..128.
 * @param {number} [height=64] - Rows, a multiple of 8, 16..64.
 * @param {boolean} [externalVcc=false] - True when the board supplies VCC (charge pump off).
 * @param {?number} [internalIref=null] - null (external IREF), 0 (internal 19 uA) or 1 (internal 30 uA).
 */
class SSD1315SpiMinimal extends SSD1315Minimal {
    constructor(connection, width = 128, height = 64, externalVcc = false, internalIref = null) {
        super(null, width, height, externalVcc, internalIref, new SpiOledBus(connection));
    }
}

/**
 * SSD1315 over 4-wire SPI — full interface (see `SSD1315Full`).
 *
 * @param {object} connection - DisplayConnection.
 * @param {number} [width=128] - Visible columns, 1..128.
 * @param {number} [height=64] - Rows, a multiple of 8, 16..64.
 * @param {boolean} [externalVcc=false] - True when the board supplies VCC (charge pump off).
 * @param {?number} [internalIref=null] - null (external IREF), 0 (internal 19 uA) or 1 (internal 30 uA).
 */
class SSD1315SpiFull extends SSD1315Full {
    constructor(connection, width = 128, height = 64, externalVcc = false, internalIref = null) {
        super(null, width, height, externalVcc, internalIref, new SpiOledBus(connection));
    }
}

module.exports = { SSD1315Minimal, SSD1315Full, SSD1315SpiMinimal, SSD1315SpiFull };
