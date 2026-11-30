'use strict';

module.exports = function(RED) {
    const { I2CConnection } = require('periph/src/connection/i2c');
    const { SCD41Full } = require('periph/src/chips/gas/scd41');

    function SCD41DeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        try {
            const connection = new I2CConnection(parseInt(config.bus), 0x62);
            node.connection = connection;
            node.driver = new SCD41Full(connection);
            node.ready = (async () => {
                await node.driver.init();
                // Offset and altitude live in RAM (no EEPROM write); each change costs one
                // stop/restart (500 ms), so write them only when they differ.
                const offset = parseFloat(config.offset);
                if (!isNaN(offset) && Math.abs(offset - await node.driver.getTemperatureOffset()) > 0.01) {
                    await node.driver.setTemperatureOffset(offset);
                }
                const altitude = parseInt(config.altitude);
                if (!isNaN(altitude) && altitude !== await node.driver.getAltitude()) {
                    await node.driver.setAltitude(altitude);
                }
                if (config.mode === 'lowpower') await node.driver.startLowPowerPeriodic();
            })();
            node.ready.catch((e) => {
                node.error('SCD41 init failed: ' + e.message);
            });
        } catch (e) {
            node.error('SCD41 init failed: ' + e.message);
        }

        node.on('close', function() {
            if (node.connection) node.connection.close();
        });
    }
    RED.nodes.registerType('scd41-device', SCD41DeviceNode);

    function SCD41ReadNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        const deviceNode = RED.nodes.getNode(config.device) || {};
        let busy = Promise.resolve();

        node.on('input', function(msg, send, done) {
            if (!deviceNode.driver) {
                node.error('SCD41 not initialised', msg);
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
    RED.nodes.registerType('scd41', SCD41ReadNode);
};
