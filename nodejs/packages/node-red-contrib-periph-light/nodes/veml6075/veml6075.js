'use strict';

module.exports = function(RED) {
    const { I2CConnection } = require('periph/src/connection/i2c');
    const { VEML6075Full } = require('periph/src/chips/light/veml6075');

    function VEML6075DeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        try {
            node.connection = new I2CConnection(parseInt(config.bus, 10), VEML6075Full.I2C_ADDRESS);
            node.driver = new VEML6075Full(node.connection);
            node.ready = (async () => {
                await node.driver.init();
                const integration = parseInt(config.integration, 10);
                await node.driver.setIntegrationTime(Number.isNaN(integration) ? 100 : integration);
            })();
            node.ready.then(() => node.status({ fill: 'green', shape: 'dot', text: 'I2C' }))
                .catch((e) => node.error('VEML6075 init failed: ' + e.message));
        } catch (e) {
            node.error('VEML6075 init failed: ' + e.message);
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
    RED.nodes.registerType('veml6075-device', VEML6075DeviceNode);

    function VEML6075ReadNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        const deviceNode = RED.nodes.getNode(config.device) || {};

        node.on('input', async function(msg, send, done) {
            if (!deviceNode.driver) { done(new Error('VEML6075 not initialised')); return; }
            try {
                await deviceNode.ready;
                const { uva, uvb, uvIndex } = await deviceNode.driver.read();
                msg.payload = { uva, uvb, uv_index: uvIndex };
                send(msg);
                done();
            } catch (e) {
                done(e);
            }
        });
    }
    RED.nodes.registerType('veml6075', VEML6075ReadNode);
};
