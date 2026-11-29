'use strict';

module.exports = function(RED) {
    const { I2CConnection } = require('periph/src/connection/i2c');
    const { VCNL4200Full } = require('periph/src/chips/light/vcnl4200');

    function VCNL4200DeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        try {
            node.connection = new I2CConnection(parseInt(config.bus, 10), VCNL4200Full.I2C_ADDRESS);
            node.driver = new VCNL4200Full(node.connection);
            node.ready = (async () => {
                await node.driver.init();
                const integration = parseInt(config.integration, 10);
                await node.driver.setAlsIntegrationTime(Number.isNaN(integration) ? 50 : integration);
                const current = parseInt(config.current, 10);
                await node.driver.setLedCurrent(Number.isNaN(current) ? 50 : current);
                const resolution = parseInt(config.resolution, 10);
                await node.driver.setPsResolution(Number.isNaN(resolution) ? 16 : resolution);
            })();
            node.ready.then(() => node.status({ fill: 'green', shape: 'dot', text: 'I2C' }))
                .catch((e) => node.error('VCNL4200 init failed: ' + e.message));
        } catch (e) {
            node.error('VCNL4200 init failed: ' + e.message);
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
    RED.nodes.registerType('vcnl4200-device', VCNL4200DeviceNode);

    function VCNL4200ReadNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        const deviceNode = RED.nodes.getNode(config.device) || {};

        node.on('input', async function(msg, send, done) {
            if (!deviceNode.driver) { done(new Error('VCNL4200 not initialised')); return; }
            try {
                await deviceNode.ready;
                const driver = deviceNode.driver;
                const proximity = await driver.readProximity();
                const lux = await driver.readLux();
                const white = await driver.readWhite();
                msg.payload = { proximity, lux, white };
                send(msg);
                done();
            } catch (e) {
                done(e);
            }
        });
    }
    RED.nodes.registerType('vcnl4200', VCNL4200ReadNode);
};
