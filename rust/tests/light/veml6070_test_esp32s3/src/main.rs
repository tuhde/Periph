//! VEML6070 hardware-in-loop test for ESP32-S3.
//! Wiring: GPIO1 -> SDA, GPIO2 -> SCL; addresses 0x38, 0x39 and the ARA 0x18.
#![no_std]
#![no_main]

use esp_backtrace as _;
use esp_bootloader_esp_idf::esp_app_desc;
use embedded_hal::delay::DelayNs;
use esp_hal::delay::Delay;
use esp_hal::i2c::master::{Config, I2c};
use esp_hal::main;
use esp_hal::time::Rate;
use periph::chips::light::{VEML6070AckThreshold as AckThreshold, VEML6070Full, VEML6070IntegrationTime as IntegrationTime};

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
    let mut chip = VEML6070Full::new(i2c);

    esp_println::println!("VEML6070 test started");

    let mut passed = 0i32;
    let mut failed = 0i32;

    macro_rules! check_true {
        ($cond:expr, $label:expr) => {
            if $cond { esp_println::println!("PASS {}", $label); passed += 1; }
            else      { esp_println::println!("FAIL {}", $label); failed += 1; }
        };
    }

    chip.init().expect("init");
    check_true!(chip.command() == 0x06, "init_command");
    check_true!(chip.integration_time() == IntegrationTime::T1, "integration_time_default");
    check_true!((chip.refresh_time(300.0).expect("refresh") - 0.125).abs() < 1e-6, "refresh_time_300k");
    sleep_ms!(250);
    check_true!(chip.read_uva().is_ok(), "read_uva");
    let e = chip.read_irradiance(300.0).expect("irradiance");
    check_true!(e >= 0.0 && e <= 2000.0, "read_irradiance_range");
    for it in [IntegrationTime::Half, IntegrationTime::T2, IntegrationTime::T4, IntegrationTime::T1] {
        chip.set_integration_time(it).expect("it");
        check_true!(chip.integration_time() == it, "integration_time_roundtrip");
    }
    sleep_ms!(250);
    check_true!(chip.read_uva().is_ok(), "read_uva_after_it");
    chip.shutdown().expect("shutdown");
    check_true!(chip.command() & 0x01 == 0x01, "shutdown_bit");
    chip.wake().expect("wake");
    check_true!(chip.command() == 0x06, "wake_bit");
    chip.set_ack(true, AckThreshold::Steps145).expect("ack");
    check_true!(chip.command() == 0x36, "set_ack_145");
    chip.disable_interrupt().expect("disable");
    check_true!(chip.command() == 0x16, "disable_interrupt");
    chip.enable_interrupt(AckThreshold::Steps102).expect("enable");
    check_true!(chip.command() == 0x26, "enable_interrupt_102");
    let p = chip.poll_interrupt().expect("poll");
    check_true!(p == 0 || p == 1, "poll_interrupt_value");
    chip.disable_interrupt().expect("disable");
    check_true!(chip.poll_interrupt().expect("poll") == 0, "poll_interrupt_released");
    sleep_ms!(250);
    check_true!(chip.read_uva().is_ok(), "read_uva_final");

    esp_println::println!("===DONE: {} passed, {} failed===", passed, failed);
    loop {
        sleep_ms!(1000);
    }
}
