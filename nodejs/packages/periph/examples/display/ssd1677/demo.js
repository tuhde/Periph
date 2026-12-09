// SSD1677 demo example: SSD1677 800 x 480 e-paper panel on a Raspberry Pi.
// Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RST=GPIO17, BUSY=GPIO24.
// CS# is framed by the kernel spidev driver, so it is released between a command and its data.
'use strict';
const { Default } = require('opengpio');
const { DisplayConnection } = require('../../../src/connection/display');
const { GpioOutputPin } = require('../../../src/connection/output_pin');
const { PollingInputPin } = require('../../../src/connection/input_pin');
const { SSD1677Full, BLACK, WHITE, RED } = require('../../../src/chips/display/ssd1677');

const dc   = new GpioOutputPin(Default.output({ chip: 0, line: 25 }));   // Create D/C# pin, (chip, line=25) → OutputPin
const res  = new GpioOutputPin(Default.output({ chip: 0, line: 17 }));   // Create RES# pin, (chip, line=17) → OutputPin
const busyIn = Default.input({ chip: 0, line: 24 });
const busy = new PollingInputPin(() => (busyIn.value ? 1 : 0), 1000);    // Create BUSY pin, (chip, line=24) → InputPin
const connection = new DisplayConnection({ busNumber: 0, deviceNumber: 0, dc, res, busy,
    resetPulseUs: 10000 });                                              // Create display connection, (busNumber, deviceNumber, dc, res, busy, resetPulseUs=200 µs)
const epd = new SSD1677Full(connection);                // Create SSD1677 driver, (connection, {width=800, height=480, busyTimeoutMs=60000 ms})

(async () => {
    await epd.ready();
    // --- Compose the status card in the framebuffer ---
    // White page with a one-pixel black border and a red header bar across the top 60 rows.
    epd.clear(WHITE);                                                    // Fill framebuffer, (color=WHITE)
    epd.drawRect(0, 0, 800, 480, BLACK);                                 // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)
    epd.drawRect(0, 0, 800, 60, RED, true);                              // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)

    // --- Bar chart of six values ---
    // Axes first, then one filled bar per value.
    epd.drawLine(40, 440, 760, 440, BLACK);                              // Draw line, (x0, y0, x1, y1, color=BLACK)
    epd.drawLine(40, 80, 40, 440, BLACK);                                // Draw line, (x0, y0, x1, y1, color=BLACK)
    [45, 80, 60, 135, 105, 70].forEach((v, i) => {
        epd.drawRect(60 + i * 100, 440 - 2 * v, 64, 2 * v, BLACK, true);          // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)
    });

    // --- First full update ---
    // show() writes both RAM planes and resolves when BUSY is low again.
    let start = Date.now();
    await epd.show();                                                    // Refresh panel, () → Promise<void>
    console.log(`show took ${(Date.now() - start) / 1000} s`);

    // --- Change one bar and rewrite only its columns ---
    // showRegion() sends only that window to RAM; the waveform is still a full one,
    // so the whole panel flashes.
    epd.drawRect(260, 80, 64, 360, WHITE, true);                          // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)
    epd.drawRect(260, 340, 64, 100, BLACK, true);                          // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)
    start = Date.now();
    await epd.showRegion(260, 80, 64, 360);                               // Write a RAM window and refresh, (x, y, w, h)
    console.log(`showRegion took ${(Date.now() - start) / 1000} s`);
    start = Date.now();
    await epd.waitBusy();                                                // Wait for BUSY low, (timeoutMs=60000 ms)
    console.log(`BUSY wait took ${Date.now() - start} ms`);

    // --- Keep the image, power down ---
    // The picture stays without power; deep sleep stops the controller drawing current.
    await epd.sleep();                                                   // Enter deep sleep, ()
    connection.close();
    process.exit(0);
})().catch((e) => { console.error(e); process.exit(1); });
