'use strict';

module.exports = function(RED) {
    const { I2CConnection } = require('periph/src/connection/i2c');
    const { VEML6070Full } = require('periph/src/chips/light/veml6070');

    function VEML6070DeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        try {
            const bus = parseInt(config.bus);
            const connection = new I2CConnection(bus, 0x38);
            const connectionMsb = new I2CConnection(bus, 0x39);
            node.connections = [connection, connectionMsb];
            node.driver = new VEML6070Full(connection, connectionMsb);
            const rset = parseFloat(config.rset);
            node.rset = isNaN(rset) || rset <= 0 ? 300 : rset;
            const it = parseFloat(config.integrationTime);
            node.ready = (async () => {
                await node.driver.init();
                await node.driver.setIntegrationTime(isNaN(it) ? 1 : it);
            })();
            node.ready.catch((e) => {
                node.error('VEML6070 init failed: ' + e.message);
            });
        } catch (e) {
            node.error('VEML6070 init failed: ' + e.message);
        }

        node.on('close', function() {
            for (const c of node.connections || []) c.close();
        });
    }
    RED.nodes.registerType('veml6070-device', VEML6070DeviceNode);

    function VEML6070ReadNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        const deviceNode = RED.nodes.getNode(config.device) || {};

        node.on('input', async function(msg, send, done) {
            if (!deviceNode.driver) {
                node.error('VEML6070 not initialised', msg);
                done();
                return;
            }
            try {
                await deviceNode.ready;
                const uvSteps = await deviceNode.driver.readUva();
                const refreshMs = deviceNode.driver.refreshTime(deviceNode.rset) * 1000;
                msg.payload = { uv_steps: uvSteps, irradiance_w_m2: uvSteps * 0.05 * (100 / refreshMs) };
                send(msg);
                done();
            } catch (e) {
                done(e);
            }
        });
    }
    RED.nodes.registerType('veml6070', VEML6070ReadNode);
};
