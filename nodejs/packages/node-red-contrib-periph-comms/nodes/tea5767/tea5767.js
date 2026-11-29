'use strict';

module.exports = function(RED) {
    const { I2CConnection } = require('periph/src/connection/i2c');
    const { TEA5767Full } = require('periph/src/chips/comms/tea5767');

    function TEA5767DeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        try {
            const connection = new I2CConnection(parseInt(config.bus), parseInt(config.address, 16) || 0x60);
            const driver = new TEA5767Full(connection, parseFloat(config.frequency) || 100.0);
            node.connection = connection;
            node.ready = driver.configure({
                band: parseInt(config.band) || 0,
                clock: parseInt(config.clock) || 0,
                deEmphasis: parseInt(config.deemphasis) || 0
            }).then(() => { node.driver = driver; });
            node.ready.catch((e) => node.error('TEA5767 init failed: ' + e.message));
        } catch (e) {
            node.error('TEA5767 init failed: ' + e.message);
        }

        node.on('close', function() {
            if (node.connection) node.connection.close();
        });
    }
    RED.nodes.registerType('tea5767-device', TEA5767DeviceNode);

    function TEA5767ReadNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        const deviceNode = RED.nodes.getNode(config.device) || {};

        node.on('input', async function(msg, send, done) {
            try {
                if (deviceNode.ready) await deviceNode.ready;
            } catch (e) { /* reported by the device node */ }
            if (!deviceNode.driver) {
                node.error('TEA5767 not initialized', msg);
                done();
                return;
            }
            try {
                const d = deviceNode.driver;
                const payload = msg.payload || {};

                switch (payload.command) {
                    case 'tune':
                        await d.setFrequency(payload.frequency);
                        break;
                    case 'seek': {
                        const freq = await d.seek(payload.direction !== 'down');
                        if (freq === null) {
                            send(Object.assign({}, msg, { payload: { frequency: null } }));
                            done();
                            return;
                        }
                        break;
                    }
                    case 'mute':
                        await d.mute(!!payload.enable);
                        send(Object.assign({}, msg, { payload: { muted: !!payload.enable } }));
                        done();
                        return;
                    case 'mono':
                        await d.setMono(!!payload.enable);
                        send(Object.assign({}, msg, { payload: { mono: !!payload.enable } }));
                        done();
                        return;
                    case 'standby':
                        await d.standby(!!payload.enable);
                        send(Object.assign({}, msg, { payload: { standby: !!payload.enable } }));
                        done();
                        return;
                    default:
                        break;
                }

                const s = await d.readStatus();
                msg.payload = {
                    frequency: s.frequencyMhz,
                    stereo: s.stereo,
                    level: s.signalLevel,
                    ready: s.ready
                };
                send(msg);
                done();
            } catch (e) {
                done(e);
            }
        });
    }
    RED.nodes.registerType('tea5767', TEA5767ReadNode);
};
