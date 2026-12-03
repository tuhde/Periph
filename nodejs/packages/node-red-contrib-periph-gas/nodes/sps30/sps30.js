'use strict';

module.exports = function(RED) {
    const { I2CConnection } = require('periph/src/connection/i2c');
    const { SPS30Full } = require('periph/src/chips/gas/sps30');

    function SPS30DeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        try {
            const connection = new I2CConnection(parseInt(config.bus), 0x69);
            node.connection = connection;
            node.driver = new SPS30Full(connection);
            const interval = String(config.cleaning === undefined ? '' : config.cleaning).trim();
            node.ready = (async () => {
                await node.driver.init();
                // The interval is stored permanently: write it only when it differs from the stored value.
                if (interval !== '') {
                    const seconds = parseInt(interval, 10);
                    if ((await node.driver.getCleaningInterval()) !== seconds) {
                        await node.driver.setCleaningInterval(seconds);
                    }
                }
            })();
            node.ready.catch((e) => {
                node.error('SPS30 init failed: ' + e.message);
            });
        } catch (e) {
            node.error('SPS30 init failed: ' + e.message);
        }

        node.on('close', function(done) {
            const finish = () => {
                if (node.connection) node.connection.close();
                done();
            };
            // Stop the measurement (fan off) before releasing the bus.
            if (node.driver) node.driver.stop().then(finish, finish);
            else finish();
        });
    }
    RED.nodes.registerType('sps30-device', SPS30DeviceNode);

    function SPS30ReadNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        const deviceNode = RED.nodes.getNode(config.device) || {};
        let busy = Promise.resolve();

        node.on('input', function(msg, send, done) {
            if (!deviceNode.driver) {
                node.error('SPS30 not initialised', msg);
                done();
                return;
            }
            // One pointer/read exchange at a time; serialise overlapping messages.
            busy = busy.then(async () => {
                try {
                    await deviceNode.ready;
                    msg.payload = await deviceNode.driver.readAll();
                    send(msg);
                    done();
                } catch (e) {
                    done(e);
                }
            });
        });
    }
    RED.nodes.registerType('sps30', SPS30ReadNode);
};
