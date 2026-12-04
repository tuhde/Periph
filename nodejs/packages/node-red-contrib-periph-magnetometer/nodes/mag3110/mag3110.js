'use strict';

module.exports = function(RED) {
    const { I2CConnection } = require('periph/src/connection/i2c');
    const { MAG3110Full } = require('periph/src/chips/magnetometer/mag3110');

    function MAG3110DeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        try {
            const connection = new I2CConnection(parseInt(config.bus), parseInt(config.address, 16));
            node.connection = connection;
            node.driver = new MAG3110Full(connection);
            const rate = parseFloat(config.rate);
            const oversampling = parseInt(config.oversampling);
            const raw = config.raw === true || config.raw === 'true';
            node.ready = (async () => {
                await node.driver.init();
                await node.driver.setRate(isNaN(rate) ? 80 : rate, isNaN(oversampling) ? 16 : oversampling);
                if (raw) await node.driver.setRawMode(true);
            })();
            node.ready.catch((e) => {
                node.error('MAG3110 init failed: ' + e.message);
            });
        } catch (e) {
            node.error('MAG3110 init failed: ' + e.message);
        }
        node.on('close', function() {
            if (node.connection) node.connection.close();
        });
    }
    RED.nodes.registerType('mag3110-device', MAG3110DeviceNode);

    function MAG3110ReadNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        node.device = RED.nodes.getNode(config.device);
        let busy = Promise.resolve();

        node.on('input', function(msg, send, done) {
            if (!node.device || !node.device.driver) {
                node.error('No MAG3110 device configured', msg);
                done();
                return;
            }
            // One reading at a time; serialise overlapping messages.
            busy = busy.then(async () => {
                try {
                    await node.device.ready;
                    const { x, y, z } = await node.device.driver.readField();
                    const heading = (Math.atan2(y, x) * 180 / Math.PI + 360) % 360;
                    const temperature_c = await node.device.driver.readTemperature();
                    msg.payload = { x, y, z, heading, temperature_c };
                    send(msg);
                    done();
                } catch (e) {
                    done(e);
                }
            });
        });
    }
    RED.nodes.registerType('mag3110', MAG3110ReadNode);
};
