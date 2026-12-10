'use strict';

module.exports = function(RED) {
    const { I2CConnection } = require('periph/src/connection/i2c');
    const { DisplayConnection } = require('periph/src/connection/display');
    const { GpioOutputPin } = require('periph/src/connection/output_pin');
    const S = require('periph/src/chips/display/ssd1327');

    function SSD1327DeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        node.transport = config.transport;

        try {
            const width = parseInt(config.width || 128, 10);
            const height = parseInt(config.height || 128, 10);
            const remap = parseInt(config.remap || 0, 10);
            if (config.transport === 'spi') {
                const { Default } = require('opengpio');
                const chip = parseInt(config.gpioChip || 0, 10);
                const dc = new GpioOutputPin(Default.output({ chip, line: parseInt(config.dcPin || 25, 10) }));
                const res = new GpioOutputPin(Default.output({ chip, line: parseInt(config.resPin || 17, 10) }));
                node.connection = new DisplayConnection({
                    busNumber: parseInt(config.spiBus || 0, 10),
                    deviceNumber: parseInt(config.spiDevice || 0, 10),
                    dc, res, maxSpeedHz: 4000000,
                });
                node.driver = new S.SSD1327SpiFull(node.connection, width, height, remap);
            } else {
                const bus = parseInt(config.i2cBus || 1, 10);
                const addr = parseInt(config.address || '0x3C', 16);
                node.i2c = new I2CConnection(bus, addr);
                node.driver = new S.SSD1327Full(node.i2c, width, height, remap);
            }
            node.driver.ready().then(() => node.status({ fill: 'green', shape: 'dot', text: 'ready' }))
                .catch((e) => node.error('SSD1327 init failed: ' + e.message));
        } catch (e) {
            node.error('SSD1327 init failed: ' + e.message);
        }

        node.on('close', function() {
            if (node.i2c) node.i2c.close();
            if (node.connection) node.connection.close();
        });
    }
    RED.nodes.registerType('ssd1327-device', SSD1327DeviceNode);

    function SSD1327ReadNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        const deviceNode = RED.nodes.getNode(config.device) || {};

        const autoShow = config.autoShow !== false && config.autoShow !== 'false';

        // Messages are handled one at a time: two overlapping transfers would corrupt each other.
        let queue = Promise.resolve();
        node.on('input', function(msg, send, done) {
            queue = queue.then(() => handle(msg, send, done));
        });

        async function handle(msg, send, done) {
            if (!deviceNode.driver) { done(); return; }
            const d = deviceNode.driver;
            let p = msg.payload;
            try {
                await d.ready();
                if (p === null || typeof p !== 'object') p = {};
                let draw = false;
                if (p.clear !== undefined && p.clear !== false) { d.clear(p.clear === true ? 0 : Number(p.clear)); draw = true; }
                if (p.pixel) { d.setPixel(p.pixel.x, p.pixel.y, p.pixel.gray === undefined ? 15 : Number(p.pixel.gray)); draw = true; }
                if (p.line) { d.drawLine(p.line.x0, p.line.y0, p.line.x1, p.line.y1, p.line.gray === undefined ? 15 : Number(p.line.gray)); draw = true; }
                if (p.rect) { d.drawRect(p.rect.x, p.rect.y, p.rect.w, p.rect.h, p.rect.gray === undefined ? 15 : Number(p.rect.gray), !!p.rect.fill); draw = true; }
                if (p.bitmap) { d.blit(p.bitmap.x, p.bitmap.y, Buffer.from(p.bitmap.data), p.bitmap.w, p.bitmap.h, p.bitmap.gray === undefined ? 15 : Number(p.bitmap.gray)); draw = true; }
                if (p.contrast !== undefined) await d.setContrast(Number(p.contrast));
                if (p.invert !== undefined) await d.setInvert(!!p.invert);
                if (p.display !== undefined) await d.setDisplay(!!p.display);
                if (p.startLine !== undefined) await d.setStartLine(Number(p.startLine));
                if (p.scroll !== undefined) {
                    if (p.scroll === false) {
                        await d.scrollStop();
                    } else {
                        await d.scrollStop();
                        await d.setScrollHorizontal(p.scroll.direction !== 'left', Number(p.scroll.startRow || 0),
                            Number(p.scroll.endRow === undefined ? d.height - 1 : p.scroll.endRow), Number(p.scroll.interval || 0));
                        await d.scrollStart();
                    }
                }
                if (p.show || (draw && autoShow)) await d.show();
                node.status({ fill: 'green', shape: 'dot', text: 'ready' });
                done();
            } catch (e) {
                node.status({ fill: 'red', shape: 'ring', text: e.message });
                done(e);
            }
        }
    }
    RED.nodes.registerType('ssd1327', SSD1327ReadNode);
};
