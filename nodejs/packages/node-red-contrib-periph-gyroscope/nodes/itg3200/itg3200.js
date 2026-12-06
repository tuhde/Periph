'use strict';

module.exports = function(RED) {
    const { I2CConnection } = require('periph/src/connection/i2c');
    const { ITG3200Full } = require('periph/src/chips/gyroscope/itg3200');

    function ITG3200DeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        try {
            const address = parseInt(config.address, 16) || 0x68;
            const connection = new I2CConnection(parseInt(config.bus, 10), address);
            node.driver = new ITG3200Full(connection);
            node.connection = connection;
            // Write the defaults, then apply the configured sample rate and low-pass.
            node.ready = (async () => {
                await node.driver.init();
                const bw = parseInt(config.dlpf, 10);
                if (bw && bw !== 256) await node.driver.setDlpf(bw);
                const hz = parseFloat(config.sampleRate);
                if (hz > 0) await node.driver.setSampleRate(hz);
            })();
            node.ready.catch((e) => node.error('ITG3200 init failed: ' + e.message));
        } catch (e) {
            node.error('ITG3200 init failed: ' + e.message);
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
    RED.nodes.registerType('itg3200-device', ITG3200DeviceNode);

    function ITG3200ReadNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        const deviceNode = RED.nodes.getNode(config.device) || {};

        node.on('input', async function(msg, send, done) {
            if (!deviceNode.driver) { done(); return; }
            try {
                await deviceNode.ready;
                const [temperature, [x, y, z]] = await deviceNode.driver.readAll();
                msg.payload = { x, y, z, temperature };
                send(msg);
                done();
            } catch (e) {
                done(e);
            }
        });
    }
    RED.nodes.registerType('itg3200', ITG3200ReadNode);
};
