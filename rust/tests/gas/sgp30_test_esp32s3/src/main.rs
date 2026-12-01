//! SGP30 hardware-in-loop test for ESP32-S3.
//! Wiring: GPIO1 -> SDA, GPIO2 -> SCL; address 0x58.
#![no_std]
#![no_main]

use esp_backtrace as _;
use esp_bootloader_esp_idf::esp_app_desc;
use embedded_hal::delay::DelayNs;
use esp_hal::delay::Delay;
use esp_hal::i2c::master::{Config, I2c};
use esp_hal::main;
use esp_hal::time::Rate;
use periph::chips::gas::sgp30;
use periph::chips::gas::Sgp30Full;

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
    let mut chip = Sgp30Full::new(i2c, Delay::new(), sgp30::ADDRESS);

    esp_println::println!("SGP30 test started");

    let mut passed = 0i32;
    let mut failed = 0i32;

    macro_rules! check_true {
        ($cond:expr, $label:expr) => {
            if $cond { esp_println::println!("PASS {}", $label); passed += 1; }
            else      { esp_println::println!("FAIL {}", $label); failed += 1; }
        };
    }

    chip.init().expect("init");
    check_true!(chip.serial_id().map(|v| v != 0 && v < (1u64 << 48)).unwrap_or(false), "serial_id");
    check_true!(chip.feature_set().map(|v| v & 0xF000 == 0).unwrap_or(false), "feature_set");
    check_true!(chip.self_test().unwrap_or(false), "self_test");
    check_true!(chip.init_air_quality().is_ok(), "init_air_quality");
    check_true!(chip.read().map(|m| m.co2eq_ppm == 400 && m.tvoc_ppb == 0).unwrap_or(false), "read_init_phase");
    sleep_ms!(1000);
    check_true!(chip.read_co2eq().map(|v| (400..=60_000).contains(&v)).unwrap_or(false), "read_co2eq");
    sleep_ms!(1000);
    check_true!(chip.read_tvoc().map(|v| v <= 60_000).unwrap_or(false), "read_tvoc");
    check_true!(chip.read_raw().map(|(h2, eth)| h2 > 0 && h2 < 0xFFFF && eth > 0 && eth < 0xFFFF).unwrap_or(false), "read_raw");
    let baseline = chip.get_baseline();
    check_true!(baseline.is_ok(), "get_baseline");
    let (co2eq_base, tvoc_base) = baseline.unwrap_or((0, 0));
    check_true!(chip.set_baseline(co2eq_base, tvoc_base).is_ok() && chip.read().is_ok(), "set_baseline");
    check_true!(chip.set_humidity(11.57).is_ok(), "set_humidity");
    check_true!(chip.set_humidity_from_rh(50.0, 25.0).map(|ah| ah > 11.0 && ah < 12.0).unwrap_or(false), "set_humidity_from_rh");
    let features = chip.feature_set().ok();
    check_true!(chip.read_word(0x202F).ok() == features, "read_word");
    check_true!(chip.write_command(0x2061, &[0x0B, 0x92]).is_ok() && chip.read().is_ok(), "write_command");
    sleep_ms!(10);

    esp_println::println!("===DONE: {} passed, {} failed===", passed, failed);
    loop {
        sleep_ms!(1000);
    }
}
