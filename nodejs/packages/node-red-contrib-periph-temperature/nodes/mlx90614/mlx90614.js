'use strict';

module.exports = function(RED) {
    const { I2CConnection } = require('periph/src/connection/i2c');
    const { MLX90614Full } = require('periph/src/chips/temperature/mlx90614');

    function MLX90614DeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        try {
            const address = parseInt(config.address, 16) || MLX90614Full.I2C_ADDRESS;
            const connection = new I2CConnection(parseInt(config.bus, 10), address);
            node.driver = new MLX90614Full(connection, address);
            node.connection = connection;
            const epsilon = parseFloat(config.emissivity);
            // The emissivity lives in EEPROM: write it only when it differs.
            node.ready = (async () => {
                if (!(epsilon >= 0.1 && epsilon <= 1.0)) return;
                const word = await node.driver.readEeprom(0x04);
                if (word !== Math.round(65535 * epsilon)) {
                    await node.driver.setEmissivity(epsilon);
                    node.warn('MLX90614 emissivity written; it takes effect after a power cycle');
                }
            })().catch((e) => node.error('MLX90614 emissivity: ' + e.message));
        } catch (e) {
            node.error('MLX90614 init failed: ' + e.message);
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
    RED.nodes.registerType('mlx90614-device', MLX90614DeviceNode);

    function MLX90614ReadNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        const deviceNode = RED.nodes.getNode(config.device) || {};

        node.on('input', async function(msg, send, done) {
            if (!deviceNode.driver) { done(); return; }
            try {
                await deviceNode.ready;
                msg.payload = {
                    object: await deviceNode.driver.readObjectTemperature(),
                    ambient: await deviceNode.driver.readAmbientTemperature(),
                };
                send(msg);
                done();
            } catch (e) {
                done(e);
            }
        });
    }
    RED.nodes.registerType('mlx90614', MLX90614ReadNode);
};
