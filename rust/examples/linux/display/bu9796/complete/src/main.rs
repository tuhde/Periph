// Complete example: exercise every method of Bu9796Full — shadow-RAM
// segments, raw display data, contrast, duty, frame frequency, inversion,
// all-pixel mode, register read-back, software reset and display on/off.

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::display::{AllPixels, Bu9796Full, BU9796_I2C_ADDRESS};

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut lcd = Bu9796Full::new(dev, Delay, BU9796_I2C_ADDRESS);          // Create BU9796 Full driver, (i2c, delay, addr=0x3E)
    lcd.init().expect("init");                                              // Run start sequence, () → ()
    // reset, 80 Hz, EVR 0, 1/8 duty, RAM cleared, display on

    lcd.set_segment(3, 5, true).unwrap();                                   // Set one segment, (seg 0–14, com 0–7, on) → ()
    // updates the shadow RAM and writes that column
    println!("pixel 3/5: {}", lcd.get_pixel(3, 5).unwrap());                // Read shadow pixel, (seg 0–14, com 0–7) → bool
    // no bus access
    lcd.write_raw(0, &[0xFF, 0x81, 0x42]).unwrap();                         // Write display data, (address 0–14, data) → ()
    // bit n = COMn; also copied into the shadow RAM
    lcd.update().unwrap();                                                  // Write whole shadow RAM, () → ()
    // one transaction of 15 bytes
    lcd.clear().unwrap();                                                   // Clear all segments, () → ()
    lcd.set_contrast(10).unwrap();                                          // Set EVR, (evr 0–31) → ()
    // V0 = 0.75 × VLCD at EVR 10
    lcd.set_duty(true).unwrap();                                            // Set duty, (duty8) → ()
    // true = 1/8 duty + 1/4 bias, false = 1/4 duty + 1/3 bias
    lcd.set_frame_rate(71).unwrap();                                        // Set frame frequency, (hz 80/71/64/50/233/197/160/122) → ()
    // DISCTL plus the MODESET 200 Hz-mode bit
    lcd.set_inversion(true).unwrap();                                       // Set drive waveform, (line) → ()
    // true = line inversion, false = frame inversion
    lcd.all_pixels(AllPixels::On).unwrap();                                 // All-pixel mode, (AllPixels::Normal/On/Off) → ()
    lcd.all_pixels(AllPixels::Normal).unwrap();                             // All-pixel mode, (AllPixels::Normal/On/Off) → ()
    // back to showing the RAM
    println!("REG1: 0x{:02X}", lcd.read_register(1).unwrap());              // Read register, (which 1–2) → u8
    println!("REG2: 0x{:02X}", lcd.read_register(2).unwrap());              // Read register, (which 1–2) → u8
    // REG2 bit 2 = display on
    lcd.software_reset().unwrap();                                          // Software reset, () → ()
    // display off, defaults restored, RAM kept
    lcd.update().unwrap();                                                  // Write whole shadow RAM, () → ()
    lcd.display_on().unwrap();                                              // Display on, () → ()
    // waits two frames before returning
    lcd.display_off().unwrap();                                             // Display off, () → ()
    println!("done");
}
