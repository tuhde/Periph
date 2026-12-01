// Segment tester: lights every segment one by one (all SEG × COM, 100 ms
// each), flashes all pixels on and off, sweeps the contrast through EVR
// 0–31, steps through the 80/71/64/50 Hz frame rates, toggles line/frame
// inversion, prints REG1 and REG2 after each change and finishes with the
// display off.

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::display::{AllPixels, Bu9796Full, BU9796_COMMONS, BU9796_I2C_ADDRESS, BU9796_SEGMENTS};
use std::thread::sleep;
use std::time::Duration;

fn show_registers(lcd: &mut Bu9796Full<I2cdev, Delay>, label: &str) {
    let reg1 = lcd.read_register(1).unwrap();                               // Read register, (which 1–2) → u8
    let reg2 = lcd.read_register(2).unwrap();                               // Read register, (which 1–2) → u8
    println!("{:<16} REG1=0x{:02X} REG2=0x{:02X}", label, reg1, reg2);
}

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut lcd = Bu9796Full::new(dev, Delay, BU9796_I2C_ADDRESS);          // Create BU9796 Full driver, (i2c, delay, addr=0x3E)
    lcd.init().expect("init");                                              // Run start sequence, () → ()

    // --- Walk every segment ---
    // Each SEG × COM crossing is one bit of the 15-byte RAM; lighting them one
    // at a time shows which glass segment hangs on which driver pin.
    for seg in 0..BU9796_SEGMENTS as u8 {
        for com in 0..BU9796_COMMONS {
            lcd.set_segment(seg, com, true).unwrap();                       // Set one segment, (seg 0–14, com 0–7, on) → ()
            sleep(Duration::from_millis(100));
            lcd.set_segment(seg, com, false).unwrap();                      // Clear one segment, (seg 0–14, com 0–7, on) → ()
        }
    }
    show_registers(&mut lcd, "after walk");

    // --- All pixels on / off ---
    // APCTL overrides the RAM without touching it.
    lcd.all_pixels(AllPixels::On).unwrap();                                 // All-pixel mode, (AllPixels::Normal/On/Off) → ()
    sleep(Duration::from_secs(1));
    lcd.all_pixels(AllPixels::Off).unwrap();                                // All-pixel mode, (AllPixels::Normal/On/Off) → ()
    sleep(Duration::from_secs(1));
    lcd.all_pixels(AllPixels::On).unwrap();                                 // All-pixel mode, (AllPixels::Normal/On/Off) → ()
    show_registers(&mut lcd, "all pixels on");

    // --- Contrast sweep ---
    // EVR 0 drives V0 = VLCD; each step lowers V0 towards 0.49 × VLCD.
    for evr in 0..32 {
        lcd.set_contrast(evr).unwrap();                                     // Set EVR, (evr 0–31) → ()
        sleep(Duration::from_millis(100));
    }
    lcd.set_contrast(0).unwrap();                                           // Set EVR, (evr 0–31) → ()
    show_registers(&mut lcd, "contrast 0");

    // --- Frame frequencies ---
    // Lower frame rates save power but may flicker.
    for hz in [80u16, 71, 64, 50] {
        lcd.set_frame_rate(hz).unwrap();                                    // Set frame frequency, (hz 80/71/64/50/233/197/160/122) → ()
        sleep(Duration::from_secs(1));
        show_registers(&mut lcd, &format!("{} Hz", hz));
    }
    lcd.set_frame_rate(80).unwrap();                                        // Set frame frequency, (hz 80/71/64/50/233/197/160/122) → ()

    // --- Inversion mode ---
    lcd.set_inversion(true).unwrap();                                       // Set drive waveform, (line) → ()
    show_registers(&mut lcd, "line inversion");
    sleep(Duration::from_secs(1));
    lcd.set_inversion(false).unwrap();                                      // Set drive waveform, (line) → ()
    show_registers(&mut lcd, "frame inversion");

    lcd.all_pixels(AllPixels::Normal).unwrap();                             // All-pixel mode, (AllPixels::Normal/On/Off) → ()
    lcd.display_off().unwrap();                                             // Display off, () → ()
    show_registers(&mut lcd, "display off");
}
