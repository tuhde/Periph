use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::rtc::{
    Max31341Alarm, Max31341DateTime, Max31341Full, Max31341Minimal, Max31341TimerFrequency, MAX31341_SOURCE_TIMER,
};

fn sleep_ms(ms: u64) {
    std::thread::sleep(std::time::Duration::from_millis(ms));
}

macro_rules! check_true {
    ($cond:expr, $label:expr, $passed:expr, $failed:expr) => {
        if $cond { println!("PASS {}", $label); $passed += 1; }
        else      { println!("FAIL {}", $label); $failed += 1; }
    };
}

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR").ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x69);

    let mut passed = 0i32;
    let mut failed = 0i32;

    let i2c = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut rtc = Max31341Minimal::new(i2c, Delay, addr).expect("init");
    check_true!(true, "construct_minimal", passed, failed);
    let target = Max31341DateTime { year: 2027, month: 1, day: 1, weekday: 5, hour: 12, minute: 0, second: 0 };
    rtc.set_datetime(target).expect("set_datetime");
    sleep_ms(1200);
    let dt = rtc.get_datetime().expect("get_datetime");
    check_true!(dt.year == 2027 && dt.month == 1 && dt.day == 1 && dt.weekday == 5, "datetime_roundtrip_date", passed, failed);
    check_true!(dt.hour == 12 && dt.minute == 0 && dt.second <= 3, "datetime_roundtrip_time", passed, failed);
    let late = Max31341DateTime { year: 2105, month: 2, day: 28, weekday: 4, hour: 23, minute: 59, second: 59 };
    rtc.set_datetime(late).expect("set_datetime");
    sleep_ms(1200);
    let dt = rtc.get_datetime().expect("get_datetime");
    check_true!(dt.year == 2105 && ((dt.month == 2 && dt.day == 28) || (dt.month == 3 && dt.day == 1)), "datetime_century", passed, failed);

    let (i2c, delay) = rtc.release();
    let mut rtc = Max31341Full::new(i2c, delay, addr).expect("init full");
    check_true!(rtc.revision().expect("revision") == 1, "revision", passed, failed);
    rtc.clear_flags().expect("clear_flags");
    check_true!(!rtc.oscillator_stopped().expect("osf"), "oscillator_running_after_set", passed, failed);

    rtc.write_ram(0, &[0x12, 0x34, 0x56]).expect("write_ram");
    rtc.write_ram(60, &[0xCA, 0xFE, 0x42, 0x99]).expect("write_ram");
    let mut r0 = [0u8; 3];
    let mut r60 = [0u8; 4];
    rtc.read_ram(0, &mut r0).expect("read_ram");
    rtc.read_ram(60, &mut r60).expect("read_ram");
    check_true!(r0 == [0x12, 0x34, 0x56] && r60 == [0xCA, 0xFE, 0x42, 0x99], "ram_roundtrip", passed, failed);

    let alarm = Max31341Alarm { second: None, minute: Some(30), hour: Some(6), day: Some(3), date: None };
    rtc.set_alarm(2, alarm).expect("set_alarm");
    check_true!(rtc.get_alarm(2).expect("get_alarm") == alarm, "alarm_roundtrip", passed, failed);
    rtc.disable_alarm(2).expect("disable_alarm");

    rtc.set_alarm(1, Max31341Alarm::default()).expect("set_alarm"); // once per second
    sleep_ms(1200);
    check_true!(rtc.alarm_flag(1).expect("alarm_flag"), "alarm_flag_set", passed, failed);
    rtc.disable_alarm(1).expect("disable_alarm");

    rtc.set_timer(16, Max31341TimerFrequency::Hz16, false).expect("set_timer"); // 1 s
    sleep_ms(1300);
    check_true!(rtc.clear_flags().expect("flags") & MAX31341_SOURCE_TIMER != 0, "timer_flag_set", passed, failed);
    rtc.stop_timer().expect("stop_timer");
    let count = rtc.read_timer().expect("read_timer");
    check_true!(count == 0 || count == 16, "timer_stopped", passed, failed);

    println!("===DONE: {} passed, {} failed===", passed, failed);
    if failed > 0 { std::process::exit(1); }
}
