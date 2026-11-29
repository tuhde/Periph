#![no_std]
#![no_main]

use esp_backtrace as _;
use esp_bootloader_esp_idf::esp_app_desc;
use esp_hal::delay::Delay;
use esp_hal::i2c::master::{Config, I2c};
use esp_hal::main;
use esp_println::println;
use periph::chips::light::{Vcnl4200Full, VCNL4200_SOURCE_ALS_HIGH, VCNL4200_SOURCE_PS_CLOSE};

esp_app_desc!();

macro_rules! check_true {
    ($cond:expr, $label:expr, $passed:expr, $failed:expr) => {
        if $cond { println!("PASS {}", $label); $passed += 1; }
        else      { println!("FAIL {}", $label); $failed += 1; }
    };
}

const ADDR: u8 = 0x51;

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
    let mut sensor = Vcnl4200Full::new(i2c, Delay::new(), ADDR);

    sensor.init().expect("init");
    let lx = sensor.read_lux().expect("lux");
    check_true!((0.0..=1573.0).contains(&lx), "read_lux_range", passed, failed);
    check_true!(sensor.read_proximity().is_ok(), "read_proximity", passed, failed);
    check_true!(sensor.device_id().expect("id") & 0xF0FF == 0x1058, "device_id", passed, failed);
    check_true!(sensor.read_als().is_ok(), "read_als", passed, failed);
    sensor.set_als_interrupt_channel(false).expect("int channel");
    check_true!(sensor.read_white().is_ok(), "read_white", passed, failed);

    sensor.set_als_integration_time(100).expect("it");
    check_true!(sensor.get_als_integration_time().expect("it") == 100, "als_integration_roundtrip", passed, failed);
    sensor.set_als_integration_time(50).expect("it");
    check_true!(sensor.set_als_persistence(2).is_ok(), "set_als_persistence", passed, failed);
    sensor.set_als_thresholds(100, 20000).expect("thr");
    check_true!(sensor.get_als_thresholds().expect("thr") == (100, 20000), "als_thresholds_roundtrip", passed, failed);

    check_true!(sensor.set_ps_resolution(16).is_ok() && sensor.set_ps_duty(160).is_ok()
                && sensor.set_ps_integration_time(1.0).is_ok() && sensor.set_ps_persistence(2).is_ok()
                && sensor.set_ps_multi_pulse(1).is_ok() && sensor.set_led_current(50).is_ok(),
                "ps_configuration", passed, failed);
    sensor.set_ps_thresholds(300, 1000).expect("thr");
    check_true!(sensor.get_ps_thresholds().expect("thr") == (300, 1000), "ps_thresholds_roundtrip", passed, failed);
    check_true!(sensor.set_ps_cancellation(0).is_ok() && sensor.set_ps_sunlight(false, false, false, false).is_ok()
                && sensor.set_ps_smart_persistence(false).is_ok(), "ps_options", passed, failed);
    sensor.set_ps_active_force(true).expect("af");
    check_true!(sensor.trigger_ps().is_ok(), "trigger_ps", passed, failed);
    sensor.set_ps_active_force(false).expect("af");
    check_true!(sensor.set_ps_logic_output(true).is_ok() && sensor.set_ps_logic_output(false).is_ok(),
                "logic_output", passed, failed);
    check_true!(sensor.enable_interrupt(VCNL4200_SOURCE_PS_CLOSE | VCNL4200_SOURCE_ALS_HIGH).is_ok(),
                "enable_interrupt", passed, failed);
    check_true!(sensor.poll_interrupt().is_ok() && sensor.status().is_ok(), "poll_interrupt", passed, failed);
    check_true!(sensor.disable_interrupt(VCNL4200_SOURCE_PS_CLOSE | VCNL4200_SOURCE_ALS_HIGH).is_ok(),
                "disable_interrupt", passed, failed);
    check_true!(sensor.ps_disable().is_ok() && sensor.als_disable().is_ok() && sensor.ps_enable().is_ok()
                && sensor.als_enable().is_ok(), "power_control", passed, failed);

    println!("===DONE: {} passed, {} failed===", passed, failed);
    loop {
        delay.delay_millis(1000);
    }
}
