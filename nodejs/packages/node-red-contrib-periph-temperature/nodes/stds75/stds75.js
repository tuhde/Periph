'use strict';

module.exports = function(RED) {
    const { I2CConnection } = require('periph/src/connection/i2c');
    const { STDS75Full } = require('periph/src/chips/temperature/stds75');

    function STDS75DeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        try {
            const address = parseInt(config.address, 16) || STDS75Full.I2C_ADDRESS;
            const connection = new I2CConnection(parseInt(config.bus, 10), address);
            node.driver = new STDS75Full(connection);
            node.connection = connection;
            // The Full driver reads CONF once and applies the configured
            // resolution (the default of 9 bit needs no write).
            node.ready = (async () => {
                await node.driver.init();
                const bits = parseInt(config.resolution, 10);
                if (bits >= 10 && bits <= 12) await node.driver.setResolution(bits);
            })();
            node.ready.catch((e) => node.error('STDS75 init failed: ' + e.message));
        } catch (e) {
            node.error('STDS75 init failed: ' + e.message);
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
    RED.nodes.registerType('stds75-device', STDS75DeviceNode);

    function STDS75ReadNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        const deviceNode = RED.nodes.getNode(config.device) || {};

        node.on('input', async function(msg, send, done) {
            if (!deviceNode.driver) { done(); return; }
            try {
                await deviceNode.ready;
                msg.payload = { temperature: await deviceNode.driver.readTemperature() };
                send(msg);
                done();
            } catch (e) {
                done(e);
            }
        });
    }
    RED.nodes.registerType('stds75', STDS75ReadNode);
};
