//! PCF8577C complete example — Linux host.
//!
//! Calls every PCF8577CFull method once.

use linux_embedded_hal::I2cdev;
use periph::chips::display::{Pcf8577cFull, PCF8577C_I2C_ADDRESS};
use std::thread::sleep;
use std::time::Duration;

fn main() {
    let bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let i2c = I2cdev::new(format!("/dev/i2c-{}", bus)).expect("open i2c bus");
    let ms = |n: u64| sleep(Duration::from_millis(n));

    let mut lcd = Pcf8577cFull::new(i2c, PCF8577C_I2C_ADDRESS).expect("init PCF8577C"); // Create PCF8577C driver, (i2c, addr=0x3A) → Result<Pcf8577cFull>
                                                                          // direct drive, bank A, all 32 segments off
    lcd.write_segments(0x0000FFFF).unwrap();  // Write all segments, (bits 32-bit mask) → Result<()>
                                              // S1–S16 on, S17–S32 off, one transaction
    ms(1000);
    lcd.set_segment(1, false).unwrap();     // Set segment, (segment 1–32, on=true) → Result<()>
                                            // S1 off, the shadow copy keeps the other 15
    lcd.set_segment(32, true).unwrap();     // Set segment, (segment 1–32, on=true) → Result<()>
                                            // S32 on
    ms(1000);
    lcd.write_raw(&[0x7F, 0x00, 0x70, 0x00]).unwrap();  // Write raw bank-A bytes, (data 1–4 bytes) → Result<()>
                                                        // registers 0–3: S1–S7, none, S21–S23, none
    ms(1000);
    lcd.clear().unwrap();                   // Clear display, () → Result<()>
                                            // all 32 segments off
    lcd.write_bank(1, 0x55555555).unwrap();  // Load a display memory, (bank 0/1, bits 32-bit mask) → Result<()>
                                             // fills bank B while bank A stays displayed
    lcd.show_bank(1).unwrap();              // Display a bank, (bank 0/1) → Result<()>
                                            // control byte only: flips to bank B, data untouched
    ms(1000);
    lcd.show_bank(0).unwrap();              // Display a bank, (bank 0/1) → Result<()>
                                            // back to bank A (blank)
    lcd.set_mode(true).unwrap();            // Select drive mode, (duplex) → Result<()>
                                            // duplex: 64 segments on BP1 + BP2
    lcd.write_duplex(0x0000FFFF, 0x7FFF0000).unwrap();  // Write both backplanes, (bp1 mask, bp2 mask) → Result<()>
                                                        // one 8-byte transaction, SBV advances by 1
    lcd.set_segment_duplex(1, 2, true).unwrap();  // Set duplex segment, (segment 1–32, backplane 1/2, on=true) → Result<()>
                                                  // S1 on BP2
    ms(1000);
    lcd.set_mode(false).unwrap();           // Select drive mode, (duplex) → Result<()>
                                            // back to direct drive
    lcd.set_subaddress(0).unwrap();         // Select cascade device, (subaddress 0–7) → Result<()>
                                            // V5:V3 of the next control bytes; no bus access
    lcd.write_raw_at(0, &[0x0F, 0x00, 0x70, 0x00]).unwrap();  // Write at a segment byte vector, (sbv 0–63, data) → Result<()>
                                                              // SBV 0 = device 0, register 0; +2 per byte in direct drive
    lcd.output_expander(0x0000000F).unwrap();  // Use outputs as expander, (bits 32-bit mask) → Result<()>
                                               // S1–S4 driven, same as write_segments
    ms(1000);
    lcd.clear().unwrap();                   // Clear display, () → Result<()>
                                            // all 32 segments off
}
