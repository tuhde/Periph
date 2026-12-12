'use strict';

/**
 * Largest single spidev message: just under the kernel's default 4096-byte limit and a multiple
 * of 6, so a split never cuts a 2-byte or 3-byte pixel.
 */
const MAX_TRANSFER = 4092;

/** Scratch buffer used for pixel conversion and fill (a multiple of 2 and 3). */
const SCRATCH_SIZE = 480;

const sleepMs = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

/** Busy-wait for sub-millisecond pulses (setTimeout cannot do microseconds). */
function delayUs(us) {
    const end = process.hrtime.bigint() + BigInt(Math.ceil(us)) * 1000n;
    while (process.hrtime.bigint() < end) { /* spin */ }
}

/**
 * How the controller's data pin is wired to the host.
 *
 * - SIMPLEX:         MOSI -> DIN, write only; readData() is not available.
 * - HALF_DUPLEX_HW:  DIN/DOUT shared with MOSI, read through the SPI peripheral's
 *                    hardware 3-wire mode. Not available through spi-device.
 * - HALF_DUPLEX_PIN: MOSI -- resistor -- MISO joined at DIN/DOUT, read through a
 *                    full-duplex (hardware or software) SPI master.
 */
const WireMode = Object.freeze({ SIMPLEX: 0, HALF_DUPLEX_HW: 1, HALF_DUPLEX_PIN: 2 });

/**
 * Wire format of the pixels sent by sendPixels() / sendFill(); it must match COLMOD.
 *
 * - RGB565: 2 bytes per pixel, big-endian.
 * - RGB666: 3 bytes per pixel, R, G, B with the 6 bits in the upper bits of each byte.
 */
const PixelFormat = Object.freeze({ RGB565: 0, RGB666: 1 });

function bytesPerPixel(format) {
    if (format === PixelFormat.RGB565) return 2;
    if (format === PixelFormat.RGB666) return 3;
    throw new Error(`unknown pixel format ${format}`);
}

/** Store the wire bytes of RGB565 value v at buf[i]. */
function putPixel(buf, i, v, format) {
    if (format === PixelFormat.RGB565) {
        buf[i] = (v >> 8) & 0xFF;
        buf[i + 1] = v & 0xFF;
    } else {
        buf[i] = ((v >> 8) & 0xF8) | ((v >> 13) & 0x04);
        buf[i + 1] = (v >> 3) & 0xFC;
        buf[i + 2] = ((v << 3) & 0xF8) | ((v >> 2) & 0x04);
    }
}

/** Return data as a Buffer, sharing memory with a Buffer or Uint8Array. */
function toBuffer(data) {
    if (Buffer.isBuffer(data)) return data;
    if (data instanceof Uint8Array) return Buffer.from(data.buffer, data.byteOffset, data.byteLength);
    return Buffer.from(data);
}

/**
 * Yield the wire bytes of a pixel buffer in pieces of at most scratch.length bytes (big-endian
 * RGB565 input sent as RGB565 is yielded as it is). Used by the connection and the mock.
 * @param {Buffer|Uint8Array|number[]|Uint16Array} data - Big-endian RGB565 bytes, or 16-bit values.
 * @param {number} format - A PixelFormat value.
 * @param {Buffer} scratch - Conversion buffer; yielded pieces are views of it.
 * @yields {Buffer}
 * @throws {Error} Unknown format or an odd number of bytes.
 */
function* pixelChunks(data, format, scratch) {
    const bpp = bytesPerPixel(format);
    const words = data instanceof Uint16Array;
    const src = words ? data : toBuffer(data);
    if (!words) {
        if (src.length % 2 !== 0) throw new Error('pixel data must have an even length');
        if (format === PixelFormat.RGB565) {
            if (src.length > 0) yield src;
            return;
        }
    }
    const count = words ? src.length : src.length / 2;
    const perChunk = Math.floor(scratch.length / bpp);
    for (let start = 0; start < count; start += perChunk) {
        const n = Math.min(perChunk, count - start);
        for (let i = 0; i < n; i++) {
            const k = start + i;
            const v = words ? src[k] : (src[2 * k] << 8) | src[2 * k + 1];
            putPixel(scratch, i * bpp, v, format);
        }
        yield scratch.subarray(0, n * bpp);
    }
}

