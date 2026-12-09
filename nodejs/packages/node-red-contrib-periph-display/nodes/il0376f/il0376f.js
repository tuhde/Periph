'use strict';

module.exports = function(RED) {
    const { Default }           = require('opengpio');
    const { DisplayConnection, WireMode } = require('periph/src/connection/display');
    const { GpioOutputPin }     = require('periph/src/connection/output_pin');
    const { PollingInputPin }   = require('periph/src/connection/input_pin');
    const { IL0376FFull, BLACK, GRAY1, GRAY2, WHITE, RED: COLOR_RED, MODE_KW, MODE_KWR } = require('periph/src/chips/display/il0376f');

    const COLORS = { black: BLACK, gray1: GRAY1, gray2: GRAY2, white: WHITE, red: COLOR_RED };
    const WIRE_MODES = { simplex: WireMode.SIMPLEX, pin: WireMode.HALF_DUPLEX_PIN };
    const PIXEL_MODES = { kw: MODE_KW, kwr: MODE_KWR };

    function color(name, fallback = BLACK) {
        if (name === undefined || name === null) return fallback;
        if (typeof name === 'number') return name;
        const c = COLORS[String(name).toLowerCase()];
        if (c === undefined) throw new Error(`unknown colour "${name}" (black, gray1, gray2, white or red; red only in kwr mode)`);
        return c;
    }

    // The waveform is 120 bytes (eight 15-byte LUTs): a hex string (whitespace ignored) or an array.
    // An empty value gives an all-zero placeholder that drives nothing.
    function waveform(value) {
        if (value === undefined || value === null || value === '') return Buffer.alloc(120);
        if (typeof value === 'string') return Buffer.from(value.replace(/[\s,]|0x/gi, ''), 'hex');
        return Buffer.from(value);
    }

    function IL0376FDeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        node.autoShow = !!config.autoShow;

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
                wireMode: WIRE_MODES[config.wireMode] ?? WireMode.SIMPLEX,
            });
            node.driver = new IL0376FFull(node.connection, waveform(config.waveform), {
                width: parseInt(config.width || 200, 10),
                height: parseInt(config.height || 300, 10),
                busyTimeoutMs: parseInt(config.busyTimeout || 30000, 10),
            });
            node.driver.ready()
                .then(() => node.driver.setMode(PIXEL_MODES[config.pixelMode] ?? MODE_KW))
                .catch((e) => node.error('IL0376F init failed: ' + e.message));
        } catch (e) {
            node.error('IL0376F init failed: ' + e.message);
        }

        node.on('close', function() {
            if (node.connection) node.connection.close();
        });
    }
    RED.nodes.registerType('il0376f-device', IL0376FDeviceNode);

    function IL0376FReadNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        const deviceNode = RED.nodes.getNode(config.device) || {};

        node.on('input', async function(msg, send, done) {
            if (!deviceNode.driver) { done(); return; }
            const d = deviceNode.driver;
            const p = msg.payload || {};
            try {
                if (p.mode !== undefined) {
                    const m = PIXEL_MODES[String(p.mode).toLowerCase()];
                    if (m === undefined) throw new Error('mode must be "kw" or "kwr"');
                    await d.setMode(m);
                }
                if (p.waveform !== undefined) await d.setWaveform(waveform(p.waveform));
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
                if (p.wake) await d.wake();
                if (p.show || (deviceNode.autoShow && (p.clear !== undefined || p.pixel || p.line || p.rect || p.bitmap))) {
                    node.status({ fill: 'yellow', shape: 'ring', text: 'refreshing' });
                    await d.show();
                    node.status({});
                    msg.payload = { updated: true };
                    send(msg);
                }
                if (p.sleep) await d.sleep();
                if (p.read) {
                    let out;
                    if (p.read === 'temperature') out = { temperature: await d.readTemperature() };
                    else if (p.read === 'status') out = { status: await d.readStatus() };
                    else if (p.read === 'revision') out = { revision: await d.readRevision() };
                    else if (p.read === 'vcom') out = { vcom: await d.readVcom() };
                    else if (p.read === 'lowPower') out = { lowPower: await d.readLowPower() };
                    else {
                        throw new Error('read must be "temperature", "status", "revision", "vcom" or "lowPower"');
                    }
                    msg.payload = out;
                    send(msg);
                }
                done();
            } catch (e) {
                node.status({ fill: 'red', shape: 'ring', text: e.message });
                done(e);
            }
        });
    }
    RED.nodes.registerType('il0376f', IL0376FReadNode);
};
