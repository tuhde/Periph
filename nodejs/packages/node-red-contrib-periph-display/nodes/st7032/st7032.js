'use strict';

module.exports = function(RED) {
    const { I2CConnection } = require('periph/src/connection/i2c');
    const { I2CCharLcdConnection } = require('periph/src/connection/charlcd_i2c');
    const S = require('periph/src/chips/display/st7032');

    function ST7032DeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        try {
            const num = (v, d) => (v === undefined || v === null || v === '' ? d : parseInt(v, 10));
            const address = parseInt(config.address || '0x3E', 16);
            node.i2c = new I2CConnection(num(config.bus, 1), address);
            const supply = config.supply === '5v' ? S.SUPPLY_5V : S.SUPPLY_3V3;
            node.driver = new S.ST7032Full(new I2CCharLcdConnection(node.i2c),
                num(config.rows, 2), num(config.columns, 16), supply);
            node.driver.ready().then(() => node.status({ fill: 'green', shape: 'dot', text: 'ready' }))
                .catch((e) => node.error('ST7032 init failed: ' + e.message));
        } catch (e) {
            node.error('ST7032 init failed: ' + e.message);
        }

        node.on('close', async function(done) {
            try {
                if (node.i2c) await node.i2c.close();
            } finally {
                done();
            }
        });
    }
    RED.nodes.registerType('st7032-device', ST7032DeviceNode);

    function ST7032Node(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        const deviceNode = RED.nodes.getNode(config.device) || {};

        // Messages are handled one at a time: two overlapping command streams would corrupt each other.
        // The queue lives on the device node, which several flow nodes may share.
        node.on('input', function(msg, send, done) {
            deviceNode.queue = (deviceNode.queue || Promise.resolve()).then(() => handle(msg, send, done));
        });

        async function handle(msg, send, done) {
            if (!deviceNode.driver) { done(new Error('No ST7032 device configured')); return; }
            const d = deviceNode.driver;
            let p = msg.payload;
            try {
                if (typeof p === 'string') p = { text: p };
                if (p === null || typeof p !== 'object') p = {};
                if (p.clear) await d.clear();
                if (p.home) await d.home();
                if (p.display !== undefined) await d.display(!!p.display);
                if (p.contrast !== undefined) await d.setContrast(Number(p.contrast));
                if (p.doubleHeight !== undefined) await d.setDoubleHeight(!!p.doubleHeight);
                if (p.char) await d.createChar(p.char.index, p.char.rows);
                if (p.cursor && typeof p.cursor === 'object') {
                    if (p.cursor.col !== undefined || p.cursor.row !== undefined) {
                        await d.setCursor(p.cursor.col || 0, p.cursor.row || 0);
                    }
                    await d.cursor(!!p.cursor.on, !!p.cursor.blink);
                }
                if (p.shift !== undefined) {
                    if (p.shift !== 'left' && p.shift !== 'right') throw new Error('shift must be "left" or "right"');
                    await d.shiftDisplay(p.shift === 'right');
                }
                if (p.text !== undefined) {
                    if (p.col !== undefined || p.row !== undefined) await d.printAt(p.col || 0, p.row || 0, String(p.text));
                    else await d.write(String(p.text));
                }
                if (p.chars) for (const c of p.chars) await d.writeChar(c);
                send(msg);
                done();
            } catch (e) {
                node.status({ fill: 'red', shape: 'ring', text: e.message });
                done(e);
            }
        }
    }
    RED.nodes.registerType('st7032', ST7032Node);
};
