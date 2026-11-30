use linux_embedded_hal::I2cdev;
use periph::chips::rtc::{
    Mcp7940nAlarm, Mcp7940nAlarmMatch, Mcp7940nDateTime, Mcp7940nFull, MCP7940N_SOURCE_ALARM1,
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
        .unwrap_or(0x6F);
    let i2c = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");

    let mut passed = 0i32;
    let mut failed = 0i32;

    let mut rtc = Mcp7940nFull::new(i2c, addr).expect("init MCP7940N");
    check_true!(true, "construct", passed, failed);
    let target = Mcp7940nDateTime { year: 2027, month: 1, day: 1, weekday: 5, hour: 12, minute: 0, second: 0 };
    rtc.set_datetime(target).expect("set_datetime");
    sleep_ms(1200);
    let dt = rtc.get_datetime().expect("get_datetime");
    check_true!(dt.year == 2027 && dt.month == 1 && dt.day == 1 && dt.weekday == 5, "datetime_roundtrip_date", passed, failed);
    check_true!(dt.hour == 12 && dt.minute == 0 && (1..=3).contains(&dt.second), "datetime_roundtrip_time", passed, failed);

    check_true!(rtc.oscillator_running().expect("oscrun"), "oscillator_running", passed, failed);
    rtc.enable_battery(true).expect("enable_battery");
    check_true!(rtc.get_datetime().expect("get_datetime").weekday == 5, "battery_keeps_weekday", passed, failed);

    let leap = Mcp7940nDateTime { year: 2028, month: 2, day: 29, weekday: 2, hour: 23, minute: 59, second: 59 };
    rtc.set_datetime(leap).expect("set_datetime");
    check_true!(rtc.is_leap_year().expect("lpyr"), "leap_year", passed, failed);

    rtc.write_sram(0, &[0x12, 0x34, 0x56]).expect("write_sram");
    rtc.write_sram(60, &[0xCA, 0xFE, 0x42, 0x99]).expect("write_sram");
    let mut b0 = [0u8; 3];
    let mut b60 = [0u8; 4];
    rtc.read_sram(0, &mut b0).expect("read_sram");
    rtc.read_sram(60, &mut b60).expect("read_sram");
    check_true!(b0 == [0x12, 0x34, 0x56] && b60 == [0xCA, 0xFE, 0x42, 0x99], "sram_roundtrip", passed, failed);

    let alarm = Mcp7940nAlarm { second: 0, minute: 30, hour: 6, weekday: 3, date: 15, month: 7, matching: Mcp7940nAlarmMatch::All, active_high: false };
    rtc.set_alarm(0, alarm).expect("set_alarm");
    let a = rtc.get_alarm(0).expect("get_alarm");
    check_true!(a.second == 0 && a.minute == 30 && a.hour == 6 && a.weekday == 3 && a.date == 15 && a.month == 7
        && a.matching == Some(Mcp7940nAlarmMatch::All) && a.enabled, "alarm_roundtrip", passed, failed);
    rtc.disable_alarm(0).expect("disable_alarm");

    let now = rtc.get_datetime().expect("get_datetime");
    let every = Mcp7940nAlarm { second: (now.second + 1) % 60, minute: 0, hour: 0, weekday: 0, date: 1, month: 1, matching: Mcp7940nAlarmMatch::Seconds, active_high: false };
    rtc.set_alarm(1, every).expect("set_alarm");
    sleep_ms(1500);
    check_true!(rtc.poll_interrupt().expect("poll") & MCP7940N_SOURCE_ALARM1 != 0, "alarm_flag_set", passed, failed);
    check_true!(!rtc.alarm_flag(1).expect("alarm_flag"), "alarm_flag_cleared", passed, failed);
    rtc.disable_alarm(1).expect("disable_alarm");

    rtc.set_trim(10.0, false).expect("set_trim");
    let trim = rtc.get_trim().expect("get_trim");
    check_true!(trim > 10.07 && trim < 10.27, "trim_roundtrip", passed, failed);
    rtc.set_trim(0.0, false).expect("set_trim");

    println!("===DONE: {} passed, {} failed===", passed, failed);
    std::process::exit(if failed == 0 { 0 } else { 1 });
}