/**
 * Yield the wire bytes of `count` pixels of one colour, reusing one buffer.
 * @param {number} color - RGB565 value.
 * @param {number} count - Number of pixels.
 * @param {number} format - A PixelFormat value.
 * @param {Buffer} scratch - Buffer filled once; yielded pieces are views of it.
 * @yields {Buffer}
 * @throws {Error} Unknown format.
 */
function* fillChunks(color, count, format, scratch) {
    const bpp = bytesPerPixel(format);
    if (count <= 0) return;
    const n = Math.min(Math.floor(scratch.length / bpp), count);
    for (let i = 0; i < n; i++) putPixel(scratch, i * bpp, color, format);
    let left = count;
    for (; left >= n; left -= n) yield scratch.subarray(0, n * bpp);
    if (left > 0) yield scratch.subarray(0, left * bpp);
}

/**
 * Display connection (SPI + D/C#, RES#, BUSY) for Node.js.
 *
 * Bundles an SPI link to a display controller (OLED: SH1106; e-paper: SSD1683,
 * UC8276C; ...) with its side-band lines: D/C# (command/data), RES# (hardware
 * reset) and BUSY. RES# and BUSY are optional: an OLED has no BUSY line and may
 * tie RES# high. Chip drivers call sendCommand(), sendData(), readData(),
 * reset() and waitBusy() and never touch D/C, RES, BUSY or CS themselves. See
 * specs/transport_display.md.
 *
 * The BUSY polarity differs between controllers, so it is chip-level
 * knowledge: waitBusy() takes it as an argument and busyLevel() returns the raw
 * level.
 *
 * By default every sendCommand()/sendData()/readData() byte group is its own SPI
 * transfer; a command and its parameters are separate CS windows and readData()
 * uses one window per byte. sendCommand(cmd, data, true) keeps CS# low over the
 * command and its parameters where this class drives CS# itself (software SPI);
 * with kernel-owned CS (hardware SPI) the request is ignored. Hardware writes use
 * the asynchronous spi-device transfer(), split into messages of at most 4092
 * bytes, so a full frame does not block the event loop.
 *
 * Pixel streaming (colour TFTs): beginWrite(cmd) sends the memory-write command,
 * then sendData() / sendPixels() / sendFill() append to the block until
 * endWrite(). All three also work outside a write window. Do not start a call
 * before the previous one on the same connection has resolved.
 *
 * Two ways to reach the controller; give exactly one of:
 * - Hardware SPI: `busNumber` + `deviceNumber` open spi-device (kernel-owned CS),
 *   or `device`, an already-opened spi-device object (used by tests).
 * - Software SPI: `spi`, a SoftSPI-like object (write(buf), read(n)), plus `cs`,
 *   an OutputPin driven here for each transfer.
 */
