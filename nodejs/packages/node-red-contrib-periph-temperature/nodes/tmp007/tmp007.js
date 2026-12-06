'use strict';

module.exports = function(RED) {
    const { I2CConnection } = require('periph/src/connection/i2c');
    const { TMP007Full } = require('periph/src/chips/temperature/tmp007');

    function TMP007DeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        try {
            const address = parseInt(config.address, 16) || TMP007Full.I2C_ADDRESS;
            const connection = new I2CConnection(parseInt(config.bus, 10), address);
            node.driver = new TMP007Full(connection);
            node.connection = connection;
            // init() checks the device ID; the configured conversion rate is
            // applied unless it is the power-on default (rate 2, 4 averages).
            node.ready = (async () => {
                await node.driver.init();
                const rate = parseInt(config.rate, 10);
                if (rate >= 0 && rate <= 7 && rate !== 2) await node.driver.setConversionRate(rate);
            })();
            node.ready.catch((e) => node.error('TMP007 init failed: ' + e.message));
        } catch (e) {
            node.error('TMP007 init failed: ' + e.message);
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
    RED.nodes.registerType('tmp007-device', TMP007DeviceNode);

    function TMP007ReadNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        const deviceNode = RED.nodes.getNode(config.device) || {};

        node.on('input', async function(msg, send, done) {
            if (!deviceNode.driver) { done(); return; }
            try {
                await deviceNode.ready;
                msg.payload = {
                    object: await deviceNode.driver.objectTemperature(),
                    die: await deviceNode.driver.dieTemperature()
                };
                send(msg);
                done();
            } catch (e) {
                done(e);
            }
        });
    }
    RED.nodes.registerType('tmp007', TMP007ReadNode);
};
