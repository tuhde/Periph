'use strict';

module.exports = function(RED) {
    const { I2CConnection } = require('periph/src/connection/i2c');
    const { PCF8563Full } = require('periph/src/chips/rtc/pcf8563');

    function PCF8563DeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        try {
            const address = parseInt(config.address, 16) || PCF8563Full.I2C_ADDRESS;
            const connection = new I2CConnection(parseInt(config.bus, 10), address);
            node.driver = new PCF8563Full(connection);
            node.driver.onError = (e) => node.error('PCF8563 background error: ' + e.message);
            node.connection = connection;
            node.ready = node.driver.init();
            node.ready.catch((e) => node.error('PCF8563 init failed: ' + e.message));
        } catch (e) {
            node.error('PCF8563 init failed: ' + e.message);
        }

        // Optional INT line: emit { alarm: true, ...datetime } when the alarm fires.
        if (node.driver && config.intPin !== '' && config.intPin !== undefined) {
            (async () => {
                try {
                    const { Default } = require('opengpio');
                    const { PollingInputPin } = require('periph/src/connection/input_pin');
                    const line = Default.input({ chip: parseInt(config.gpioChip || 0, 10), line: parseInt(config.intPin, 10) });
                    const intPin = new PollingInputPin(() => (line.value ? 1 : 0), 20);
                    await node.ready;
                    await node.driver.enableInterrupt(PCF8563Full.SOURCE_ALARM);
                    await node.driver.onInterrupt(async (flags) => {
                        if (!(flags & PCF8563Full.SOURCE_ALARM)) return;
                        const dt = await node.driver.getDatetime();
                        node.emit('periph-data', { payload: { ...dt, alarm: true } });
                    }, intPin);
                } catch (e) {
                    node.error('PCF8563 INT setup failed: ' + e.message);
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
    RED.nodes.registerType('pcf8563-device', PCF8563DeviceNode);

    function PCF8563Node(config) {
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
                    await deviceNode.driver.setDatetime(s.year, s.month, s.day, s.weekday, s.hour, s.minute, s.second);
                    done();
                    return;
                }
                const dt = await deviceNode.driver.getDatetime();
                msg.payload = { ...dt, valid: await deviceNode.driver.clockValid() };
                send(msg);
                done();
            } catch (e) {
                done(e);
            }
        });
    }
    RED.nodes.registerType('pcf8563', PCF8563Node);
};