class DisplayConnection {
    /**
     * @param {object} options
     * @param {import('./output_pin').OutputPin} options.dc - D/C# pin (false = command, true = data).
     * @param {import('./output_pin').OutputPin|null} [options.res=null] - RES# pin, or null if not wired.
     * @param {import('./input_pin').InputPin|null} [options.busy=null] - BUSY pin read with isHigh(), or null.
     * @param {number} [options.wireMode=WireMode.SIMPLEX] - A WireMode value.
     * @param {number} [options.busNumber] - Hardware mode: SPI bus number.
     * @param {number} [options.deviceNumber] - Hardware mode: chip-select line on the bus.
     * @param {number} [options.maxSpeedHz=4000000] - Hardware mode: SPI clock in Hz.
     * @param {object} [options.device] - Hardware mode: an already-opened spi-device object.
     * @param {object} [options.spi] - Software mode: SoftSPI-like object.
     * @param {import('./output_pin').OutputPin} [options.cs] - Software mode: CS# pin (active low).
     * @param {number} [options.resetPulseUs=200] - RES# low time in microseconds.
     * @param {number} [options.resetSettleMs=10] - Wait after RES# is released in milliseconds.
     * @param {import('./output_pin').OutputPin|null} [options.enPin=null] - Optional EN-pin OutputPin.
     * @param {boolean} [options.enActiveHigh=true] - True if the EN pin is active-high.
     * @param {import('./output_pin').OutputPin|null} [options.bl=null] - Optional backlight pin
     *   (active high), driven low until setBacklight(true).
     */
    constructor(options = {}) {
        const hardware = options.busNumber !== undefined || options.device !== undefined;
        const software = options.spi !== undefined;
        if (hardware === software) {
            throw new Error('specify exactly one of {busNumber, deviceNumber} / {device} or {spi, cs}');
        }
        if (!options.dc) throw new Error('dc pin is required');
        const wireMode = options.wireMode ?? WireMode.SIMPLEX;
        if (![WireMode.SIMPLEX, WireMode.HALF_DUPLEX_HW, WireMode.HALF_DUPLEX_PIN].includes(wireMode)) {
            throw new Error(`unknown wireMode ${wireMode}`);
        }
        if (wireMode === WireMode.HALF_DUPLEX_HW) {
            throw new Error('HALF_DUPLEX_HW is not available through spi-device; use HALF_DUPLEX_PIN');
        }
        if (software) {
            if (!options.cs) throw new Error('software SPI needs a cs OutputPin');
            if (wireMode === WireMode.HALF_DUPLEX_PIN && typeof options.spi.read !== 'function') {
                throw new Error('HALF_DUPLEX_PIN needs a software SPI with read() and a MISO pin');
            }
        }

        this._dc = options.dc;
        this._res = options.res ?? null;
        this._busy = options.busy ?? null;
        this._cs = software ? options.cs : null;
        this._soft = software ? options.spi : null;
        this.wireMode = wireMode;
        this._resetPulseUs = options.resetPulseUs ?? 200;
        this._resetSettleMs = options.resetSettleMs ?? 10;
        this.enPin = options.enPin ?? null;
        this.enActiveHigh = options.enActiveHigh ?? true;
        this._enabled = true;
        this._held = false;
        this._claimedCs = false;
        this._writing = false;
        this._scratch = null;
        this._bl = options.bl ?? null;

        if (hardware) {
            if (options.device !== undefined) {
                this._device = options.device;
            } else {
                const spi = require('spi-device');
                this._device = spi.openSync(options.busNumber, options.deviceNumber, {
                    mode: spi.MODE0,
                    maxSpeedHz: options.maxSpeedHz ?? 4_000_000,
                });
            }
        } else {
            this._device = null;
        }
        this._ready = this._init();
    }

    /** Set the idle levels of the side-band lines (D/C# low, RES# high, CS# high). */
    async _init() {
        await this._dc.set(false);
        if (this._res) await this._res.set(true);
        if (this._cs) await this._cs.set(true);
        if (this._bl) await this._bl.set(false);
    }

    /** Resolves once the constructor has driven the idle levels. @returns {Promise<void>} */
    ready() { return this._ready; }

    /** Resume operation; drives the hardware EN pin to its active level if wired. @returns {Promise<void>} */
    async enable() {
        this._enabled = true;
        if (this.enPin) await this.enPin.set(this.enActiveHigh);
    }

    /** Gate all bus operations; drives the hardware EN pin inactive if wired. @returns {Promise<void>} */
    async disable() {
        this._enabled = false;
        if (this.enPin) await this.enPin.set(!this.enActiveHigh);
    }

    /** @returns {boolean} The current software-gate state. */
    isEnabled() { return this._enabled; }

    /**
     * Hardware reset: RES# low for resetPulseUs, then high and wait resetSettleMs.
     *
     * Does not wait for BUSY; chip drivers call waitBusy() afterwards with their
     * polarity. No-op if disabled or no RES# pin was given.
     * @returns {Promise<void>}
     */
    async reset() {
        if (!this._enabled || !this._res) return;
        await this._res.set(false);
        delayUs(this._resetPulseUs);
        await this._res.set(true);
        await sleepMs(this._resetSettleMs);
    }

    /**
     * Wait @p ms milliseconds (for chips without a BUSY pin, e.g. a power-up wait).
     * @param {number} ms - Time in milliseconds.
     * @returns {Promise<void>}
     */
    async delayMs(ms) { await sleepMs(ms); }

