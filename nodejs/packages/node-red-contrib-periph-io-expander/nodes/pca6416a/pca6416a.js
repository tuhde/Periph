'use strict';

module.exports = function(RED) {
    const { I2CConnection } = require('periph/src/connection/i2c');
    const { Pca6416aFull } = require('periph/src/chips/io_expander/pca6416a');

    function Pca6416aDeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        try {
            node.connection = new I2CConnection(parseInt(config.bus), parseInt(config.address, 16));
            node.chip = new Pca6416aFull(node.connection);
            node.chip.onError = (e) => node.error('PCA6416A background error: ' + e.message);
            node.chip.ready.catch((e) => node.error('PCA6416A init failed: ' + e.message));
            node.status({ fill: 'green', shape: 'dot', text: 'I2C' });
        } catch (e) {
            node.error('PCA6416A init failed: ' + e.message);
        }

        // Optional INT line (otherwise nothing is emitted unless polled): emit { changed, value } (16-bit masks).
        if (node.chip && config.intPin !== '' && config.intPin !== undefined) {
            (async () => {
                try {
                    const { Default } = require('opengpio');
                    const { PollingInputPin } = require('periph/src/connection/input_pin');
                    const line = Default.input({ chip: parseInt(config.gpioChip || 0, 10), line: parseInt(config.intPin, 10) });
                    const intPin = new PollingInputPin(() => (line.value ? 1 : 0), 5);
                    await node.chip.ready;
                    await node.chip.onInterrupt(async (changed) => {
                        const value = await node.chip.readAll();
                        node.emit('periph-data', { payload: { changed, value } });
                    }, { intPin });
                } catch (e) {
                    node.error('PCA6416A INT setup failed: ' + e.message);
                }
            })();
        }

        node.on('close', async function() {
            if (node.chip) await node.chip.offInterrupt();
            if (node.connection) await node.connection.close();
        });
    }
    RED.nodes.registerType('pca6416a-device', Pca6416aDeviceNode);

    function Pca6416aReadNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        const deviceNode = RED.nodes.getNode(config.device) || {};
        if (deviceNode.on) {
            const onData = (m) => node.send(m);
            deviceNode.on('periph-data', onData);
            node.on('close', () => deviceNode.removeListener('periph-data', onData));
        }

        node.on('input', async function(msg, send, done) {
            if (!deviceNode.chip) { done(new Error('PCA6416A not initialised')); return; }
            try {
                const p = msg.payload;
                if (p && typeof p.pin === 'number' && typeof p.value === 'number') {
                    const pin = deviceNode.chip.pin(p.pin);
                    if ((deviceNode.chip._direction >> p.pin) & 1) await pin.setDirection('out');
                    await pin.write(p.value ? 1 : 0);
                    done();
                } else if (p && typeof p.pin === 'number') {
                    msg.payload = { pin: p.pin, value: ((await deviceNode.chip.readAll()) >> p.pin) & 1 };
                    send(msg);
                    done();
                } else if (p && typeof p.port === 'number') {
                    msg.payload = { port: p.port, value: await deviceNode.chip.readPort(p.port) };
                    send(msg);
                    done();
                } else if (p && typeof p === 'object') {
                    msg.payload = { value: await deviceNode.chip.readAll() };
                    send(msg);
                    done();
                } else {
                    done(new Error('msg.payload must be { pin, value }, { pin }, { port }, or {} (read all pins)'));
                }
            } catch (e) { done(e); }
        });
    }
    RED.nodes.registerType('pca6416a', Pca6416aReadNode);
};
