// SSD1312 complete example: 0.96" 128 x 64 OLED module (SSD1312) over I2C on a Raspberry Pi (Node.js).
// Wiring: SDA=GPIO2, SCL=GPIO3 (/dev/i2c-1), VCC = 3V3 (the module generates the OLED supply with the SSD1312 charge pump); address 0x3C (SA0 = low) or 0x3D (SA0 = high). Complete: every Full method - drawing, contrast, invert, flip, start-line scroll, drive tuning, sleep.
'use strict';
const { I2CConnection } = require('../../../src/connection/i2c');
const { SSD1312Full } = require('../../../src/chips/display/ssd1312');

const connection = new I2CConnection(1, 0x3C); // Create I2C connection, (busNumber=1, addr=0x3C)
const lcd = new SSD1312Full(connection); // Create SSD1312 driver, (connection, width=128, height=64, externalVcc=false, internalIref=false)

(async () => {
    await lcd.ready();
    // Framebuffer drawing: everything is composed in RAM and sent with show().
    lcd.clear();                                                      // Clear framebuffer, ()
                                                                      // zeroes every pixel of the framebuffer; the panel is unchanged until show()
    lcd.fill(true);                                                   // Fill framebuffer, (on=true)
                                                                      // sets (or clears) every pixel
    lcd.fill(false);                                                  // Fill framebuffer, (on=true)
    lcd.drawRect(0, 0, 128, 64);                                      // Draw rectangle, (x, y, w, h, on=true, fill=false)
                                                                      // one-pixel outline around the whole panel
    lcd.drawLine(0, 0, 127, 63);                                      // Draw line, (x0, y0, x1, y1, on=true)
                                                                      // Bresenham line into the framebuffer
    lcd.drawLine(0, 63, 127, 0);                                      // Draw line, (x0, y0, x1, y1, on=true)
    lcd.drawRect(10, 10, 30, 20, true, true);                         // Draw rectangle, (x, y, w, h, on=true, fill=false)
                                                                      // filled rectangle
    lcd.drawRect(18, 16, 14, 8, false, true);                         // Draw rectangle, (x, y, w, h, on=true, fill=false)
                                                                      // on=false clears pixels: a hole in the filled rectangle
    lcd.setPixel(64, 32, true);                                       // Set pixel, (x, y, on=true)
    const lit = lcd.getPixel(64, 32);                                 // Read framebuffer pixel, (x, y) → boolean
                                                                      // reads the framebuffer, not the panel
    const icon = Buffer.from([0x3C, 0x42, 0x81, 0xA5, 0x81, 0xA5, 0x99, 0x42, 0x3C, 0x00, 0x7E, 0x81, 0x81, 0x81, 0x7E, 0x00]);
    lcd.blit(100, 16, icon, 2);                                       // Copy bitmap, (x, y multiple of 8, columns, heightPages=1)
                                                                      // two page rows of 8 columns, bit 0 = top pixel
    await lcd.show();                                                 // Send framebuffer to the display, () → Promise<void>
                                                                      // per page: page + column command, then 128 data bytes in 31-byte chunks
    await new Promise((r) => setTimeout(r, 2000));
    await lcd.showPage(2);                                            // Send one framebuffer page, (page 0..7) → Promise<void>
                                                                      // cheaper partial update of 8 rows

    // Contrast and display modes.
    await lcd.setContrast(0x20);                                      // Set contrast, (value 1..255) → Promise<void>
                                                                      // segment drive current; reset value is 0x7F
    await new Promise((r) => setTimeout(r, 800));
    await lcd.setContrast(0x7F);                                      // Set contrast, (value 1..255) → Promise<void>
    await lcd.setInvert(true);                                        // Invert display, (on) → Promise<void>
                                                                      // RAM 0 = pixel on; RAM is unchanged
    await new Promise((r) => setTimeout(r, 800));
    await lcd.setInvert(false);                                       // Invert display, (on) → Promise<void>
    await lcd.setAllOn(true);                                         // Force all pixels on, (on) → Promise<void>
                                                                      // test mode, RAM is kept
    await new Promise((r) => setTimeout(r, 800));
    await lcd.setAllOn(false);                                        // Force all pixels on, (on) → Promise<void>
    await lcd.setFlip(true, true);                                    // Mirror display, (horizontal, vertical) → Promise<void>
                                                                      // segment re-map and COM scan direction; framebuffer unchanged
    await new Promise((r) => setTimeout(r, 1500));
    await lcd.setFlip(false, false);                                  // Mirror display, (horizontal, vertical) → Promise<void>

    // Hardware vertical scroll and drive tuning.
    for (let line = 0; line < 64; line += 2) {
        await lcd.setStartLine(line);                                 // Scroll the image up, (line 0..63) → Promise<void>
                                                                      // RAM line shown at COM0; the image wraps around
        await new Promise((r) => setTimeout(r, 30));
    }
    await lcd.setStartLine(0);                                        // Scroll the image up, (line 0..63) → Promise<void>
    await lcd.setDisplayOffset(0);                                    // Set COM offset, (offset 0..63) → Promise<void>
                                                                      // shifts the COM mapping
    await lcd.setMultiplex(64);                                       // Set multiplex ratio, (ratio 16..64) → Promise<void>
                                                                      // number of driven rows
    await lcd.setClock(1, 8);                                         // Set clock, (divide 1..16, osc 0..15) → Promise<void>
                                                                      // divide ratio 1 at the reset oscillator setting
    await lcd.setPrecharge(4, 4);                                     // Set pre-charge, (phase1 2..30, phase2 2..30) → Promise<void>
                                                                      // periods in DCLK, counted by the chip in units of 2 DCLK; 4 + 4 is the reset value
    await lcd.setComConfig(true);                                     // Set COM pin configuration, (alternative, swap) → Promise<void>
                                                                      // 0xDA: odd / even SEG assignment is the reset value; swap mirrors SEG left / right
    await lcd.setVcomh(0x20);                                         // Set VCOMH deselect level, (value 0x00..0x30) → Promise<void>
                                                                      // 0x20 (about 0.77 x VCC) is the reset value
    await lcd.setChargePump(true, 9.0);                               // Enable the charge pump, (enabled, voltage 7.5|8.0|9.0|10.0) → Promise<void>
                                                                      // 0x8D 0x72 = 9.0 V; takes effect with the display on

    // Addressing modes.
    await lcd.setAddressingMode('vertical');                          // Select addressing mode, (mode "page"|"vertical"|"seg_page") → Promise<void>
                                                                      // show() then streams the frame in one transfer
    await lcd.show();                                                 // Update display, () → Promise<void>
    await lcd.setAddressingMode('page');                              // Select addressing mode, (mode "page"|"vertical"|"seg_page") → Promise<void>

    // SSD1312 additions: internal IREF and command lock (the scroll commands are not documented for this chip).
    await lcd.setInternalIref(true);                                  // Select internal IREF, (enabled) → Promise<void>
                                                                      // 0xAD 0x50; send with the display off
    await lcd.setInternalIref(false);                                 // Select internal IREF, (enabled) → Promise<void>
                                                                      // 0xAD 0x40: the external IREF resistor
    await lcd.setCommandLock(true);                                   // Lock the command interface, (lock) → Promise<void>
                                                                      // 0xFD 0x16: every command except the unlock is ignored
    await lcd.setCommandLock(false);                                  // Lock the command interface, (lock) → Promise<void>
                                                                      // 0xFD 0x12

    // Raw commands.
    await lcd.sendCommand(0xE3);                                      // Send raw command stream, (...bytes) → Promise<void>
                                                                      // NOP

    // Power.
    await lcd.setDisplay(false);                                      // Display on/off, (on) → Promise<void>
                                                                      // RAM and settings are kept
    await new Promise((r) => setTimeout(r, 1000));
    await lcd.setDisplay(true);                                       // Display on/off, (on) → Promise<void>
    await lcd.sleep();                                                // Enter sleep, () → Promise<void>
                                                                      // display off; switch VCC off afterwards
    await new Promise((r) => setTimeout(r, 1000));
    await lcd.wake();                                                 // Leave sleep, () → Promise<void>
                                                                      // display on and a 100 ms wait (tAF)
    console.log(`lit ${lit}`);
    connection.close();
    process.exit(0);
})().catch((e) => { console.error(e); process.exit(1); });
