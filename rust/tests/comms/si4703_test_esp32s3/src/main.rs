#![no_std]
#![no_main]

use esp_backtrace as _;
use esp_bootloader_esp_idf::esp_app_desc;
use esp_hal::delay::Delay;
use esp_hal::i2c::master::{Config, I2c};
use esp_println::println;
use periph::chips::comms::Si4703Full;

esp_app_desc!();

macro_rules! check_true {
    ($cond:expr, $label:expr, $passed:expr, $failed:expr) => {
        if $cond {
            println!("PASS {}", $label);
            $passed += 1;
        } else {
            println!("FAIL {}", $label);
            $failed += 1;
        }
    };
}

// The chip must already have been reset into 2-wire mode (see the spec, "Bus mode selection").
#[esp_hal::main]
fn main() -> ! {
    let peripherals = esp_hal::init(esp_hal::Config::default());

    let dev = I2c::new(peripherals.I2C0, Config::default())
        .unwrap()
        .with_sda(peripherals.GPIO1)
        .with_scl(peripherals.GPIO2);

    let mut passed = 0i32;
    let mut failed = 0i32;

    let mut fm = match Si4703Full::new(dev, Delay, 100.0, 8, false) {
        Ok(c) => c,
        Err(_) => {
            println!("FAIL init: could not reach Si4703");
            println!("===DONE: 0 passed, 1 failed===");
            loop {}
        }
    };

    let dev_ok = { let (d, _, _) = fm.part_info(); d == 1 || d == 9 };
    check_true!(dev_ok, "part_info_device", passed, failed);

    let f_ok = fm.frequency().map(|f| f > 99.8 && f < 100.2).unwrap_or(false);
    check_true!(f_ok, "frequency_near_100mhz", passed, failed);

    fm.set_frequency(97.5).ok();
    let f2_ok = fm.frequency().map(|f| f > 97.3 && f < 97.7).unwrap_or(false);
    check_true!(f2_ok, "set_frequency_near_97_5mhz", passed, failed);

    fm.set_volume(10).ok();
    let rssi_ok = fm.signal_strength().map(|r| r <= 75).unwrap_or(false);
    check_true!(rssi_ok, "signal_strength_in_range", passed, failed);
    check_true!(fm.is_stereo().is_ok(), "is_stereo_ok", passed, failed);

    fm.mute(true).ok();
    fm.mute(false).ok();

    check_true!(fm.seek(true).is_ok(), "seek_returns", passed, failed);

    fm.set_mono(true).ok();
    fm.set_mono(false).ok();
    check_true!(fm.configure_seek(25, 4, 8).is_ok(), "configure_seek", passed, failed);
    check_true!(fm.poll_interrupt().is_ok(), "poll_interrupt", passed, failed);

    fm.standby(true, false).ok();
    fm.standby(false, false).ok();
    let wake_ok = fm.frequency().map(|f| f > 87.4 && f < 108.1).unwrap_or(false);
    check_true!(wake_ok, "standby_wake_frequency_valid", passed, failed);

    println!("===DONE: {} passed, {} failed===", passed, failed);
    loop {}
}
