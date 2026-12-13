'use strict';

module.exports = function(RED) {
    const { Default }           = require('opengpio');
    const { DisplayConnection } = require('periph/src/connection/display');
    const { GpioOutputPin }     = require('periph/src/connection/output_pin');
    const S = require('periph/src/chips/display/st7789');

    // Panel presets: [width, height]; the driver centres the panel in the controller RAM.
    const PANELS = {
        '240x320': [240, 320], '240x240': [240, 240], '240x280': [240, 280],
        '135x240': [135, 240], '170x320': [170, 320], '172x320': [172, 320],
    };

    // A colour is [r, g, b], "#rrggbb" or an RGB565 integer.
    function color(c, fallback = S.WHITE) {
        if (c === undefined || c === null) return fallback;
        if (typeof c === 'number') return c;
        if (Array.isArray(c)) return S.color565(c[0], c[1], c[2]);
        const hex = /^#([0-9a-f]{2})([0-9a-f]{2})([0-9a-f]{2})$/i.exec(String(c));
        if (hex) return S.color565(parseInt(hex[1], 16), parseInt(hex[2], 16), parseInt(hex[3], 16));
        throw new Error(`unknown colour "${c}" ("#rrggbb", RGB565 integer or [r, g, b])`);
    }

    const blank = (v) => v === undefined || v === null || v === '';

    function ST7789DeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;

        try {
            const chip = parseInt(config.gpioChip || 0, 10);
            const pin = (line) => blank(line) ? null : new GpioOutputPin(Default.output({ chip, line: parseInt(line, 10) }));
            node.connection = new DisplayConnection({
                busNumber: parseInt(config.spiBus || 0, 10),
                deviceNumber: parseInt(config.spiDevice || 0, 10),
                maxSpeedHz: parseInt(config.clock || 32000000, 10),
                dc: pin(config.dcPin),
                res: pin(config.resPin),
                bl: pin(config.blPin),
            });
            const preset = PANELS[config.panel || '240x320'];
            const options = {
                width: preset ? preset[0] : parseInt(config.width, 10),
                height: preset ? preset[1] : parseInt(config.height, 10),
                xOffset: preset || blank(config.xOffset) ? null : parseInt(config.xOffset, 10),
                yOffset: preset || blank(config.yOffset) ? null : parseInt(config.yOffset, 10),
                rotation: parseInt(config.rotation || 0, 10),
                invert: config.invert !== false,
                bgr: !!config.bgr,
            };
            node.driver = new S.ST7789Full(node.connection, options);
            node.driver.ready().catch((e) => node.error('ST7789 init failed: ' + e.message));
        } catch (e) {
            node.error('ST7789 init failed: ' + e.message);
        }

        // Messages of all nodes using this device are handled one at a time: two
        // overlapping command streams would corrupt each other.
        node.queue = Promise.resolve();

        node.on('close', function(done) {
            node.queue.then(() => {
                if (node.connection) node.connection.close();
                done();
            });
        });
    }
    RED.nodes.registerType('st7789-device', ST7789DeviceNode);

    function ST7789Node(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        const deviceNode = RED.nodes.getNode(config.device) || {};

        node.on('input', function(msg, send, done) {
            if (!deviceNode.driver) { done(); return; }
            deviceNode.queue = deviceNode.queue.then(() => handle(msg, send, done));
        });

        async function handle(msg, send, done) {
            const d = deviceNode.driver;
            const p = msg.payload || {};
            try {
                if (p.fill !== undefined) await d.fill(color(p.fill, S.BLACK));
                if (p.pixel) await d.drawPixel(p.pixel.x, p.pixel.y, color(p.pixel.color));
                if (p.line) {
                    const l = p.line;
                    await d.drawLine(l.x0, l.y0, l.x1, l.y1, color(l.color));
                }
                if (p.rect) {
                    const r = p.rect;
                    await d.drawRect(r.x, r.y, r.w, r.h, color(r.color), !!r.fill);
                }
                if (p.bitmap) {
                    const b = p.bitmap;
                    await d.blit(b.x, b.y, b.w, b.h, Buffer.from(b.data));
                }
                if (p.on !== undefined) await (p.on ? d.displayOn() : d.displayOff());
                if (p.backlight !== undefined) await d.setBacklight(!!p.backlight);
                if (p.rotation !== undefined) await d.setRotation(p.rotation);
                if (p.invert !== undefined) await d.setInversion(!!p.invert);
                if (p.scroll === false) await d.scrollOff();
                else if (p.scroll) {
                    await d.setScrollArea(p.scroll.top || 0, p.scroll.bottom || 0);
                    await d.scroll(p.scroll.offset || 0);
                }
                node.status({});
                send(msg);
                done();
            } catch (e) {
                node.status({ fill: 'red', shape: 'ring', text: e.message });
                done(e);
            }
        }
    }
    RED.nodes.registerType('st7789', ST7789Node);
};
