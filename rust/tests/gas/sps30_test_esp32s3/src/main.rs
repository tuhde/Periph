//! SPS30 hardware-in-loop test for ESP32-S3.
//! Wiring: GPIO1 -> SDA, GPIO2 -> SCL; address 0x69.
#![no_std]
#![no_main]

use esp_backtrace as _;
use esp_bootloader_esp_idf::esp_app_desc;
use embedded_hal::delay::DelayNs;
use esp_hal::delay::Delay;
use esp_hal::i2c::master::{Config, I2c};
use esp_hal::main;
use esp_hal::time::Rate;
use periph::chips::gas::sps30;
use periph::chips::gas::Sps30Full;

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
    let mut chip = Sps30Full::new(i2c, Delay::new(), sps30::ADDRESS);

    esp_println::println!("SPS30 test started");

    let mut passed = 0i32;
    let mut failed = 0i32;

    macro_rules! check_true {
        ($cond:expr, $label:expr) => {
            if $cond { esp_println::println!("PASS {}", $label); passed += 1; }
            else      { esp_println::println!("FAIL {}", $label); failed += 1; }
        };
    }

    chip.init().expect("init");
    check_true!(chip.article_code().map(|s| !s.as_str().is_empty()).unwrap_or(false), "article_code");
    check_true!(chip.serial_number().map(|s| !s.as_str().is_empty()).unwrap_or(false), "serial_number");
    check_true!(chip.get_cleaning_interval().is_ok(), "get_cleaning_interval");
    let m = chip.read();
    check_true!(m.as_ref().map(|m| m.pm1_0 >= 0.0 && m.pm10 <= 1000.0).unwrap_or(false), "read");
    check_true!(m.map(|m| m.pm1_0 <= m.pm2_5 && m.pm2_5 <= m.pm4_0 && m.pm4_0 <= m.pm10).unwrap_or(false), "read_order");
    check_true!(chip.read_all().map(|a| (0.0..=10.0).contains(&a.typical_size_um)).unwrap_or(false), "read_all");
    check_true!(chip.read_number_concentration().map(|n| n.nc0_5 >= 0.0 && n.nc0_5 <= n.nc1_0 && n.nc1_0 <= n.nc10 && n.nc10 <= 3000.0).unwrap_or(false), "read_number_concentration");
    check_true!(chip.data_ready().map(|r| !r).unwrap_or(false), "data_ready_after_read");
    sleep_ms!(1500);
    check_true!(chip.data_ready().unwrap_or(false), "data_ready");
    check_true!(chip.read_word(0x0202).is_ok(), "read_word");
    check_true!(chip.stop().is_ok(), "stop");
    sleep_ms!(1500);
    check_true!(chip.data_ready().map(|r| !r).unwrap_or(false), "stopped");
    check_true!(chip.write_command(0x0010, &[0x03, 0x00]).is_ok(), "write_command");
    check_true!(chip.read().is_ok(), "read_after_write_command");
    check_true!(chip.reset().is_ok(), "reset");
    check_true!(chip.start().is_ok(), "start");
    check_true!(chip.read().is_ok(), "read_after_reset");
    check_true!(chip.stop().is_ok(), "stop_end");

    esp_println::println!("===DONE: {} passed, {} failed===", passed, failed);
    loop {
        sleep_ms!(1000);
    }
}
