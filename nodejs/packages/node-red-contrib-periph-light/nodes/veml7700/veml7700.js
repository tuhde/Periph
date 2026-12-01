'use strict';

module.exports = function(RED) {
    const { I2CConnection } = require('periph/src/connection/i2c');
    const { VEML7700Full } = require('periph/src/chips/light/veml7700');

    function VEML7700DeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        try {
            const address = parseInt(config.address, 16);
            node.connection = new I2CConnection(parseInt(config.bus, 10),
                Number.isNaN(address) ? VEML7700Full.I2C_ADDRESS : address);
            node.driver = new VEML7700Full(node.connection);
            node.ready = (async () => {
                await node.driver.init();
                const gain = parseFloat(config.gain);
                const integration = parseInt(config.integration, 10);
                if (!Number.isNaN(gain) && gain !== 1) await node.driver.setGain(gain);
                if (!Number.isNaN(integration) && integration !== 100) await node.driver.setIntegrationTime(integration);
            })();
            node.ready.then(() => node.status({ fill: 'green', shape: 'dot', text: 'I2C' }))
                .catch((e) => node.error('VEML7700 init failed: ' + e.message));
        } catch (e) {
            node.error('VEML7700 init failed: ' + e.message);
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
    RED.nodes.registerType('veml7700-device', VEML7700DeviceNode);

    function VEML7700ReadNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        const deviceNode = RED.nodes.getNode(config.device) || {};

        node.on('input', async function(msg, send, done) {
            if (!deviceNode.driver) { done(new Error('VEML7700 not initialised')); return; }
            try {
                await deviceNode.ready;
                const driver = deviceNode.driver;
                const raw = await driver.readRaw();
                const white = await driver.readWhite();
                msg.payload = { lux: raw * driver.resolution(), raw, white };
                send(msg);
                done();
            } catch (e) {
                done(e);
            }
        });
    }
    RED.nodes.registerType('veml7700', VEML7700ReadNode);
};
