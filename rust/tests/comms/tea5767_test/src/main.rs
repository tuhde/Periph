use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::comms::{TEA5767Full, Tea5767Error, tea5767::{BAND_US_EUROPE, CLOCK_32K, DE_EMPHASIS_50US, SSL_MID}};
use std::thread::sleep;
use std::time::Duration;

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

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x60);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut passed = 0i32;
    let mut failed = 0i32;
    let mut fm = TEA5767Full::new(dev, Delay, addr, 100.0).expect("init TEA5767");

    check_true!(fm.is_ready().unwrap_or(false), "is_ready_after_init", passed, failed);
    let f_ok = fm.frequency().map(|f| (f - 100.0).abs() < 0.06).unwrap_or(false);
    check_true!(f_ok, "frequency_near_100mhz", passed, failed);

    check_true!(fm.set_frequency(97.5).is_ok(), "set_frequency_97_5_ok", passed, failed);
    let f_ok = fm.frequency().map(|f| (f - 97.5).abs() < 0.06).unwrap_or(false);
    check_true!(f_ok, "set_frequency_near_97_5mhz", passed, failed);
    check_true!(matches!(fm.set_frequency(120.0), Err(Tea5767Error::InvalidArgument)),
                "set_frequency_rejects_120mhz", passed, failed);

    let s_ok = fm.read_status().map(|s| s.signal_level <= 15 && s.if_counter <= 127).unwrap_or(false);
    check_true!(s_ok, "status_fields_in_range", passed, failed);

    fm.mute(true).ok();
    fm.mute(false).ok();
    let f_ok = fm.frequency().map(|f| (f - 97.5).abs() < 0.06).unwrap_or(false);
    check_true!(f_ok, "mute_unmute_keeps_frequency", passed, failed);

    let seek_ok = match fm.seek(true) {
        Ok(Some(found)) => fm.frequency().map(|f| (f - found).abs() < 0.06).unwrap_or(false),
        Ok(None) => true,
        Err(_) => false,
    };
    check_true!(seek_ok, "seek_frequency_matches_chip", passed, failed);

    check_true!(fm.configure(BAND_US_EUROPE, CLOCK_32K, false, DE_EMPHASIS_50US, SSL_MID).is_ok(),
                "configure_low_side", passed, failed);
    fm.set_frequency(100.0).ok();
    let f_ok = fm.frequency().map(|f| (f - 100.0).abs() < 0.06).unwrap_or(false);
    check_true!(f_ok, "low_side_frequency_near_100mhz", passed, failed);
    fm.configure(BAND_US_EUROPE, CLOCK_32K, true, DE_EMPHASIS_50US, SSL_MID).ok();

    fm.standby(true).ok();
    sleep(Duration::from_millis(10));
    fm.standby(false).ok();
    check_true!(fm.is_ready().unwrap_or(false), "standby_cycle_is_ready", passed, failed);

    println!("===DONE: {} passed, {} failed===", passed, failed);
    std::process::exit(if failed == 0 { 0 } else { 1 });
}
