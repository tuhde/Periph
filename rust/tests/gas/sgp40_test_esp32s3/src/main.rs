//! SGP40 hardware-in-loop test for ESP32-S3.
//! Wiring: GPIO1 -> SDA, GPIO2 -> SCL; address 0x59.
#![no_std]
#![no_main]

use esp_backtrace as _;
use esp_bootloader_esp_idf::esp_app_desc;
use embedded_hal::delay::DelayNs;
use esp_hal::delay::Delay;
use esp_hal::i2c::master::{Config, I2c};
use esp_hal::main;
use esp_hal::time::Rate;
use periph::chips::gas::sgp40;
use periph::chips::gas::Sgp40Full;

esp_app_desc!();

#[main]
fn main() -> ! {
    let peripherals = esp_hal::init(esp_hal::Config::default());

    let i2c = I2c::new(peripherals.I2C0, Config::default().with_frequency(Rate::from_khz(100)))
        .unwrap()
        .with_sda(peripherals.GPIO1)
        .with_scl(peripherals.GPIO2);
    let mut delay = Delay::new();
    macro_rules! sleep_ms { ($n:expr) => { delay.delay_ms($n) }; }
    let mut chip = Sgp40Full::new(i2c, Delay::new(), sgp40::ADDRESS);

    esp_println::println!("SGP40 test started");

    let mut passed = 0i32;
    let mut failed = 0i32;

    macro_rules! check_true {
        ($cond:expr, $label:expr) => {
            if $cond { esp_println::println!("PASS {}", $label); passed += 1; }
            else      { esp_println::println!("FAIL {}", $label); failed += 1; }
        };
    }

    chip.init().expect("init");
    check_true!(chip.serial_number().map(|v| v != 0 && v < (1u64 << 48)).unwrap_or(false), "serial_number");
    check_true!(chip.self_test().unwrap_or(false), "self_test");
    check_true!(chip.read().map(|m| m.voc_raw > 0 && m.voc_raw < 0xFFFF && m.voc_index == 0).unwrap_or(false), "read");
    sleep_ms!(1000);
    check_true!(chip.read_raw().map(|v| v > 0 && v < 0xFFFF).unwrap_or(false), "read_raw");
    sleep_ms!(1000);
    check_true!(chip.read_raw_compensated(45.0, 22.5).map(|v| v > 0 && v < 0xFFFF).unwrap_or(false), "read_raw_compensated");
    sleep_ms!(1000);
    check_true!(chip.read_voc_index().map(|v| (0..=500).contains(&v)).unwrap_or(false), "read_voc_index");
    chip.set_compensation(45.0, 22.5);
    sleep_ms!(1000);
    check_true!(chip.read().map(|m| m.voc_raw > 0).unwrap_or(false), "set_compensation");
    chip.clear_compensation();
    chip.reset_algorithm();
    check_true!(chip.read_voc_index().map(|v| v == 0).unwrap_or(false), "reset_algorithm");
    sleep_ms!(1000);
    let serial = chip.serial_number().unwrap_or(0);
    check_true!(chip.read_word(0x3682).map(|w| w as u64 == serial >> 32).unwrap_or(false), "read_word");
    check_true!(chip.write_command(0x260F, &[0x80, 0x00, 0x66, 0x66]).is_ok(), "write_command");
    sleep_ms!(50);
    check_true!(chip.heater_off().is_ok(), "heater_off");
    sleep_ms!(1000);
    check_true!(chip.read_raw().map(|v| v > 0 && v < 0xFFFF).unwrap_or(false), "after_heater_off");
    sleep_ms!(10);

    esp_println::println!("===DONE: {} passed, {} failed===", passed, failed);
    loop {
        sleep_ms!(1000);
    }
}
