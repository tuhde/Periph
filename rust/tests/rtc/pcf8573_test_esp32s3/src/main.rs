#![no_std]
#![no_main]

use esp_backtrace as _;
use esp_bootloader_esp_idf::esp_app_desc;
use esp_hal::delay::Delay;
use esp_hal::i2c::master::{Config, I2c};
use esp_hal::main;
use esp_hal::time::Rate;
use esp_println::println;
use periph::chips::rtc::{Pcf8573Full, Pcf8573Time};

esp_app_desc!();

macro_rules! check_true {
    ($cond:expr, $label:expr, $passed:expr, $failed:expr) => {
        if $cond { println!("PASS {}", $label); $passed += 1; }
        else      { println!("FAIL {}", $label); $failed += 1; }
    };
}

const ADDR: u8 = 0x68;

#[main]
fn main() -> ! {
    let peripherals = esp_hal::init(esp_hal::Config::default());

    let mut passed = 0i32;
    let mut failed = 0i32;

    // The PCF8573 is a standard-mode (100 kHz) part.
    let i2c = I2c::new(peripherals.I2C0, Config::default().with_frequency(Rate::from_khz(100)))
        .expect("i2c config")
        .with_sda(peripherals.GPIO1)
        .with_scl(peripherals.GPIO2);
    let mut rtc = Pcf8573Full::new(i2c, ADDR);

    rtc.set_time(Pcf8573Time { month: 9, day: 23, hour: 12, minute: 0 }).expect("set_time");
    let t = rtc.get_time().expect("get_time");
    check_true!(t == Pcf8573Time { month: 9, day: 23, hour: 12, minute: 0 }, "time_roundtrip", passed, failed);
    check_true!(!rtc.power_failed().expect("power_failed"), "power_failed_clear_after_set_time", passed, failed);

    let alarm = Pcf8573Time { month: 12, day: 31, hour: 6, minute: 15 };
    rtc.set_alarm(alarm).expect("set_alarm");
    check_true!(rtc.get_alarm().expect("get_alarm") == alarm, "alarm_roundtrip", passed, failed);
    rtc.set_compare_date(false).expect("set_compare_date");
    check_true!(rtc.read_flags().expect("read_flags").noda, "noda_set", passed, failed);
    rtc.set_compare_date(true).expect("set_compare_date");
    check_true!(!rtc.read_flags().expect("read_flags").noda, "noda_reset", passed, failed);
    rtc.clear_alarm_flag().expect("clear_alarm_flag");
    check_true!(!rtc.alarm_flag().expect("alarm_flag"), "alarm_flag_clear", passed, failed);

    rtc.set_day(29).expect("set_day");
    check_true!(rtc.get_time().expect("get_time").day == 29, "set_day", passed, failed);
    rtc.clear_power_failed().expect("clear_power_failed");
    let k = rtc.get_time().expect("get_time");
    check_true!(k.month == 9 && k.day == 29, "time_kept_after_clear_power_failed", passed, failed);
    rtc.reset_prescaler().expect("reset_prescaler");

    println!("===DONE: {} passed, {} failed===", passed, failed);
    loop { Delay::new().delay_millis(1000); }
}
