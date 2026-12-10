// SSD1309 complete example: 0.96" 128 x 64 OLED module (SSD1309) over I2C on a Raspberry Pi (Node.js).
// Wiring: SDA=GPIO2, SCL=GPIO3 (/dev/i2c-1), VCC = 3V3 (the SSD1309 has no charge pump: the module supplies the OLED panel voltage itself); address 0x3C (SA0 = low) or 0x3D (SA0 = high). Complete: every Full method - drawing, contrast, invert, flip, scroll, drive tuning, reads, sleep.
'use strict';
const { I2CConnection } = require('../../../src/connection/i2c');
const { SSD1309Full } = require('../../../src/chips/display/ssd1309');

const connection = new I2CConnection(1, 0x3C); // Create I2C connection, (busNumber=1, addr=0x3C)
const lcd = new SSD1309Full(connection); // Create SSD1309 driver, (connection, width=128, height=64, externalVcc=true)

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
    await lcd.setContrast(0x20);                                      // Set contrast, (value 0..255) → Promise<void>
                                                                      // segment drive current; reset value is 0x7F
    await new Promise((r) => setTimeout(r, 800));
    await lcd.setContrast(0x7F);                                      // Set contrast, (value 0..255) → Promise<void>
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
    await lcd.setPrecharge(2, 2);                                     // Set pre-charge, (phase1 1..15, phase2 1..15) → Promise<void>
                                                                      // pre-charge and discharge periods in display clocks
    await lcd.setComConfig(true);                                     // Set COM pin configuration, (alternative, remap=false) → Promise<void>
                                                                      // alternative is the reset value and right for 128 x 64 modules
    await lcd.setVcomh(0x34);                                         // Set VCOMH deselect level, (value 0x00..0x3C) → Promise<void>
                                                                      // 0x34 (about 0.78 x VCC) is the reset value

    // Addressing modes.
    await lcd.setAddressingMode('horizontal');                        // Select addressing mode, (mode "page"|"horizontal"|"vertical") → Promise<void>
                                                                      // show() then streams the frame in one transfer
    await lcd.show();                                                 // Update display, () → Promise<void>
    await lcd.setAddressingMode('page');                              // Select addressing mode, (mode "page"|"horizontal"|"vertical") → Promise<void>

    // Hardware scrolling (RAM access is refused while a scroll is active).
    await lcd.setScrollHorizontal(true, 0, 7, 7);                     // Set horizontal scroll, (right, startPage, endPage, interval 0..7) → Promise<void>
                                                                      // interval index 7 = 1 frame per step
    await lcd.scrollStart();                                          // Start scrolling, () → Promise<void>
    await new Promise((r) => setTimeout(r, 2000));
    await lcd.scrollStop();                                           // Stop scrolling, () → Promise<void>
                                                                      // deactivates and rewrites the RAM from the framebuffer
    await lcd.setScrollArea(0, 64);                                   // Set vertical scroll area, (topFixed 0..63, scrollRows 1..64) → Promise<void>
    await lcd.setScrollVertical(true, 0, 7, 7, 1);                    // Set diagonal scroll, (right, startPage, endPage, interval 0..7, rows 1..63) → Promise<void>
    await lcd.scrollStart();                                          // Start scrolling, () → Promise<void>
    await new Promise((r) => setTimeout(r, 2000));
    await lcd.scrollStop();                                           // Stop scrolling, () → Promise<void>

    // SSD1309 additions: windowed scroll, content scroll, GPIO and command lock.
    await lcd.setScrollHorizontal(false, 0, 7, 7, 8, 120);            // Set horizontal scroll, (right, startPage, endPage, interval 0..7, startCol=0, endCol=127) → Promise<void>
                                                                      // interval index 7 = 1 frame per step
    await lcd.scrollStart();                                          // Start scrolling, () → Promise<void>
    await new Promise((r) => setTimeout(r, 2000));
    await lcd.scrollStop();                                           // Stop scrolling, () → Promise<void>
    await lcd.scrollContent(false, 2, 5, 8, 120);                     // Scroll RAM content one column, (right, startPage, endPage, startCol, endCol) → Promise<void>
                                                                      // moves the window content one column and waits 20 ms; the caller then writes the incoming column
    await lcd.setGpio(3);                                             // Set GPIO pin, (mode 0..3) → Promise<void>
                                                                      // 0 HiZ input off, 1 HiZ input on, 2 output low (reset), 3 output high
    await lcd.setGpio(2);                                             // Set GPIO pin, (mode 0..3) → Promise<void>
    await lcd.setCommandLock(true);                                   // Lock the command interface, (lock) → Promise<void>
                                                                      // 0xFD 0x16: every command except the unlock is ignored
    await lcd.setCommandLock(false);                                  // Lock the command interface, (lock) → Promise<void>
                                                                      // 0xFD 0x12

    // SSD1309 additions: windowed scroll, content scroll, GPIO and command lock.
    await lcd.setScrollHorizontal(false, 0, 7, 7, 8, 120);            // Set horizontal scroll, (right, startPage, endPage, interval 0..7, startCol=0, endCol=127) → Promise<void>
                                                                      // only columns 8..120 scroll; the interval table is 5, 64, 128, 256, 2, 3, 4, 1 frames
    await lcd.scrollStart();                                          // Start scrolling, () → Promise<void>
    await new Promise((r) => setTimeout(r, 2000));
    await lcd.scrollStop();                                           // Stop scrolling, () → Promise<void>
    await lcd.scrollContent(false, 2, 5, 8, 120);                     // Scroll RAM content one column, (right, startPage, endPage, startCol, endCol) → Promise<void>
                                                                      // moves the window content one column and waits 20 ms; the caller then writes the incoming column
    await lcd.setGpio(3);                                             // Set GPIO pin, (mode 0..3) → Promise<void>
                                                                      // 0 HiZ input off, 1 HiZ input on, 2 output low (reset), 3 output high
    await lcd.setGpio(2);                                             // Set GPIO pin, (mode 0..3) → Promise<void>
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
