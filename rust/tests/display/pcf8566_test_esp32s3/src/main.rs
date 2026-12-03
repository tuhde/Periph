//! PCF8566 hardware test — ESP32-S3 (esp-hal), I2C0 on GPIO1 (SDA) / GPIO2 (SCL).
//!
//! The PCF8566 cannot be read back: every command is checked for an I²C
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
use periph::chips::display::{
    Pcf8566Full, Pcf8566Minimal, PCF8566_BIAS_1_2, PCF8566_BIAS_1_3, PCF8566_BLINK_1_HZ, PCF8566_BLINK_2_HZ,
    PCF8566_BLINK_OFF, PCF8566_I2C_ADDRESS, PCF8566_SEG_DP, PCF8566_SEVEN_SEG,
};

esp_app_desc!();

const ADDR: u8 = PCF8566_I2C_ADDRESS;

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

    // The PCF8566 is write-only: every check confirms the chip acknowledges the
    // transaction; the panel shows each step for visual inspection.
    let i2c = match Pcf8566Minimal::new(i2c, ADDR) {
        Ok(mut lcd) => {
            check!(true, "init");
            let ok = (0..12u8).all(|p| lcd.set_digit_7seg(p, PCF8566_SEVEN_SEG[(p % 10) as usize]).is_ok());
            check!(ok, "set_digit_7seg");
            check!(lcd.write_raw(0, &[PCF8566_SEVEN_SEG[8] | PCF8566_SEG_DP; 12]).is_ok(), "write_raw");
            check!(lcd.clear().is_ok(), "clear");
            lcd.release()
        }
        Err(_) => {
            check!(false, "init");
            done!();
        }
    };

    match Pcf8566Full::new(i2c, ADDR) {
        Ok(mut full) => {
            check!(true, "full_init");
            check!(full.columns_per_byte() == 2, "columns_per_byte_default");
            check!(full.disable().is_ok() && full.enable().is_ok(), "disable_enable");
            check!(
                full.set_blink(PCF8566_BLINK_2_HZ, false).is_ok() && full.set_blink(PCF8566_BLINK_OFF, false).is_ok(),
                "set_blink"
            );
            check!(full.set_power_saving(true).is_ok() && full.set_power_saving(false).is_ok(), "set_power_saving");
            check!(full.set_mode(1, PCF8566_BIAS_1_2).is_ok(), "set_mode_static");
            check!(full.columns_per_byte() == 8, "columns_per_byte_static");
            check!(full.set_bank(1, 1).is_ok() && full.set_bank(0, 0).is_ok(), "set_bank");
            check!(
                full.set_blink(PCF8566_BLINK_1_HZ, true).is_ok() && full.set_blink(PCF8566_BLINK_OFF, false).is_ok(),
                "set_blink_alternate"
            );
            check!(full.device_select(0).is_ok(), "device_select");
            check!(full.set_mode(4, PCF8566_BIAS_1_3).is_ok() && full.clear().is_ok(), "restore_1_4");
        }
        Err(_) => check!(false, "full_init"),
    }

    println!("===DONE: {} passed, {} failed===", passed, failed);
    loop {}
}
