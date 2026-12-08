'use strict';

module.exports = function(RED) {
    const { Default }           = require('opengpio');
    const { DisplayConnection } = require('periph/src/connection/display');
    const { GpioOutputPin }     = require('periph/src/connection/output_pin');
    const { PollingInputPin }   = require('periph/src/connection/input_pin');
    const { SSD1680Full, BLACK, WHITE, RED: COLOR_RED, MODE_COLOR, MODE_BW } = require('periph/src/chips/display/ssd1680');

    const COLORS = { black: BLACK, white: WHITE, red: COLOR_RED };
    const MODES = { color: MODE_COLOR, bw: MODE_BW };

    function color(name, fallback = BLACK) {
        if (name === undefined || name === null) return fallback;
        if (typeof name === 'number') return name;
        const c = COLORS[String(name).toLowerCase()];
        if (c === undefined) throw new Error(`unknown colour "${name}" (black, white or red)`);
        return c;
    }

    function mode(name) {
        const m = MODES[String(name).toLowerCase()];
        if (m === undefined) throw new Error(`unknown update mode "${name}" (color or bw)`);
        return m;
    }

    function SSD1680DeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        node.autoShow = !!config.autoShow;
        // messages for one panel run one after the other: a refresh takes seconds
        node.queue = Promise.resolve();

        try {
            const chip = parseInt(config.gpioChip || 0, 10);
            const dc = new GpioOutputPin(Default.output({ chip, line: parseInt(config.dcPin, 10) }));
            const res = new GpioOutputPin(Default.output({ chip, line: parseInt(config.resPin, 10) }));
            const busyIn = Default.input({ chip, line: parseInt(config.busyPin, 10) });
            const busy = new PollingInputPin(() => (busyIn.value ? 1 : 0), 1000);
            node.connection = new DisplayConnection({
                busNumber: parseInt(config.spiBus || 0, 10),
                deviceNumber: parseInt(config.spiDevice || 0, 10),
                dc, res, busy,
                resetPulseUs: 10000,
            });
            node.driver = new SSD1680Full(node.connection, {
                width: parseInt(config.width || 176, 10),
                height: parseInt(config.height || 296, 10),
                busyTimeoutMs: parseInt(config.busyTimeout || 30000, 10),
            });
            node.driver.setUpdateMode(mode(config.updateMode || 'color'));
            node.driver.ready().catch((e) => node.error('SSD1680 init failed: ' + e.message));
        } catch (e) {
            node.error('SSD1680 init failed: ' + e.message);
        }

        node.on('close', function() {
            if (node.connection) node.connection.close();
        });
    }
    RED.nodes.registerType('ssd1680-device', SSD1680DeviceNode);

    function SSD1680Node(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        const deviceNode = RED.nodes.getNode(config.device) || {};

        async function handle(msg, send) {
            const d = deviceNode.driver;
            const p = msg.payload || {};
            if (p.wake) await d.wake();
            if (p.mode !== undefined) d.setUpdateMode(mode(p.mode));
            if (p.flip) await d.setFlip(!!p.flip.horizontal, !!p.flip.vertical);
            if (p.clear !== undefined) d.clear(color(p.clear, WHITE));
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
                d.blit(b.x, b.y, Buffer.from(b.data), b.w, b.h, color(b.color));
            }
            const drew = p.clear !== undefined || p.pixel || p.line || p.rect || p.bitmap;
            if (p.show || (deviceNode.autoShow && drew)) {
                node.status({ fill: 'yellow', shape: 'ring', text: 'refreshing' });
                await d.show();
                node.status({});
                msg.payload = { updated: true };
                send(msg);
            }
            if (p.sleep) await d.sleep();
        }

        node.on('input', function(msg, send, done) {
            if (!deviceNode.driver) { done(); return; }
            deviceNode.queue = deviceNode.queue.then(() => handle(msg, send)).then(
                () => done(),
                (e) => { node.status({ fill: 'red', shape: 'ring', text: e.message }); done(e); });
        });
    }
    RED.nodes.registerType('ssd1680', SSD1680Node);
};
