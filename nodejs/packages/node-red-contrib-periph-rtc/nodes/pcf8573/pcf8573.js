'use strict';

module.exports = function(RED) {
    const { I2CConnection } = require('periph/src/connection/i2c');
    const { PCF8573Full } = require('periph/src/chips/rtc/pcf8573');

    function PCF8573DeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        try {
            const address = parseInt(config.address, 16) || PCF8573Full.I2C_ADDRESS;
            const connection = new I2CConnection(parseInt(config.bus, 10), address);
            node.driver = new PCF8573Full(connection);
            node.driver.onError = (e) => node.error('PCF8573 background error: ' + e.message);
            node.connection = connection;
            node.ready = node.driver.init();
            node.ready.catch((e) => node.error('PCF8573 init failed: ' + e.message));
        } catch (e) {
            node.error('PCF8573 init failed: ' + e.message);
        }

        // Optional COMP line: emit { alarm: true, ...time } when the alarm fires.
        if (node.driver && config.intPin !== '' && config.intPin !== undefined) {
            (async () => {
                try {
                    const { Default } = require('opengpio');
                    const { PollingInputPin } = require('periph/src/connection/input_pin');
                    const line = Default.input({ chip: parseInt(config.gpioChip || 0, 10), line: parseInt(config.intPin, 10) });
                    const intPin = new PollingInputPin(() => (line.value ? 1 : 0), 20);
                    await node.ready;
                    await node.driver.onInterrupt(async () => {
                        const t = await node.driver.getTime();
                        node.emit('periph-data', { payload: { ...t, alarm: true } });
                    }, intPin);
                } catch (e) {
                    node.error('PCF8573 COMP setup failed: ' + e.message);
                }
            })();
        }

        node.on('close', async function(removed, done) {
            try {
                if (node.driver) await node.driver.offInterrupt();
                if (node.connection) await node.connection.close();
            } catch (e) {
                // bus may already be gone; nothing more to do on close
            } finally {
                done();
            }
        });
    }
    RED.nodes.registerType('pcf8573-device', PCF8573DeviceNode);

    function PCF8573Node(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        const deviceNode = RED.nodes.getNode(config.device) || {};
        if (deviceNode.on) {
            const onData = (m) => node.send(m);
            deviceNode.on('periph-data', onData);
            node.on('close', () => deviceNode.removeListener('periph-data', onData));
        }

        node.on('input', async function(msg, send, done) {
            if (!deviceNode.driver) { done(); return; }
            try {
                await deviceNode.ready;
                const s = msg.payload && typeof msg.payload === 'object' ? msg.payload.set : null;
                if (s && typeof s === 'object') {
                    await deviceNode.driver.setTime(s.month, s.day, s.hour, s.minute);
                    done();
                    return;
                }
                const t = await deviceNode.driver.getTime();
                msg.payload = { ...t, powerFailed: await deviceNode.driver.powerFailed() };
                send(msg);
                done();
            } catch (e) {
                done(e);
            }
        });
    }
    RED.nodes.registerType('pcf8573', PCF8573Node);
};
