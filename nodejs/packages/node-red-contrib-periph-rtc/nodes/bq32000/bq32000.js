'use strict';

module.exports = function(RED) {
    const { I2CConnection } = require('periph/src/connection/i2c');
    const { BQ32000Full, I2C_ADDRESS } = require('periph/src/chips/rtc/bq32000');

    function BQ32000DeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        try {
            const address = parseInt(config.address, 16) || I2C_ADDRESS;
            const connection = new I2CConnection(parseInt(config.bus, 10), address);
            node.driver = new BQ32000Full(connection);
            node.connection = connection;
            node.ready = node.driver.init().catch((e) => node.error('BQ32000 init failed: ' + e.message));
        } catch (e) {
            node.error('BQ32000 init failed: ' + e.message);
        }

        node.on('close', async function(removed, done) {
            try {
                if (node.connection) await node.connection.close();
            } finally {
                done();
            }
        });
    }
    RED.nodes.registerType('bq32000-device', BQ32000DeviceNode);

    function BQ32000Node(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        const deviceNode = RED.nodes.getNode(config.device) || {};

        node.on('input', async function(msg, send, done) {
            if (!deviceNode.driver) { done(); return; }
            try {
                await deviceNode.ready;
                if (msg.payload && msg.payload.set) {
                    const d = msg.payload.set;
                    await deviceNode.driver.setDatetime(d.year, d.month, d.day, d.weekday, d.hour, d.minute, d.second);
                    done();
                    return;
                }
                const dt = await deviceNode.driver.getDatetime();
                msg.payload = {
                    ...dt,
                    oscillator_failed: await deviceNode.driver.oscillatorFailed(),
                };
                send(msg);
                done();
            } catch (e) {
                done(e);
            }
        });
    }
    RED.nodes.registerType('bq32000', BQ32000Node);
};
