//! PCF8577C hardware test — ESP32-S3 (esp-hal), I2C0 on GPIO1 (SDA) / GPIO2 (SCL).
//!
//! The PCF8577C cannot be read back: every command is checked for an I²C
//! acknowledge and the panel shows each step for visual inspection. Ends with
//! the standard `===DONE: N passed, M failed===` line.
#![no_std]
#![no_main]

use esp_backtrace as _;
use esp_bootloader_esp_idf::esp_app_desc;
use esp_hal::delay::Delay;
use esp_hal::i2c::master::{Config, I2c};
use esp_hal::time::Rate;
use esp_println::println;
use periph::chips::display::{Pcf8577cFull, Pcf8577cMinimal, PCF8577C_I2C_ADDRESS};

esp_app_desc!();

const ADDR: u8 = PCF8577C_I2C_ADDRESS;

#[esp_hal::main]
fn main() -> ! {
    let peripherals = esp_hal::init(esp_hal::Config::default());
    Delay::new().delay_millis(1); // >= 1 ms after power-on before the first transfer
    let i2c = I2c::new(peripherals.I2C0, Config::default().with_frequency(Rate::from_khz(100)))
        .unwrap()
        .with_sda(peripherals.GPIO1)
        .with_scl(peripherals.GPIO2);

    let mut passed = 0u32;
    let mut failed = 0u32;
    macro_rules! check {
        ($cond:expr, $label:expr) => {
            if $cond {
                println!("PASS {}", $label);
                passed += 1;
            } else {
                println!("FAIL {}", $label);
                failed += 1;
            }
        };
    }
    macro_rules! done {
        () => {{
            println!("===DONE: {} passed, {} failed===", passed, failed);
            loop {}
        }};
    }

    // The PCF8577C is write-only: every check confirms the chip acknowledges the
    // transaction; the panel shows each step for visual inspection.
    let i2c = match Pcf8577cMinimal::new(i2c, ADDR) {
        Ok(mut lcd) => {
            check!(true, "init");
            check!(lcd.write_segments(0x0000_FFFF).is_ok(), "write_segments");
            let ok = (1..=32u8).all(|s| lcd.set_segment(s, true).is_ok());
            check!(ok, "set_segment");
            check!(lcd.write_raw(&[0x55, 0x2A, 0x55, 0x2A]).is_ok(), "write_raw");
            check!(lcd.clear().is_ok(), "clear");
            lcd.release()
        }
        Err(_) => {
            check!(false, "init");
            done!();
        }
    };

    match Pcf8577cFull::new(i2c, ADDR) {
        Ok(mut full) => {
            check!(true, "full_init");
            check!(full.write_bank(1, 0x5555_5555).is_ok(), "write_bank");
            check!(full.show_bank(1).is_ok() && full.show_bank(0).is_ok(), "show_bank");
            check!(full.set_mode(true).is_ok(), "set_mode_duplex");
            check!(full.write_duplex(0x0000_FFFF, 0xFFFF_0000).is_ok(), "write_duplex");
            check!(full.set_segment_duplex(1, 2, true).is_ok(), "set_segment_duplex");
            check!(full.set_mode(false).is_ok(), "set_mode_direct");
            check!(full.set_subaddress(0).is_ok(), "set_subaddress");
            check!(full.write_raw_at(0, &[0x0F, 0x00, 0x70, 0x00]).is_ok(), "write_raw_at");
            check!(full.output_expander(0x0000_000F).is_ok(), "output_expander");
            check!(full.write_duplex(0, 0).is_ok() && full.clear().is_ok(), "restore");
        }
        Err(_) => check!(false, "full_init"),
    }

    println!("===DONE: {} passed, {} failed===", passed, failed);
    loop {}
}
