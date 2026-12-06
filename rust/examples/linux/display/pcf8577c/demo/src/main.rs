//! PCF8577C demo example — Linux host.
//!
//! Segment walk with bank flip: lights S1…S32 one at a time, prepares a second image in bank B and
//! flips between the banks every 500 ms, then walks S1…S32 on both backplanes in duplex mode and clears the display.

use linux_embedded_hal::I2cdev;
use periph::chips::display::{Pcf8577cFull, PCF8577C_I2C_ADDRESS};
use std::thread::sleep;
use std::time::Duration;

fn main() {
    let bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let i2c = I2cdev::new(format!("/dev/i2c-{}", bus)).expect("open i2c bus");
    let ms = |n: u64| sleep(Duration::from_millis(n));

    let mut lcd = Pcf8577cFull::new(i2c, PCF8577C_I2C_ADDRESS).expect("init PCF8577C"); // Create PCF8577C driver, (i2c, addr=0x3A) → Result<Pcf8577cFull>

    // --- Segment walk: light S1…S32 one at a time ---
    // Each single-segment update changes the shadow copy and sends one 5-byte transaction.
    for s in 1..=32u8 {
        lcd.set_segment(s, true).unwrap();  // Set segment, (segment 1–32, on=true) → Result<()>
        ms(50);
    }
    lcd.clear().unwrap();                   // Clear display, () → Result<()>

    // --- Two images, flipped with the BANK bit ---
    // Direct drive keeps two complete images (bank A = even, bank B = odd registers).
    // Loading a bank does not change what is shown; flipping to it sends only the
    // control byte, so the flip costs a single byte on the bus.
    lcd.write_segments(0x55555555).unwrap();  // Write all segments, (bits 32-bit mask) → Result<()>
    lcd.write_bank(1, 0x2AAAAAAA).unwrap();  // Load a display memory, (bank 0/1, bits 32-bit mask) → Result<()>
    for i in 0..=5u8 {
        lcd.show_bank(i % 2).unwrap();      // Display a bank, (bank 0/1) → Result<()>
        ms(500);
    }
    lcd.show_bank(0).unwrap();              // Display a bank, (bank 0/1) → Result<()>
    lcd.clear().unwrap();                   // Clear display, () → Result<()>

    // --- Duplex: walk S1…S32 on BP1, then on BP2 ---
    // Duplex drive doubles the capacity to 64 segments; even registers drive BP1, odd BP2.
    // The register layout is the same, so the data written above is still in place.
    lcd.set_mode(true).unwrap();            // Select drive mode, (duplex) → Result<()>
    for s in 1..=32u8 {
        lcd.set_segment_duplex(s, 1, true).unwrap();  // Set duplex segment, (segment 1–32, backplane 1/2, on=true) → Result<()>
        ms(50);
        lcd.set_segment_duplex(s, 1, false).unwrap();  // Set duplex segment, (segment 1–32, backplane 1/2, on=true) → Result<()>
    }
    for s in 1..=32u8 {
        lcd.set_segment_duplex(s, 2, true).unwrap();  // Set duplex segment, (segment 1–32, backplane 1/2, on=true) → Result<()>
        ms(50);
        lcd.set_segment_duplex(s, 2, false).unwrap();  // Set duplex segment, (segment 1–32, backplane 1/2, on=true) → Result<()>
    }

    // --- Finish: blank both backplanes, back to direct drive ---
    lcd.write_duplex(0, 0).unwrap();        // Write both backplanes, (bp1 mask, bp2 mask) → Result<()>
    lcd.set_mode(false).unwrap();           // Select drive mode, (duplex) → Result<()>
    lcd.clear().unwrap();                   // Clear display, () → Result<()>
}
