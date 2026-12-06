'use strict';

module.exports = function(RED) {
    const { I2CConnection } = require('periph/src/connection/i2c');
    const { PCF8577CFull } = require('periph/src/chips/display/pcf8577c');

    function PCF8577CDeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        node.duplex = config.mode === 'duplex';
        try {
            node.connection = new I2CConnection(parseInt(config.bus, 10), PCF8577CFull.I2C_ADDRESS);
            node.driver = new PCF8577CFull(node.connection);
            node.ready = node.driver.init().then(() => (node.duplex ? node.driver.setMode(true) : undefined));
            node.ready.catch((e) => node.error('PCF8577C init failed: ' + e.message));
        } catch (e) {
            node.error('PCF8577C init failed: ' + e.message);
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
    RED.nodes.registerType('pcf8577c-device', PCF8577CDeviceNode);

    function PCF8577CWriteNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        const deviceNode = RED.nodes.getNode(config.device) || {};

        node.on('input', async function(msg, send, done) {
            if (!deviceNode.driver) { done(new Error('No PCF8577C device configured')); return; }
            try {
                await deviceNode.ready;
                const d = deviceNode.driver;
                const p = msg.payload;
                const isObject = p !== null && typeof p === 'object';
                if (typeof p === 'number') {
                    await d.writeSegments(p >>> 0);
                } else if (isObject && p.clear === true) {
                    if (deviceNode.duplex) await d.writeDuplex(0, 0);
                    else await d.clear();
                } else if (isObject && typeof p.bp1 === 'number' && typeof p.bp2 === 'number') {
                    await d.writeDuplex(p.bp1 >>> 0, p.bp2 >>> 0);
                } else if (isObject && typeof p.bank === 'number') {
                    if (typeof p.bits === 'number') await d.writeBank(p.bank, p.bits >>> 0);
                    else await d.showBank(p.bank);
                } else if (isObject && typeof p.segment === 'number') {
                    const on = p.on !== false;
                    if (typeof p.backplane === 'number') await d.setSegmentDuplex(p.segment, p.backplane, on);
                    else await d.setSegment(p.segment, on);
                } else {
                    throw new Error('payload must be a 32-bit segment mask, {bp1, bp2}, {bank[, bits]}, {segment[, on, backplane]} or {clear: true}');
                }
                done();
            } catch (e) {
                done(e);
            }
        });
    }
    RED.nodes.registerType('pcf8577c', PCF8577CWriteNode);
};
