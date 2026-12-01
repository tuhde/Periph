#![no_std]
#![no_main]

use esp_backtrace as _;
use esp_bootloader_esp_idf::esp_app_desc;
use esp_hal::delay::Delay;
use esp_hal::i2c::master::{Config, I2c};
use esp_hal::main;
use esp_println::println;
use periph::chips::light::Veml7700Full;

esp_app_desc!();

macro_rules! check_true {
    ($cond:expr, $label:expr, $passed:expr, $failed:expr) => {
        if $cond { println!("PASS {}", $label); $passed += 1; }
        else      { println!("FAIL {}", $label); $failed += 1; }
    };
}

const ADDR: u8 = 0x10;

#[main]
fn main() -> ! {
    let peripherals = esp_hal::init(esp_hal::Config::default());
    let delay = Delay::new();

    let mut passed = 0i32;
    let mut failed = 0i32;

    let i2c = I2c::new(peripherals.I2C0, Config::default())
        .expect("i2c config")
        .with_sda(peripherals.GPIO1)
        .with_scl(peripherals.GPIO2);
    let mut sensor = Veml7700Full::new(i2c, Delay::new(), ADDR);

    sensor.init().expect("init");
    let lux = sensor.read_lux().expect("lux");
    check_true!((0.0..=4405.0).contains(&lux), "read_lux_range", passed, failed);
    check_true!(sensor.read_id().expect("id") & 0xFF == 0x81, "read_id", passed, failed);
    check_true!(sensor.read_raw().is_ok(), "read_raw", passed, failed);
    check_true!(sensor.read_white().is_ok(), "read_white", passed, failed);
    check_true!((sensor.resolution() - 0.0672).abs() < 1e-5, "resolution_default", passed, failed);
    sensor.set_gain(2.0).expect("gain");
    check_true!(sensor.get_gain() == 2.0, "gain_roundtrip", passed, failed);
    sensor.set_integration_time(200).expect("it");
    check_true!(sensor.get_integration_time() == 200, "integration_roundtrip", passed, failed);
    check_true!((sensor.resolution() - 0.0168).abs() < 1e-5, "resolution_changed", passed, failed);
    sensor.set_gain(1.0).expect("gain");
    sensor.set_integration_time(100).expect("it");
    sensor.set_persistence(4).expect("pers");
    sensor.set_thresholds(100, 20000).expect("thresholds");
    check_true!(sensor.get_thresholds().expect("thresholds") == (100, 20000), "thresholds_roundtrip", passed, failed);
    sensor.enable_threshold_flags(true).expect("flags");
    check_true!(sensor.read_interrupt_flags().expect("flags") & !0xC000 == 0, "interrupt_flags_mask", passed, failed);
    sensor.enable_threshold_flags(false).expect("flags");
    sensor.set_persistence(1).expect("pers");
    check_true!(sensor.set_power_saving(1, true).is_ok() && sensor.set_power_saving(1, false).is_ok(),
                "power_saving", passed, failed);
    check_true!(sensor.shutdown().is_ok() && sensor.wake().is_ok() && sensor.read_raw().is_ok(),
                "shutdown_wake", passed, failed);
    let auto_lux = sensor.auto_range().expect("auto");
    let raw = sensor.read_raw().expect("raw");
    let at_limit = (sensor.get_gain(), sensor.get_integration_time()) == (0.125, 25)
        || (sensor.get_gain(), sensor.get_integration_time()) == (2.0, 800);
    check_true!(auto_lux >= 0.0, "auto_range_lux", passed, failed);
    check_true!((1000..=30000).contains(&raw) || at_limit, "auto_range_window", passed, failed);

    println!("===DONE: {} passed, {} failed===", passed, failed);
    loop {
        delay.delay_millis(1000);
    }
}
