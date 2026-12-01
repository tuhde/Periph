use linux_embedded_hal::I2cdev;
use periph::chips::rtc::{Pcf8573Full, Pcf8573Minimal, Pcf8573Time};

macro_rules! check_true {
    ($cond:expr, $label:expr, $passed:expr, $failed:expr) => {
        if $cond { println!("PASS {}", $label); $passed += 1; }
        else      { println!("FAIL {}", $label); $failed += 1; }
    };
}

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR").ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok()).unwrap_or(0x68);

    let mut passed = 0i32;
    let mut failed = 0i32;

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut minimal = Pcf8573Minimal::new(dev, addr);
    let before = minimal.get_time().expect("get_time");
    check_true!(before.month <= 12, "minimal_get_time", passed, failed);
    drop(minimal);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut rtc = Pcf8573Full::new(dev, addr);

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
    std::process::exit(if failed == 0 { 0 } else { 1 });
}
