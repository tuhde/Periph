'use strict';

module.exports = function(RED) {
    const { I2CConnection } = require('periph/src/connection/i2c');
    const { SGP40Full } = require('periph/src/chips/gas/sgp40');

    function SGP40DeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        try {
            const connection = new I2CConnection(parseInt(config.bus), 0x59);
            node.connection = connection;
            node.driver = new SGP40Full(connection);
            const humidity = parseFloat(config.humidity);
            const temperature = parseFloat(config.temperature);
            // Static compensation only when both values are configured (0 %RH disables it).
            if (!isNaN(humidity) && !isNaN(temperature) && humidity > 0) {
                node.driver.setCompensation(humidity, temperature);
            }
            node.ready = node.driver.init();
            node.ready.catch((e) => {
                node.error('SGP40 init failed: ' + e.message);
            });
        } catch (e) {
            node.error('SGP40 init failed: ' + e.message);
        }

        node.on('close', function() {
            if (node.connection) node.connection.close();
        });
    }
    RED.nodes.registerType('sgp40-device', SGP40DeviceNode);

    function SGP40ReadNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        const deviceNode = RED.nodes.getNode(config.device) || {};
        let busy = Promise.resolve();

        node.on('input', function(msg, send, done) {
            if (!deviceNode.driver) {
                node.error('SGP40 not initialised', msg);
                done();
                return;
            }
            // One command/response exchange at a time; serialise overlapping messages.
            busy = busy.then(async () => {
                try {
                    await deviceNode.ready;
                    const driver = deviceNode.driver;
                    if (typeof msg.humidity === 'number' && typeof msg.temperature === 'number') {
                        driver.setCompensation(msg.humidity, msg.temperature);
                    }
                    msg.payload = await driver.read();
                    send(msg);
                    done();
                } catch (e) {
                    done(e);
                }
            });
        });
    }
    RED.nodes.registerType('sgp40', SGP40ReadNode);
};
