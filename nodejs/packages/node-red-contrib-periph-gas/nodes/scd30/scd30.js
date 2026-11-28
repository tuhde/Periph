'use strict';

module.exports = function(RED) {
    const { I2CConnection } = require('periph/src/connection/i2c');
    const { SCD30Full } = require('periph/src/chips/gas/scd30');

    function SCD30DeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        try {
            const connection = new I2CConnection(parseInt(config.bus), 0x61);
            node.connection = connection;
            node.driver = new SCD30Full(connection);
            node.ready = (async () => {
                await node.driver.init();
                // Interval and altitude live in non-volatile memory: write them only when they differ.
                const interval = parseInt(config.interval);
                if (!isNaN(interval) && interval !== await node.driver.getInterval()) {
                    await node.driver.setInterval(interval);
                }
                const altitude = parseInt(config.altitude);
                if (!isNaN(altitude) && altitude !== await node.driver.getAltitude()) {
                    await node.driver.setAltitude(altitude);
                }
            })();
            node.ready.catch((e) => {
                node.error('SCD30 init failed: ' + e.message);
            });
        } catch (e) {
            node.error('SCD30 init failed: ' + e.message);
        }

        node.on('close', function() {
            if (node.connection) node.connection.close();
        });
    }
    RED.nodes.registerType('scd30-device', SCD30DeviceNode);

    function SCD30ReadNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        const deviceNode = RED.nodes.getNode(config.device) || {};
        let busy = Promise.resolve();

        node.on('input', function(msg, send, done) {
            if (!deviceNode.driver) {
                node.error('SCD30 not initialised', msg);
                done();
                return;
            }
            // One command/response exchange at a time; serialise overlapping messages.
            busy = busy.then(async () => {
                try {
                    await deviceNode.ready;
                    msg.payload = await deviceNode.driver.read();
                    send(msg);
                    done();
                } catch (e) {
                    done(e);
                }
            });
        });
    }
    RED.nodes.registerType('scd30', SCD30ReadNode);
};
