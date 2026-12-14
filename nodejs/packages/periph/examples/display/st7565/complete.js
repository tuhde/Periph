// ST7565 complete example: 128 x 64 monochrome LCD (EA DOGM128 or similar) on a Raspberry Pi (Node.js).
// Wiring: SI=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS1B=GPIO8 (CE0), A0=GPIO25, RSTB=GPIO17.
// Complete: every Full method (setNLine / setHighPower exist only on the ST7567 classes).
'use strict';
const { Default } = require('opengpio');
const { DisplayConnection } = require('../../../src/connection/display');
const { GpioOutputPin } = require('../../../src/connection/output_pin');
const { ST7565Full } = require('../../../src/chips/display/st7565');

const dc = new GpioOutputPin(Default.output({ chip: 0, line: 25 }));     // Create A0 (D/C) pin, (chip, line=25) → OutputPin
const res = new GpioOutputPin(Default.output({ chip: 0, line: 17 }));    // Create RSTB pin, (chip, line=17) → OutputPin
const connection = new DisplayConnection({ busNumber: 0, deviceNumber: 0, dc, res, maxSpeedHz: 4000000 }); // Create display connection, (busNumber, deviceNumber, dc, res, maxSpeedHz)
const lcd = new ST7565Full(connection);                               // Create ST7565 driver, (connection, width=128, height=64, columnOffset=4, bias=9,
                                                                         // regulationRatio=6.5, contrast=22, booster=4, segReverse=false, comReverse=true)
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

(async () => {
    await lcd.ready();
    lcd.clear();                                                         // Clear framebuffer, () → void
                                                                         // the panel is unchanged until show()
    lcd.fill(true);                                                      // Fill framebuffer, (on=true) → void
    lcd.fill(false);                                                     // Fill framebuffer, (on=true) → void
    lcd.drawRect(0, 0, 128, 64);                                         // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
    lcd.drawLine(0, 0, 127, 63);                                         // Draw line, (x0, y0, x1, y1, on=true) → void
    lcd.drawRect(10, 10, 30, 20, true, true);                            // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
    lcd.setPixel(64, 32, true);                                          // Set pixel, (x, y, on=true) → void
    const lit = lcd.getPixel(64, 32);                                    // Read framebuffer pixel, (x, y) → boolean
                                                                         // reads the framebuffer, not the panel
    lcd.blit(100, 16, [0x3C, 0x42, 0x81, 0xA5, 0x81, 0xA5, 0x99, 0x42]); // Copy bitmap, (x, y multiple of 8, columns, heightPages=1) → void
    await lcd.show();                                                    // Send framebuffer to the display, () → Promise<void>
    await sleep(2000);
    await lcd.showPage(2);                                               // Send one framebuffer page, (page 0..7) → Promise<void>
    await lcd.writeIcons(Buffer.alloc(128));                             // Write the icon line, (width bytes, bit 0 used) → Promise<void>

    // Contrast: the ratio is the coarse control, the electronic volume the fine one.
    await lcd.setContrast(30);                                           // Set electronic volume, (value 0..63) → Promise<void>
    await lcd.setRegulationRatio(6.0);                                   // Set regulator resistor ratio, (ratio 3.0..6.5 step 0.5) → Promise<void>
    await lcd.setBias(7);                                                // Set LCD bias, (7 or 9) → Promise<void>
    await sleep(1000);
    await lcd.setBias(9);                                                // Set LCD bias, (7 or 9) → Promise<void>
    await lcd.setRegulationRatio(6.5);                                   // Set regulator resistor ratio, (ratio 3.0..6.5 step 0.5) → Promise<void>
    await lcd.setContrast(22);                                           // Set electronic volume, (value 0..63) → Promise<void>
    await lcd.setBooster(4);                                             // Set booster level, (4, 5 or 6) → Promise<void>
                                                                         // on the ST7565R it must match the capacitor wiring
    await lcd.setPower(true, true, true);                                // Power control, (booster, regulator, follower) → Promise<void>

    // Display modes and orientation.
    await lcd.setInvert(true);                                           // Invert display, (on) → Promise<void>
    await sleep(1000);
    await lcd.setInvert(false);                                          // Invert display, (on) → Promise<void>
    await lcd.setAllOn(true);                                            // Force all pixels on, (on) → Promise<void>
    await sleep(1000);
    await lcd.setAllOn(false);                                           // Force all pixels on, (on) → Promise<void>
    await lcd.setFlip(true, true);                                       // Mirror display, (horizontal, vertical) → Promise<void>
                                                                         // relative to the constructor orientation; rewrites the picture
    await sleep(1500);
    await lcd.setFlip(false, false);                                     // Mirror display, (horizontal, vertical) → Promise<void>
    for (let line = 0; line < 64; line += 2) {
        await lcd.setStartLine(line);                                    // Scroll the image up, (line 0..63) → Promise<void>
        await sleep(50);
    }
    await lcd.setStartLine(0);                                           // Scroll the image up, (line 0..63) → Promise<void>

    // Power, maintenance and raw commands.
    await lcd.setDisplay(false);                                         // Display on/off, (on) → Promise<void>
    await sleep(1000);
    await lcd.setDisplay(true);                                          // Display on/off, (on) → Promise<void>
    await lcd.sleep();                                                   // Enter power save, () → Promise<void>
                                                                         // allow 250 ms before removing power
    await sleep(1000);
    await lcd.wake();                                                    // Leave power save, () → Promise<void>
    await lcd.refresh();                                                 // Refresh the controller, () → Promise<void>
                                                                         // software reset, every cached setting again, then the picture
    await lcd.sendCommand(0xE3);                                         // Send raw command stream, (...bytes) → Promise<void>
                                                                         // NOP
    // await lcd.setNLine(13);        // N-line inversion, (lines 0..32) → Promise<void> — ST7567A classes only
    // await lcd.setHighPower(true);  // High-power mode, (on) → Promise<void> — ST7567A classes only
    console.log('pixel read back:', lit);
    connection.close();
    process.exit(0);
})().catch((e) => { console.error(e); process.exit(1); });
