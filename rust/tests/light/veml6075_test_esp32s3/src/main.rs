#![no_std]
#![no_main]

use esp_backtrace as _;
use esp_bootloader_esp_idf::esp_app_desc;
use esp_hal::delay::Delay;
use esp_hal::i2c::master::{Config, I2c};
use esp_hal::main;
use esp_println::println;
use periph::chips::light::Veml6075Full;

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
    let mut sensor = Veml6075Full::new(i2c, Delay::new(), ADDR);

    sensor.init().expect("init");
    let r = sensor.read().expect("read");
    check_true!(r.uv_index == r.uv_index, "read_uv_index_not_nan", passed, failed);
    check_true!(sensor.device_id().expect("id") & 0x0FFF == 0x0026, "device_id", passed, failed);
    check_true!(sensor.read_all().is_ok(), "read_all", passed, failed);
    check_true!(sensor.read_comp().is_ok(), "read_comp", passed, failed);
    check_true!(sensor.read_uva_irradiance().expect("uva") >= 0.0
                && sensor.read_uvb_irradiance().expect("uvb") >= 0.0, "irradiance", passed, failed);
    sensor.set_integration_time(200).expect("it");
    check_true!(sensor.get_integration_time().expect("it") == 200, "integration_roundtrip", passed, failed);
    sensor.set_integration_time(100).expect("it");
    check_true!(sensor.set_high_dynamic(true).is_ok() && sensor.set_high_dynamic(false).is_ok(),
                "high_dynamic", passed, failed);
    check_true!(sensor.shutdown().is_ok() && sensor.power_on().is_ok(), "power_control", passed, failed);
    sensor.set_active_force(true).expect("af");
    check_true!(sensor.trigger().is_ok(), "trigger", passed, failed);
    sensor.set_active_force(false).expect("af");

    println!("===DONE: {} passed, {} failed===", passed, failed);
    loop {
        delay.delay_millis(1000);
    }
}
