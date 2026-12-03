//! PCF8566 demo example — Linux host.
//!
//! Digital clock: HH.MM.SS on six 7-segment digits once per second, 1 Hz
//! blinking after a simulated "set" press, alternate-bank blinking in static
//! mode, then power-saving, disable and clear.

use linux_embedded_hal::I2cdev;
use periph::chips::display::{Pcf8566Full, PCF8566_BIAS_1_2, PCF8566_BLINK_1_HZ, PCF8566_BLINK_OFF, PCF8566_I2C_ADDRESS, PCF8566_SEG_DP, PCF8566_SEVEN_SEG};
use std::thread::sleep;
use std::time::Duration;

fn main() {
    let bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let i2c = I2cdev::new(format!("/dev/i2c-{}", bus)).expect("open i2c bus");
    let ms = |n: u64| sleep(Duration::from_millis(n));

    let mut lcd = Pcf8566Full::new(i2c, PCF8566_I2C_ADDRESS).expect("init PCF8566"); // Create PCF8566 driver, (i2c, addr=0x3E) → Result<Pcf8566Full>

    let show_time = |lcd: &mut Pcf8566Full<_>| {
        let secs = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).unwrap().as_secs(); // UTC
        let hms = [(secs / 3600) % 24, (secs / 60) % 60, secs % 60];
        let mut data = [0u8; 6];
        for (i, v) in hms.iter().enumerate() {
            data[2 * i] = PCF8566_SEVEN_SEG[(v / 10) as usize];
            data[2 * i + 1] = PCF8566_SEVEN_SEG[(v % 10) as usize];
            if i < 2 {
                data[2 * i + 1] |= PCF8566_SEG_DP; // decimal points as separators
            }
        }
        lcd.write_raw(0, &data).unwrap(); // Write raw display data, (address 0–23, data) → Result<()>
        println!("{:02}.{:02}.{:02}", hms[0], hms[1], hms[2]);
    };

    // --- Clock: HH.MM.SS once per second ---
    // Six digits in 1:4 mode take one byte each (two RAM columns per digit), so
    // one write_raw() from address 0 updates the whole time in one transaction.
    for _ in 0..10 {
        show_time(&mut lcd);
        ms(1000);
    }

    // --- "Set" pressed: blink at 1 Hz while the time is being set ---
    // The chip blinks by itself; the host keeps updating the RAM as before.
    lcd.set_blink(PCF8566_BLINK_1_HZ, false).unwrap(); // Set blinking, (frequency 0–3, alternate_bank) → Result<()>
    for _ in 0..5 {
        show_time(&mut lcd);
        ms(1000);
    }
    lcd.set_blink(PCF8566_BLINK_OFF, false).unwrap(); // Set blinking, (frequency 0–3, alternate_bank) → Result<()>

    // --- Alternate-bank blinking in static mode ---
    // In static mode only RAM bit 0 drives BP0, so bank 1 (bit 2) is free for a
    // second image; with alternate-bank blinking the chip swaps the two banks
    // at the blink rate. Each byte covers eight segment outputs.
    lcd.set_mode(1, PCF8566_BIAS_1_2).unwrap(); // Set drive mode, (backplanes 1–4, bias 0–1) → Result<()>
    println!("columns per byte: {}", lcd.columns_per_byte()); // Columns per data byte, () → u8
    lcd.set_bank(0, 0).unwrap(); // Select RAM banks, (input_bank 0/1, output_bank 0/1) → Result<()>
    lcd.write_raw(0, &[0x55, 0x55, 0x55]).unwrap(); // Write raw display data, (address 0–23, data) → Result<()>
    lcd.set_bank(1, 0).unwrap(); // Select RAM banks, (input_bank 0/1, output_bank 0/1) → Result<()>
    lcd.write_raw(0, &[0xAA, 0xAA, 0xAA]).unwrap(); // Write raw display data, (address 0–23, data) → Result<()>
    lcd.set_blink(PCF8566_BLINK_1_HZ, true).unwrap(); // Set blinking, (frequency 0–3, alternate_bank) → Result<()>
    ms(5000);

    // --- Shut down: power-saving, blank, clear ---
    // Power-saving needs the slower 21–48 kHz clock; then the display is blanked
    // and the RAM cleared, leaving the chip ready for the next start.
    lcd.set_blink(PCF8566_BLINK_OFF, false).unwrap(); // Set blinking, (frequency 0–3, alternate_bank) → Result<()>
    lcd.set_bank(0, 0).unwrap(); // Select RAM banks, (input_bank 0/1, output_bank 0/1) → Result<()>
    lcd.set_power_saving(true).unwrap(); // Set power-saving mode, (on) → Result<()>
    lcd.disable().unwrap(); // Disable the display, () → Result<()>
    lcd.clear().unwrap(); // Clear the display RAM, () → Result<()>
    println!("done");
}
