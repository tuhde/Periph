'use strict';

module.exports = function(RED) {
    const { I2CConnection } = require('periph/src/connection/i2c');
    const { DS1371Full } = require('periph/src/chips/rtc/ds1371');

    function DS1371DeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        try {
            const address = parseInt(config.address, 16) || DS1371Full.I2C_ADDRESS;
            const connection = new I2CConnection(parseInt(config.bus, 10), address);
            node.driver = new DS1371Full(connection);
            node.connection = connection;
            // squareWave: '' leaves SQW/INT as found, 'off' disables it, else a frequency in Hz.
            const sqw = config.squareWave || '';
            node.ready = node.driver.init()
                .then(() => {
                    if (sqw === 'off') return node.driver.setSquareWave(null);
                    if (sqw !== '') return node.driver.setSquareWave(parseInt(sqw, 10));
                    return undefined;
                })
                .catch((e) => node.error('DS1371 init failed: ' + e.message));
        } catch (e) {
            node.error('DS1371 init failed: ' + e.message);
        }

        node.on('close', async function(removed, done) {
            try {
                if (node.connection) await node.connection.close();
            } finally {
                done();
            }
        });
    }
    RED.nodes.registerType('ds1371-device', DS1371DeviceNode);

    function DS1371Node(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        const deviceNode = RED.nodes.getNode(config.device) || {};

        node.on('input', async function(msg, send, done) {
            if (!deviceNode.driver) { done(); return; }
            try {
                await deviceNode.ready;
                const p = msg.payload;
                if (p && typeof p === 'object' && Number.isInteger(p.seconds)) {
                    await deviceNode.driver.setSeconds(p.seconds);
                }
                const seconds = await deviceNode.driver.getSeconds();
                const dt = await deviceNode.driver.getDatetime();
                msg.payload = {
                    seconds,
                    ...dt,
                    oscillator_stopped: await deviceNode.driver.oscillatorStopped(),
                };
                send(msg);
                done();
            } catch (e) {
                done(e);
            }
        });
    }
    RED.nodes.registerType('ds1371', DS1371Node);
};
