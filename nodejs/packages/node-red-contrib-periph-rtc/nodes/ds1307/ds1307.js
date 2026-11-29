'use strict';

module.exports = function(RED) {
    const { I2CConnection } = require('periph/src/connection/i2c');
    const { DS1307Full, I2C_ADDRESS } = require('periph/src/chips/rtc/ds1307');

    const FIELDS = ['year', 'month', 'day', 'weekday', 'hour', 'minute', 'second'];

    function DS1307DeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        try {
            const address = parseInt(config.address, 16) || I2C_ADDRESS;
            const connection = new I2CConnection(parseInt(config.bus, 10), address);
            node.driver = new DS1307Full(connection);
            node.connection = connection;
            // squareWave: '' leaves SQW/OUT as found, 'off' disables it, else a frequency in Hz.
            const sqw = config.squareWave || '';
            node.ready = node.driver.init()
                .then(() => {
                    if (sqw === 'off') return node.driver.setSquareWave(null);
                    if (sqw !== '') return node.driver.setSquareWave(parseInt(sqw, 10));
                    return undefined;
                })
                .catch((e) => node.error('DS1307 init failed: ' + e.message));
        } catch (e) {
            node.error('DS1307 init failed: ' + e.message);
        }

        node.on('close', async function(removed, done) {
            try {
                if (node.connection) await node.connection.close();
            } finally {
                done();
            }
        });
    }
    RED.nodes.registerType('ds1307-device', DS1307DeviceNode);

    function DS1307Node(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        const deviceNode = RED.nodes.getNode(config.device) || {};

        node.on('input', async function(msg, send, done) {
            if (!deviceNode.driver) { done(); return; }
            try {
                await deviceNode.ready;
                const p = msg.payload;
                if (p && typeof p === 'object' && FIELDS.every((k) => Number.isInteger(p[k]))) {
                    await deviceNode.driver.setDatetime(p.year, p.month, p.day, p.weekday, p.hour, p.minute, p.second);
                }
                const dt = await deviceNode.driver.getDatetime();
                msg.payload = { ...dt, running: await deviceNode.driver.isRunning() };
                send(msg);
                done();
            } catch (e) {
                done(e);
            }
        });
    }
    RED.nodes.registerType('ds1307', DS1307Node);
};
