'use strict';

module.exports = function(RED) {
    const { I2CConnection } = require('periph/src/connection/i2c');
    const { GpioOutputPin } = require('periph/src/connection/output_pin');
    const { PCF8574CharLcdConnection } = require('periph/src/connection/charlcd_pcf8574');
    const { I2CCharLcdConnection } = require('periph/src/connection/charlcd_i2c');
    const { ParallelCharLcdConnection } = require('periph/src/connection/charlcd_parallel');
    const { HD44780Full } = require('periph/src/chips/display/hd44780');

    function HD44780DeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        const outputs = [];

        try {
            const num = (v, d) => (v === undefined || v === null || v === '' ? d : parseInt(v, 10));
            let link;
            if (config.link === 'parallel') {
                const { Default } = require('opengpio');
                const chip = num(config.gpioChip, 0);
                const pin = (line) => {
                    const output = Default.output({ chip, line });
                    outputs.push(output);
                    return new GpioOutputPin(output);
                };
                link = new ParallelCharLcdConnection({
                    rs: pin(num(config.rsPin, 25)),
                    e:  pin(num(config.ePin, 24)),
                    d4: pin(num(config.d4Pin, 23)),
                    d5: pin(num(config.d5Pin, 17)),
                    d6: pin(num(config.d6Pin, 27)),
                    d7: pin(num(config.d7Pin, 22)),
                    backlight: config.blPin === undefined || config.blPin === '' ? null : pin(num(config.blPin, 0)),
                });
            } else {
                const native = config.link === 'native';
                const address = parseInt(config.address || (native ? '0x3E' : '0x27'), 16);
                node.i2c = new I2CConnection(num(config.bus, 1), address);
                link = native ? new I2CCharLcdConnection(node.i2c) : new PCF8574CharLcdConnection(node.i2c);
            }
            node.driver = new HD44780Full(link, num(config.columns, 16), num(config.rows, 2), config.rom || 'A00');
            node.driver.ready().then(() => node.status({ fill: 'green', shape: 'dot', text: 'ready' }))
                .catch((e) => node.error('HD44780 init failed: ' + e.message));
        } catch (e) {
            node.error('HD44780 init failed: ' + e.message);
        }

        node.on('close', async function(done) {
            try {
                for (const output of outputs) output.stop();
                if (node.i2c) await node.i2c.close();
            } finally {
                done();
            }
        });
    }
    RED.nodes.registerType('hd44780-device', HD44780DeviceNode);

    function HD44780Node(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        const deviceNode = RED.nodes.getNode(config.device) || {};

        // Messages are handled one at a time: two overlapping command streams would corrupt each other.
        // The queue lives on the device node, which several flow nodes may share.
        node.on('input', function(msg, send, done) {
            deviceNode.queue = (deviceNode.queue || Promise.resolve()).then(() => handle(msg, send, done));
        });

        async function handle(msg, send, done) {
            if (!deviceNode.driver) { done(new Error('No HD44780 device configured')); return; }
            const d = deviceNode.driver;
            let p = msg.payload;
            try {
                if (typeof p === 'string') p = { text: p };
                if (p === null || typeof p !== 'object') p = {};
                if (p.clear) await d.clear();
                if (p.home) await d.home();
                if (p.char) await d.createChar(p.char.index, p.char.rows);
                if (p.display !== undefined) await d.display(!!p.display);
                if (p.backlight !== undefined) await d.backlight(!!p.backlight);
                if (p.cursor && typeof p.cursor === 'object') {
                    if (p.cursor.col !== undefined || p.cursor.row !== undefined) {
                        await d.setCursor(p.cursor.col || 0, p.cursor.row || 0);
                    }
                    await d.cursor(!!p.cursor.on, !!p.cursor.blink);
                }
                if (p.text !== undefined) {
                    if (p.col !== undefined || p.row !== undefined) await d.printAt(p.col || 0, p.row || 0, String(p.text));
                    else await d.write(String(p.text));
                }
                if (p.shift !== undefined) {
                    if (p.shift !== 'left' && p.shift !== 'right') throw new Error('shift must be "left" or "right"');
                    await d.shiftDisplay(p.shift === 'right');
                }
                send(msg);
                done();
            } catch (e) {
                node.status({ fill: 'red', shape: 'ring', text: e.message });
                done(e);
            }
        }
    }
    RED.nodes.registerType('hd44780', HD44780Node);
};
