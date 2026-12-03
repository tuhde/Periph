//! PCF8566 complete example — Linux host.
//!
//! Calls every `Pcf8566Full` method once.

use linux_embedded_hal::I2cdev;
use periph::chips::display::{Pcf8566Full, PCF8566_BIAS_1_2, PCF8566_BIAS_1_3, PCF8566_BLINK_2_HZ, PCF8566_BLINK_OFF, PCF8566_I2C_ADDRESS, PCF8566_SEG_DP, PCF8566_SEVEN_SEG};
use std::thread::sleep;
use std::time::Duration;

fn main() {
    let bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let i2c = I2cdev::new(format!("/dev/i2c-{}", bus)).expect("open i2c bus");
    let ms = |n: u64| sleep(Duration::from_millis(n));

    let seg = PCF8566_SEVEN_SEG;
    let mut lcd = Pcf8566Full::new(i2c, PCF8566_I2C_ADDRESS).expect("init PCF8566"); // Create PCF8566 driver, (i2c, addr=0x3E) → Result<Pcf8566Full>
                                                                                       // 1:4 mux, 1/3 bias, display on, RAM cleared
    lcd.set_digit_7seg(0, seg[1] | PCF8566_SEG_DP).unwrap(); // Write one digit, (position 0–11, segments) → Result<()>
                                                              // "1." at RAM column 0 (two columns per digit)
    lcd.write_raw(2, &[seg[2], seg[3]]).unwrap(); // Write raw display data, (address 0–23, data) → Result<()>
                                                   // "23" at columns 2–5, one byte per digit in 1:4 mode
    ms(1000);
    lcd.disable().unwrap(); // Disable the display, () → Result<()>
                            // blanks the panel, RAM is kept
    ms(1000);
    lcd.enable().unwrap(); // Enable the display, () → Result<()>
                           // shows the RAM contents again
    lcd.set_blink(PCF8566_BLINK_2_HZ, false).unwrap(); // Set blinking, (frequency 0–3, alternate_bank) → Result<()>
                                                        // blinks the whole display at about 2 Hz
    ms(2000);
    lcd.set_blink(PCF8566_BLINK_OFF, false).unwrap(); // Set blinking, (frequency 0–3, alternate_bank) → Result<()>
                                                       // stops blinking
    lcd.set_power_saving(true).unwrap(); // Set power-saving mode, (on) → Result<()>
                                         // LP = 1: lower current, needs the slower clock
    lcd.set_power_saving(false).unwrap(); // Set power-saving mode, (on) → Result<()>
                                          // back to normal mode
    lcd.device_select(0).unwrap(); // Select device, (subaddress 0–7) → Result<()>
                                   // subaddress counter for cascaded drivers
    lcd.set_mode(1, PCF8566_BIAS_1_2).unwrap(); // Set drive mode, (backplanes 1–4, bias 0–1) → Result<()>
                                                 // static drive, 1/2 bias; E and LP are kept
    println!("columns per byte: {}", lcd.columns_per_byte()); // Columns per data byte, () → u8
                                                              // 8 in static mode
    lcd.set_bank(1, 0).unwrap(); // Select RAM banks, (input_bank 0/1, output_bank 0/1) → Result<()>
                                 // write to bank 1 while bank 0 stays displayed
    lcd.set_bank(0, 0).unwrap(); // Select RAM banks, (input_bank 0/1, output_bank 0/1) → Result<()>
                                 // write to and display bank 0
    lcd.set_mode(4, PCF8566_BIAS_1_3).unwrap(); // Set drive mode, (backplanes 1–4, bias 0–1) → Result<()>
                                                 // back to 1:4 multiplex, 1/3 bias
    lcd.clear().unwrap(); // Clear the display RAM, () → Result<()>
                          // zero bytes over all 24 columns
}
