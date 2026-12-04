'use strict';

module.exports = function(RED) {
    const { I2CConnection } = require('periph/src/connection/i2c');
    const { MLX90632Full } = require('periph/src/chips/temperature/mlx90632');

    function MLX90632DeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        try {
            const address = parseInt(config.address, 16) || MLX90632Full.I2C_ADDRESS;
            const connection = new I2CConnection(parseInt(config.bus, 10), address, null, null, 2);
            node.driver = new MLX90632Full(connection);
            node.connection = connection;
            const epsilon = parseFloat(config.emissivity);
            // init() reads the calibration once; the emissivity is driver-side only.
            node.ready = (async () => {
                await node.driver.init();
                if (epsilon >= 0.1 && epsilon <= 1.0) node.driver.setEmissivity(epsilon);
            })().catch((e) => node.error('MLX90632 init failed: ' + e.message));
        } catch (e) {
            node.error('MLX90632 init failed: ' + e.message);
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
    RED.nodes.registerType('mlx90632-device', MLX90632DeviceNode);

    function MLX90632ReadNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        const deviceNode = RED.nodes.getNode(config.device) || {};

        node.on('input', async function(msg, send, done) {
            if (!deviceNode.driver) { done(); return; }
            try {
                await deviceNode.ready;
                const { objectC, ambientC } = await deviceNode.driver.read();
                msg.payload = { object_c: objectC, ambient_c: ambientC };
                send(msg);
                done();
            } catch (e) {
                done(e);
            }
        });
    }
    RED.nodes.registerType('mlx90632', MLX90632ReadNode);
};
