'use strict';

module.exports = function(RED) {
    const { I2CConnection } = require('periph/src/connection/i2c');
    const { Si4703Full }    = require('periph/src/chips/comms/si4703');

    function Si4703DeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        (async () => {
            // Optional RST GPIO (method 2 wiring: only RST is pulsed; method 1 boards
            // need SDIO held low first, see the spec's "Bus mode selection").
            if (config.reset !== undefined && config.reset !== '') {
                const { Default } = require('opengpio');
                const { GpioOutputPin } = require('periph/src/connection/output_pin');
                const rst = new GpioOutputPin(Default.output({ chip: parseInt(config.gpioChip || 0, 10), line: parseInt(config.reset, 10) }));
                await Si4703Full.reset2wire(rst);
            }
            const connection = new I2CConnection(parseInt(config.bus), parseInt(config.address, 16) || 0x10);
            const driver = new Si4703Full(connection, parseFloat(config.frequency) || 100.0,
                                          parseInt(config.volume) || 8, config.crystal === true || config.crystal === 'true');
            await driver.init();
            await driver.configure({ band: parseInt(config.band), space: parseInt(config.space) });
            if (config.rds === true || config.rds === 'true') {
                if (driver.hasRds()) await driver.enableRds(true);
            }
            node.driver = driver;
            node.connection = connection;
        })().catch((e) => node.error('Si4703 init failed: ' + e.message));

        node.on('close', function() {
            if (node.connection) node.connection.close();
        });
    }
    RED.nodes.registerType('si4703-device', Si4703DeviceNode);

    function Si4703ReadNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        const deviceNode = RED.nodes.getNode(config.device) || {};

        node.on('input', async function(msg, send, done) {
            if (!deviceNode.driver) {
                node.error('Si4703 not initialized', msg);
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
                    case 'volume':
                        await d.setVolume(payload.level);
                        send(Object.assign({}, msg, { payload: { volume: payload.level } }));
                        done();
                        return;
                    case 'mute':
                        await d.mute(!!payload.enable);
                        send(Object.assign({}, msg, { payload: { muted: !!payload.enable } }));
                        done();
                        return;
                    default:
                        break;
                }

                const out = {
                    frequency: await d.frequency(),
                    stereo: await d.isStereo(),
                    station: await d.isStation(),
                    rssi: await d.signalStrength()
                };
                if (d.hasRds()) {
                    const group = await d.readRdsGroup();
                    if (group) out.rds = group;
                }
                msg.payload = out;
                send(msg);
                done();
            } catch (e) {
                done(e);
            }
        });
    }
    RED.nodes.registerType('si4703', Si4703ReadNode);
};
