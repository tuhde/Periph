'use strict';

module.exports = function(RED) {
    const { I2CConnection } = require('periph/src/connection/i2c');
    const { BU9796Full } = require('periph/src/chips/display/bu9796');

    function BU9796DeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        try {
            const address = parseInt(config.address, 16) || BU9796Full.I2C_ADDRESS;
            const connection = new I2CConnection(parseInt(config.bus, 10), address);
            node.driver = new BU9796Full(connection);
            node.connection = connection;
            node.ready = (async () => {
                await node.driver.init();
                if (config.duty === '4') await node.driver.setDuty(false);
                const evr = parseInt(config.contrast, 10);
                if (evr > 0) await node.driver.setContrast(evr);
            })();
            node.ready.catch((e) => node.error('BU9796 init failed: ' + e.message));
        } catch (e) {
            node.error('BU9796 init failed: ' + e.message);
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
    RED.nodes.registerType('bu9796-device', BU9796DeviceNode);

    function BU9796Node(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        const deviceNode = RED.nodes.getNode(config.device) || {};

        node.on('input', async function(msg, send, done) {
            if (!deviceNode.driver) { done(); return; }
            try {
                await deviceNode.ready;
                const p = msg.payload && typeof msg.payload === 'object' ? msg.payload : {};
                const lcd = deviceNode.driver;
                if (p.clear === true) await lcd.clear();
                if (Array.isArray(p.raw) || Buffer.isBuffer(p.raw)) await lcd.writeRaw(0, p.raw);
                if (Number.isInteger(p.seg) && Number.isInteger(p.com)) await lcd.setSegment(p.seg, p.com, p.on !== false);
                if (Number.isInteger(p.contrast)) await lcd.setContrast(p.contrast);
                done();
            } catch (e) {
                done(e);
            }
        });
    }
    RED.nodes.registerType('bu9796', BU9796Node);
};
