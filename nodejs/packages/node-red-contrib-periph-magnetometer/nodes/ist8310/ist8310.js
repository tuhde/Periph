'use strict';

module.exports = function(RED) {
    const { I2CConnection } = require('periph/src/connection/i2c');
    const { IST8310Full } = require('periph/src/chips/magnetometer/ist8310');

    function IST8310DeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        try {
            const connection = new I2CConnection(parseInt(config.bus), parseInt(config.address, 16));
            node.connection = connection;
            node.driver = new IST8310Full(connection);
            const declination = parseFloat(config.declination);
            node.declination = isNaN(declination) ? 0 : declination;
            node.ready = node.driver.init();
            node.ready.catch((e) => {
                node.error('IST8310 init failed: ' + e.message);
            });
        } catch (e) {
            node.error('IST8310 init failed: ' + e.message);
        }
        node.on('close', function() {
            if (node.connection) node.connection.close();
        });
    }
    RED.nodes.registerType('ist8310-device', IST8310DeviceNode);

    function IST8310ReadNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        node.device = RED.nodes.getNode(config.device);
        let busy = Promise.resolve();

        node.on('input', function(msg, send, done) {
            if (!node.device || !node.device.driver) {
                node.error('No IST8310 device configured', msg);
                done();
                return;
            }
            // One measurement at a time; serialise overlapping messages.
            busy = busy.then(async () => {
                try {
                    await node.device.ready;
                    const { x, y, z } = await node.device.driver.readField();
                    const heading = (Math.atan2(y, x) * 180 / Math.PI + node.device.declination + 360) % 360;
                    msg.payload = { x, y, z, heading };
                    send(msg);
                    done();
                } catch (e) {
                    done(e);
                }
            });
        });
    }
    RED.nodes.registerType('ist8310', IST8310ReadNode);
};
