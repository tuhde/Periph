'use strict';

module.exports = function(RED) {
    const { I2CConnection } = require('periph/src/connection/i2c');
    const { PCF8566Full } = require('periph/src/chips/display/pcf8566');

    const SEG = PCF8566Full.SEVEN_SEG;
    const SEG_MINUS = 0x02; // segment g only

    // Encode a number or digit string ("12.34", "-5", " 7") into segment bytes,
    // right-aligned in `width` digits; a '.' sets the decimal point of the
    // digit before it.
    function encode(text, width) {
        const out = [];
        for (const ch of String(text)) {
            if (ch === '.' && out.length > 0) { out[out.length - 1] |= PCF8566Full.SEG_DP; continue; }
            if (ch >= '0' && ch <= '9') out.push(SEG[ch.charCodeAt(0) - 48]);
            else if (ch === '-') out.push(SEG_MINUS);
            else if (ch === ' ') out.push(PCF8566Full.SEG_BLANK);
            else throw new Error(`cannot show '${ch}' on a 7-segment digit`);
        }
        if (out.length > width) throw new Error(`"${text}" needs ${out.length} digits, display has ${width}`);
        return new Array(width - out.length).fill(PCF8566Full.SEG_BLANK).concat(out);
    }

    function PCF8566DeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        node.digits = Math.min(Math.max(parseInt(config.digits, 10) || 4, 1), 12);
        try {
            const address = parseInt(config.address, 16) || PCF8566Full.I2C_ADDRESS;
            node.connection = new I2CConnection(parseInt(config.bus, 10), address);
            node.driver = new PCF8566Full(node.connection);
            node.ready = node.driver.init();
            node.ready.catch((e) => node.error('PCF8566 init failed: ' + e.message));
        } catch (e) {
            node.error('PCF8566 init failed: ' + e.message);
        }

        node.on('close', async function(removed, done) {
            try {
                if (node.connection) await node.connection.close();
            } catch (e) {
                // bus may already be gone; nothing more to do on close
            } finally {
                done();
            }
        });
    }
    RED.nodes.registerType('pcf8566-device', PCF8566DeviceNode);

    function PCF8566WriteNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        const deviceNode = RED.nodes.getNode(config.device) || {};

        node.on('input', async function(msg, send, done) {
            if (!deviceNode.driver) { done(new Error('No PCF8566 device configured')); return; }
            try {
                await deviceNode.ready;
                const d = deviceNode.driver;
                const p = msg.payload;
                if (p !== null && typeof p === 'object' && p.clear === true) {
                    await d.clear();
                } else if (p !== null && typeof p === 'object' && typeof p.position === 'number') {
                    await d.setDigit7seg(p.position, p.segments);
                } else if (p !== null && typeof p === 'object' && typeof p.blink === 'number') {
                    await d.setBlink(p.blink);
                } else if (typeof p === 'number' || typeof p === 'string') {
                    await d.writeRaw(0, encode(p, deviceNode.digits));
                } else {
                    throw new Error('payload must be a number, a digit string, {position, segments}, {clear: true} or {blink}');
                }
                done();
            } catch (e) {
                done(e);
            }
        });
    }
    RED.nodes.registerType('pcf8566', PCF8566WriteNode);
};