    /**
     * Wait at least `us` microseconds (for chips that need a gap between bytes, e.g. the ST7036's 30 us).
     * Sub-millisecond waits spin on process.hrtime for under 1 ms and use a timer beyond; where the
     * host cannot be that precise the wait is longer, which is harmless.
     * @param {number} us - Time in microseconds.
     * @returns {Promise<void>}
     */
    async delayUs(us) {
        if (us >= 1000) { await sleepMs(Math.ceil(us / 1000)); return; }
        const end = process.hrtime.bigint() + BigInt(Math.ceil(us)) * 1000n;
        while (process.hrtime.bigint() < end) { /* busy wait */ }
    }

    /** @returns {boolean} Raw level of the BUSY line; false when no BUSY pin was given. */
    busyLevel() {
        return this._busy !== null && this._busy.isHigh();
    }

    /**
     * Poll BUSY (every millisecond) until it is no longer active.
     * @param {boolean} busyActiveHigh - true if the controller drives BUSY high while busy
     *   (SSD1683), false if it drives it low (UC8276C BUSY_N).
     * @param {number|null} [timeoutMs=null] - Give up after this many milliseconds; null waits forever.
     * @returns {Promise<boolean>} true when the controller became ready (or has no BUSY pin),
     *   false on timeout.
     */
    async waitBusy(busyActiveHigh, timeoutMs = null) {
        if (this._busy === null) return true;
        const start = Date.now();
        while (this._busy.isHigh() === !!busyActiveHigh) {
            if (timeoutMs !== null && Date.now() - start >= timeoutMs) return false;
            await sleepMs(1);
        }
        return true;
    }

    async _spiWrite(buf) {
        if (this._soft) {
            if (!this._held) await this._cs.set(false);
            this._soft.write(buf);
            if (!this._held) await this._cs.set(true);
        } else {
            for (let i = 0; i < buf.length; i += MAX_TRANSFER) {
                const chunk = buf.subarray(i, i + MAX_TRANSFER);
                await new Promise((resolve, reject) => {
                    this._device.transfer([{ sendBuffer: chunk, byteLength: chunk.length }],
                        (err) => (err ? reject(err) : resolve()));
                });
            }
        }
    }

    /** Keep CS# low (software SPI only) over the following writes until _unclaim(). */
    async _claim() {
        if (this._cs && !this._held) {
            this._held = true;
            this._claimedCs = true;
            await this._cs.set(false);
        }
    }

    async _unclaim() {
        if (this._claimedCs) {
            this._claimedCs = false;
            this._held = false;
            await this._cs.set(true);
        }
    }

    async _spiRead(n) {
        if (this._soft) {
            await this._cs.set(false);
            const out = this._soft.read(n);
            await this._cs.set(true);
            return out;
        }
        const receiveBuffer = Buffer.alloc(n);
        this._device.transferSync([{ receiveBuffer, byteLength: n }]);
        return receiveBuffer;
    }

    /**
     * Send a command byte (D/C# low), then optional parameter bytes (D/C# high).
     *
     * The command byte and the parameters are separate SPI transfers (separate
     * CS windows) unless holdCs is set. No-op if disabled.
     * @param {number} cmd - Command byte.
     * @param {Buffer|Uint8Array|number[]} [data=[]] - Parameter bytes.
     * @param {boolean} [holdCs=false] - Keep CS# low over command and parameters
     *   (software SPI only; ignored when the kernel drives CS#).
     * @returns {Promise<void>}
     */
    async sendCommand(cmd, data = [], holdCs = false) {
        if (!this._enabled) return;
        const payload = Buffer.isBuffer(data) ? data : Buffer.from(data);
        const hold = holdCs && this._cs !== null && !this._held;
        if (hold) {
            await this._cs.set(false);
            this._held = true;
        }
        try {
            await this._dc.set(false);
            await this._spiWrite(Buffer.from([cmd]));
            if (payload.length > 0) {
                await this._dc.set(true);
                await this._spiWrite(payload);
            }
        } finally {
            if (hold) {
                this._held = false;
                await this._cs.set(true);
            }
        }
    }

    /**
     * Send data bytes (D/C# high) in one CS window (hardware SPI: one per 4092 bytes),
     * without copying a Buffer or Uint8Array. Inside a beginWrite() window the bytes are
     * appended to the block. No-op if disabled.
     * @param {Buffer|Uint8Array|number[]} data - Bytes to send, e.g. a pixel plane.
     * @returns {Promise<void>}
     */
    async sendData(data) {
        if (!this._enabled) return;
        const payload = toBuffer(data);
        if (payload.length === 0) return;
        await this._dc.set(true);
        await this._spiWrite(payload);
    }

