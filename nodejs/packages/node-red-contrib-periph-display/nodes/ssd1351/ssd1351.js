'use strict';

module.exports = function(RED) {
    const { Default }           = require('opengpio');
    const { DisplayConnection } = require('periph/src/connection/display');
    const { GpioOutputPin }     = require('periph/src/connection/output_pin');
    const S = require('periph/src/chips/display/ssd1351');

    const COLORS = {
        black: S.BLACK, white: S.WHITE, red: S.RED, green: S.GREEN, blue: S.BLUE,
        yellow: S.YELLOW, cyan: S.CYAN, magenta: S.MAGENTA,
    };
    

    // A colour is a name, "#rrggbb", an RGB565 number, or [r, g, b] with 0..255 components.
    function color(c, fallback = S.WHITE) {
        if (c === undefined || c === null) return fallback;
        if (typeof c === 'number') return c;
        if (Array.isArray(c)) return S.rgb(c[0], c[1], c[2]);
        const hex = /^#([0-9a-f]{2})([0-9a-f]{2})([0-9a-f]{2})$/i.exec(String(c));
        if (hex) return S.rgb(parseInt(hex[1], 16), parseInt(hex[2], 16), parseInt(hex[3], 16));
        const v = COLORS[String(c).toLowerCase()];
        if (v === undefined) throw new Error(`unknown colour "${c}" (name, "#rrggbb", RGB565 number or [r, g, b])`);
        return v;
    }

    function SSD1351DeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        node.autoShow = !!config.autoShow;
        const width = parseInt(config.width || 128, 10);
        const height = parseInt(config.height || 128, 10);
        const remap = parseInt(config.remap === undefined || config.remap === '' ? 0x44 : config.remap, 10);

        try {
            const chip = parseInt(config.gpioChip || 0, 10);
            const dc = new GpioOutputPin(Default.output({ chip, line: parseInt(config.dcPin, 10) }));
            const res = new GpioOutputPin(Default.output({ chip, line: parseInt(config.resPin, 10) }));
            node.connection = new DisplayConnection({
                busNumber: parseInt(config.spiBus || 0, 10),
                deviceNumber: parseInt(config.spiDevice || 0, 10),
                dc, res,
            });
            node.driver = new S.SSD1351Full(node.connection, width, height, remap);
            node.driver.ready().catch((e) => node.error('SSD1351 init failed: ' + e.message));
        } catch (e) {
            node.error('SSD1351 init failed: ' + e.message);
        }

        node.on('close', function() {
            if (node.connection) node.connection.close();
        });
    }
    RED.nodes.registerType('ssd1351-device', SSD1351DeviceNode);

    function SSD1351ReadNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        const deviceNode = RED.nodes.getNode(config.device) || {};

        // Messages are handled one at a time: two overlapping command streams would corrupt each other.
        let queue = Promise.resolve();
        node.on('input', function(msg, send, done) {
            queue = queue.then(() => handle(msg, send, done));
        });

        async function handle(msg, send, done) {
            if (!deviceNode.driver) { done(); return; }
            const d = deviceNode.driver;
            const p = msg.payload || {};
            try {
                if (p.clear !== undefined) d.clear(color(p.clear, S.BLACK));
                if (p.pixel) d.setPixel(p.pixel.x, p.pixel.y, color(p.pixel.color));
                if (p.line) {
                    const l = p.line;
                    d.drawLine(l.x0, l.y0, l.x1, l.y1, color(l.color));
                }
                if (p.rect) {
                    const r = p.rect;
                    d.drawRect(r.x, r.y, r.w, r.h, color(r.color), !!r.fill);
                }
                if (p.bitmap) {
                    const b = p.bitmap;
                    const bytes = Buffer.alloc(b.data.length * 2);
                    b.data.forEach((v, i) => { bytes[2 * i] = (v >> 8) & 0xFF; bytes[2 * i + 1] = v & 0xFF; });
                    d.blit(b.x, b.y, bytes, b.w, b.h);
                }
                if (p.show || (deviceNode.autoShow && (p.clear !== undefined || p.pixel || p.line || p.rect || p.bitmap))) {
                    await d.show();
                    msg.payload = { updated: true };
                    send(msg);
                }
                if (p.contrast) await d.setContrast(p.contrast[0], p.contrast[1], p.contrast[2]);
                if (p.master !== undefined) await d.setMasterContrast(p.master);
                if (p.scroll === false) await d.scrollStop();
                else if (p.scroll) {
                    const sc = p.scroll;
                    await d.scrollHorizontal(sc.direction !== 'left', sc.columns || 1, sc.startRow || 0, sc.rows ?? d.height, sc.interval || 1);
                    await d.scrollStart();
                }
                if (p.on !== undefined) await (p.on ? d.wake() : d.sleep());
                done();
            } catch (e) {
                node.status({ fill: 'red', shape: 'ring', text: e.message });
                done(e);
            }
        }
    }
    RED.nodes.registerType('ssd1351', SSD1351ReadNode);
};
