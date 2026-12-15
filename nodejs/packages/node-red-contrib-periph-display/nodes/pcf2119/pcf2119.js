'use strict';

module.exports = function(RED) {
    const { I2CConnection } = require('periph/src/connection/i2c');
    const { PCF2119Full }   = require('periph/src/chips/display/pcf2119');

    const LAYOUTS = {
        '2lines': PCF2119Full.LAYOUT_2_LINES,
        '1line': PCF2119Full.LAYOUT_1_LINE,
        '1line-mux9': PCF2119Full.LAYOUT_1_LINE_MUX9,
    };

    function PCF2119DeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        try {
            const connection = new I2CConnection(parseInt(config.bus), parseInt(config.address, 16));
            const variant = parseInt(config.variant) === 2113 ? 2113 : 2119;
            // Empty = internal voltage generator off (external VLCD supply).
            const vlcd = config.vlcd === undefined || String(config.vlcd).trim() === '' ? null : parseFloat(config.vlcd);
            node.driver     = new PCF2119Full(connection, variant, config.charset || 'A', vlcd);
            node.connection = connection;
            const layout = LAYOUTS[config.layout] !== undefined ? LAYOUTS[config.layout] : PCF2119Full.LAYOUT_2_LINES;
            node.driver.ready()
                .then(() => (layout !== PCF2119Full.LAYOUT_2_LINES ? node.driver.configure(layout) : undefined))
                .catch((e) => node.error('PCF2119 init failed: ' + e.message));
        } catch (e) {
            node.error('PCF2119 init failed: ' + e.message);
        }
        node.on('close', function() {
            if (node.connection) node.connection.close();
        });
    }
    RED.nodes.registerType('pcf2119-device', PCF2119DeviceNode);

    function PCF2119Node(config) {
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
            let p = msg.payload;
            try {
                if (typeof p === 'string') p = { text: p };
                if (p === null || typeof p !== 'object') p = {};
                if (p.clear) await d.clear();
                if (p.home) await d.home();
                if (p.display !== undefined) await d.display(!!p.display);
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
                if (p.chars) await d.writeChars(p.chars);
                if (p.icon !== undefined) await d.setIcon(p.icon, p.on === undefined ? true : !!p.on, !!p.blink);
                done();
            } catch (e) {
                node.status({ fill: 'red', shape: 'ring', text: e.message });
                done(e);
            }
        }
    }
    RED.nodes.registerType('pcf2119', PCF2119Node);
};