    /**
     * Open a write window: assert CS# (software SPI), send `cmd`, leave D/C# high.
     *
     * Until endWrite() only sendData(), sendPixels() and sendFill() may be called;
     * they append to one block. No-op if disabled.
     * @param {number} cmd - Memory-write command byte (e.g. RAMWR 0x2C), chosen by the chip driver.
     * @returns {Promise<void>}
     * @throws {Error} If a write window is already open.
     */
    async beginWrite(cmd) {
        if (this._writing) throw new Error('beginWrite() does not nest');
        if (!this._enabled) return;
        this._writing = true;
        try {
            await this._claim();
            await this._dc.set(false);
            await this._spiWrite(Buffer.from([cmd]));
            await this._dc.set(true);
        } catch (err) {
            await this.endWrite();
            throw err;
        }
    }

    /**
     * Close the write window and release CS#. No-op without a matching beginWrite();
     * releases even while disabled.
     * @returns {Promise<void>}
     */
    async endWrite() {
        if (!this._writing) return;
        this._writing = false;
        await this._unclaim();
    }

    /**
     * Send RGB565 pixels in the wire format `format`, converting as needed. No-op if disabled.
     * @param {Buffer|Uint8Array|number[]|Uint16Array} data - Big-endian RGB565 bytes (passed
     *   through unchanged as RGB565), or a Uint16Array of RGB565 values.
     * @param {number} [format=PixelFormat.RGB565] - A PixelFormat value.
     * @returns {Promise<void>}
     * @throws {Error} Unknown format or an odd number of bytes.
     */
    async sendPixels(data, format = PixelFormat.RGB565) {
        if (!this._enabled) return;
        await this._stream(pixelChunks(data, format, this._scratchBuffer()));
    }

    /**
     * Send one colour `count` times without a count-sized buffer. No-op if disabled.
     * @param {number} color - RGB565 value.
     * @param {number} count - Number of pixels.
     * @param {number} [format=PixelFormat.RGB565] - A PixelFormat value.
     * @returns {Promise<void>}
     * @throws {Error} Unknown format.
     */
    async sendFill(color, count, format = PixelFormat.RGB565) {
        if (!this._enabled) return;
        await this._stream(fillChunks(color, count, format, this._scratchBuffer()));
    }

    _scratchBuffer() {
        if (this._scratch === null) this._scratch = Buffer.alloc(SCRATCH_SIZE);
        return this._scratch;
    }

    /** Send the pieces of one pixel block, framed as one call outside a write window. */
    async _stream(chunks) {
        let step = chunks.next();   // validates the arguments before anything is claimed
        if (step.done) return;
        const own = !this._writing;
        try {
            if (own) await this._claim();
            await this._dc.set(true);
            for (; !step.done; step = chunks.next()) await this._spiWrite(step.value);
        } finally {
            if (own) await this._unclaim();
        }
    }

    /**
     * Drive the backlight pin (active high). No-op without a `bl` pin or if disabled.
     * @param {boolean} on - true to switch the backlight on.
     * @returns {Promise<void>}
     */
    async setBacklight(on) {
        if (!this._enabled || !this._bl) return;
        await this._bl.set(!!on);
    }

    /**
     * Read length bytes the controller drives after a read command (D/C# high).
     *
     * One CS window per byte. A disabled connection returns zeros.
     * @param {number} length - Number of bytes to read.
     * @returns {Promise<Buffer>} The bytes read.
     * @throws {Error} In SIMPLEX wire mode.
     */
    async readData(length) {
        if (this.wireMode === WireMode.SIMPLEX) {
            throw new Error('readData() is not available in SIMPLEX wire mode');
        }
        if (!this._enabled) return Buffer.alloc(length);
        await this._dc.set(true);
        const out = Buffer.alloc(length);
        for (let i = 0; i < length; i++) {
            out[i] = (await this._spiRead(1))[0];
        }
        return out;
    }

    /** Close the SPI device if this connection opened one. */
    close() {
        if (this._device && typeof this._device.closeSync === 'function') this._device.closeSync();
    }
}

module.exports = { DisplayConnection, WireMode, PixelFormat, pixelChunks, fillChunks, SCRATCH_SIZE };
