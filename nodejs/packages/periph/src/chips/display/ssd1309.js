'use strict';

const { SSD1306Minimal, SSD1306Full, PROFILE: BASE_PROFILE, sleepMs } = require('./ssd1306');
const { SpiOledBus } = require('./mono_oled');

/** Initialization profile: no charge pump (0x8D is never sent), oscillator 0x70 and VCOMH 0x34 (the chip's reset values). */
const PROFILE = Object.freeze({ ...BASE_PROFILE, pumpOn: null, pumpOff: null, clock: 0x70, vcomh: 0x34 });

function checkExternalVcc(externalVcc) {
    if (!externalVcc) throw new RangeError('the SSD1309 has no charge pump: externalVcc must be true');
}

/**
 * SSD1309 128 x 64 OLED controller-driver — minimal interface (I²C).
 *
 * A thin subclass of `SSD1306Minimal`: the chip is command-compatible with the SSD1306, so framebuffer, drawing
 * and transport are inherited. The SSD1309 has no charge pump: the panel supply VCC (7..16 V) comes from the
 * board, the `0x8D` command is never sent and `externalVcc` must stay true. The initialization writes the
 * SSD1309 reset values (oscillator `0x70`, VCOMH `0x34`).
 *
 * @param {object} connection - I2CConnection at 0x3C or 0x3D.
 * @param {number} [width=128] - Visible columns, 1..128.
 * @param {number} [height=64] - Rows, a multiple of 8, 16..64.
 * @param {boolean} [externalVcc=true] - Must be true (the chip has no charge pump).
 * @param {object} [bus] - Internal: transport override used by the SPI classes.
 */
class SSD1309Minimal extends SSD1306Minimal {
    constructor(connection, width = 128, height = 64, externalVcc = true, bus = null) {
        checkExternalVcc(externalVcc);
        super(connection, width, height, externalVcc, bus, PROFILE);
    }
}

/**
 * SSD1309 OLED controller-driver — full interface (I²C).
 *
 * Extends `SSD1306Full` (inherited unchanged: drawing, contrast, display control, flip, start line, offset,
 * multiplex, clock, pre-charge, COM configuration, addressing mode, scroll area, scroll start / stop, raw
 * commands) and overrides what differs on the SSD1309: VCOMH mask, no charge pump and the two column-windowed
 * scroll setups with their own interval table. New: content scroll, GPIO and command lock.
 *
 * @param {object} connection - I2CConnection at 0x3C or 0x3D.
 * @param {number} [width=128] - Visible columns, 1..128.
 * @param {number} [height=64] - Rows, a multiple of 8, 16..64.
 * @param {boolean} [externalVcc=true] - Must be true (the chip has no charge pump).
 * @param {object} [bus] - Internal: transport override used by the SPI classes.
 */
class SSD1309Full extends SSD1306Full {
    constructor(connection, width = 128, height = 64, externalVcc = true, bus = null) {
        checkExternalVcc(externalVcc);
        super(connection, width, height, externalVcc, bus, PROFILE);
    }

    /** Set the VCOMH deselect level (only bits 5:2 used; 0x34 reset). @param {number} value - 0x00..0x3C. @returns {Promise<void>} */
    async setVcomh(value) {
        await this._ready;
        await this._command(0xDB, value & 0x3C);
    }

    /**
     * The SSD1309 has no charge pump: resolves without sending anything for `false`, rejects for `true`.
     * @param {boolean} enabled - Must be false.
     * @returns {Promise<void>}
     * @throws {Error} If enabled is true.
     */
    async setChargePump(enabled) {
        if (enabled) throw new Error('the SSD1309 has no charge pump');
    }

    /**
     * Set up a continuous horizontal scroll, one column per step (start it with `scrollStart`). Do not call while scrolling.
     * @param {boolean} right - True to scroll right.
     * @param {number} startPage - 0..7.
     * @param {number} endPage - startPage..7.
     * @param {number} interval - Table index 0..7 = 5, 64, 128, 256, 2, 3, 4, 1 frames per step.
     * @param {number} [startCol=0] - First scrolled column, 0..127.
     * @param {number} [endCol=127] - Last scrolled column, startCol..127.
     * @returns {Promise<void>}
     */
    async setScrollHorizontal(right, startPage, endPage, interval, startCol = 0, endCol = 127) {
        await this._ready;
        await this._command(right ? 0x26 : 0x27, 0x00, startPage & 7, interval & 7, endPage & 7, 0x00, startCol & 0x7F, endCol & 0x7F);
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
        await this._command(right ? 0x2C : 0x2D, 0x00, startPage & 7, 0x01, endPage & 7, 0x00, startCol & 0x7F, endCol & 0x7F);
        await sleepMs(20);
    }

    /** Configure the GPIO pin: 0 HiZ / input off, 1 HiZ / input on, 2 output low (reset), 3 output high. @param {number} mode - 0..3. @returns {Promise<void>} */
    async setGpio(mode) {
        await this._ready;
        await this._command(0xDC, mode & 3);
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
 * SSD1309 over 4-wire SPI — minimal interface (see `SSD1309Minimal`).
 * SPI mode 0, up to 10 MHz (4 MHz recommended); every command byte is sent with D/C low.
 *
 * @param {object} connection - DisplayConnection.
 * @param {number} [width=128] - Visible columns, 1..128.
 * @param {number} [height=64] - Rows, a multiple of 8, 16..64.
 * @param {boolean} [externalVcc=true] - Must be true (the chip has no charge pump).
 */
class SSD1309SpiMinimal extends SSD1309Minimal {
    constructor(connection, width = 128, height = 64, externalVcc = true) {
        super(null, width, height, externalVcc, new SpiOledBus(connection));
    }
}

/**
 * SSD1309 over 4-wire SPI — full interface (see `SSD1309Full`).
 *
 * @param {object} connection - DisplayConnection.
 * @param {number} [width=128] - Visible columns, 1..128.
 * @param {number} [height=64] - Rows, a multiple of 8, 16..64.
 * @param {boolean} [externalVcc=true] - Must be true (the chip has no charge pump).
 */
class SSD1309SpiFull extends SSD1309Full {
    constructor(connection, width = 128, height = 64, externalVcc = true) {
        super(null, width, height, externalVcc, new SpiOledBus(connection));
    }
}

module.exports = { SSD1309Minimal, SSD1309Full, SSD1309SpiMinimal, SSD1309SpiFull };
