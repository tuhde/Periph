'use strict';

module.exports = function(RED) {
    const { I2CConnection } = require('periph/src/connection/i2c');
    const { MAX31341Full } = require('periph/src/chips/rtc/max31341');

    function MAX31341DeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        try {
            const address = parseInt(config.address, 16) || MAX31341Full.I2C_ADDRESS;
            const connection = new I2CConnection(parseInt(config.bus, 10), address);
            node.driver = new MAX31341Full(connection);
            node.connection = connection;
            // squareWave: '' leaves INTB/CLKOUT as found, 'off' switches it to interrupt output, else a frequency in Hz.
            const sqw = config.squareWave || '';
            node.ready = node.driver.init()
                .then(() => {
                    if (sqw === 'off') return node.driver.setSquareWave(null);
                    if (sqw !== '') return node.driver.setSquareWave(parseInt(sqw, 10));
                    return undefined;
                })
                .catch((e) => node.error('MAX31341 init failed: ' + e.message));
        } catch (e) {
            node.error('MAX31341 init failed: ' + e.message);
        }

        node.on('close', async function(removed, done) {
            try {
                if (node.connection) await node.connection.close();
            } finally {
                done();
            }
        });
    }
    RED.nodes.registerType('max31341-device', MAX31341DeviceNode);

    function MAX31341Node(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        const deviceNode = RED.nodes.getNode(config.device) || {};

        node.on('input', async function(msg, send, done) {
            if (!deviceNode.driver) { done(); return; }
            try {
                await deviceNode.ready;
                const p = msg.payload;
                const fields = ['year', 'month', 'day', 'weekday', 'hour', 'minute', 'second'];
                if (p && typeof p === 'object' && fields.every((f) => Number.isInteger(p[f]))) {
                    await deviceNode.driver.setDatetime(p.year, p.month, p.day, p.weekday, p.hour, p.minute, p.second);
                }
                const dt = await deviceNode.driver.getDatetime();
                msg.payload = {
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
    RED.nodes.registerType('max31341', MAX31341Node);
};
