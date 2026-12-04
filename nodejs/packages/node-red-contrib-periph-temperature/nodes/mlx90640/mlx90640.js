'use strict';

module.exports = function(RED) {
    const { I2CConnection } = require('periph/src/connection/i2c');
    const { MLX90640Full } = require('periph/src/chips/temperature/mlx90640');

    function MLX90640DeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        try {
            const address = parseInt(config.address, 16) || MLX90640Full.I2C_ADDRESS;
            const connection = new I2CConnection(parseInt(config.bus, 10), address, null, null, 2);
            node.driver = new MLX90640Full(connection);
            node.connection = connection;
            const epsilon = parseFloat(config.emissivity);
            const rate = parseFloat(config.refreshRate);
            // init() reads the EEPROM once; the refresh rate goes to control
            // register 1 (RAM, not EEPROM); the emissivity is driver-side only.
            node.ready = (async () => {
                await node.driver.init();
                if (rate) await node.driver.setRefreshRate(rate);
                if (epsilon >= 0.1 && epsilon <= 1.0) node.driver.setEmissivity(epsilon);
            })().catch((e) => node.error('MLX90640 init failed: ' + e.message));
        } catch (e) {
            node.error('MLX90640 init failed: ' + e.message);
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
    RED.nodes.registerType('mlx90640-device', MLX90640DeviceNode);

    function MLX90640ReadNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        const deviceNode = RED.nodes.getNode(config.device) || {};
        let busy = false;

        node.on('input', async function(msg, send, done) {
            if (!deviceNode.driver) { done(); return; }
            if (busy) { done(); return; }   // a frame takes two refresh periods; drop overlapping triggers
            busy = true;
            try {
                await deviceNode.ready;
                const values = await deviceNode.driver.readFrame();
                const ambient = await deviceNode.driver.readAmbient();
                const frame = [];
                let min = Infinity;
                let max = -Infinity;
                let hot = 0;
                for (let r = 0; r < 24; r++) frame.push(values.slice(r * 32, r * 32 + 32));
                values.forEach((t, i) => {
                    if (Number.isNaN(t)) return;
                    if (t < min) min = t;
                    if (t > max) { max = t; hot = i; }
                });
                msg.payload = {
                    frame,
                    ambient_c: ambient,
                    min_c: min,
                    max_c: max,
                    hotspot: { row: Math.floor(hot / 32), column: hot % 32, c: max },
                };
                send(msg);
                done();
            } catch (e) {
                done(e);
            } finally {
                busy = false;
            }
        });
    }
    RED.nodes.registerType('mlx90640', MLX90640ReadNode);
};
