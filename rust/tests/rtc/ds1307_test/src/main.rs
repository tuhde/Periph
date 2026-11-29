use linux_embedded_hal::I2cdev;
use periph::chips::rtc::{Ds1307DateTime, Ds1307Full, Ds1307Minimal, Ds1307SquareWave};

macro_rules! check_true {
    ($cond:expr, $label:expr, $passed:expr, $failed:expr) => {
        if $cond { println!("PASS {}", $label); $passed += 1; }
        else      { println!("FAIL {}", $label); $failed += 1; }
    };
}

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = 0x68;

    let mut passed = 0i32;
    let mut failed = 0i32;

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut minimal = Ds1307Minimal::new(dev, addr).expect("init DS1307");
    let before = minimal.get_datetime().expect("get_datetime");
    check_true!((1..=7).contains(&before.weekday), "minimal_get_datetime", passed, failed);
    drop(minimal);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut rtc = Ds1307Full::new(dev, addr).expect("init DS1307 Full");

    let target = Ds1307DateTime { year: 2026, month: 11, day: 29, weekday: 7, hour: 12, minute: 0, second: 0 };
    rtc.set_datetime(target).expect("set_datetime");
    let dt = rtc.get_datetime().expect("get_datetime");
    check_true!(dt.year == 2026 && dt.month == 11 && dt.day == 29 && dt.weekday == 7, "datetime_roundtrip_date", passed, failed);
    check_true!(dt.hour == 12 && dt.minute == 0 && dt.second <= 2, "datetime_roundtrip_time", passed, failed);
    check_true!(rtc.is_running().expect("is_running") && rtc.valid().expect("valid"), "running_after_set_datetime", passed, failed);

    rtc.halt().expect("halt");
    check_true!(!rtc.is_running().expect("is_running"), "halted", passed, failed);
    rtc.start().expect("start");
    check_true!(rtc.is_running().expect("is_running"), "restarted", passed, failed);

    rtc.set_time(21, 15, 0).expect("set_time");
    let (hour, minute, second) = rtc.get_time().expect("get_time");
    check_true!(hour == 21 && minute == 15 && second <= 2, "time_roundtrip", passed, failed);
    rtc.set_date(2024, 2, 29, 4).expect("set_date");
    check_true!(rtc.get_date().expect("get_date") == (2024, 2, 29, 4), "date_roundtrip", passed, failed);

    rtc.set_hour_mode(true).expect("set_hour_mode");
    check_true!(rtc.get_time().expect("get_time").0 == 21, "hour_mode_12h_keeps_hour", passed, failed);
    rtc.set_hour_mode(false).expect("set_hour_mode");
    check_true!(rtc.get_time().expect("get_time").0 == 21, "hour_mode_24h_keeps_hour", passed, failed);

    rtc.set_square_wave(Some(Ds1307SquareWave::Hz1)).expect("set_square_wave");
    check_true!(rtc.get_control().expect("get_control") & 0x13 == 0x10, "square_wave_1hz", passed, failed);
    rtc.set_output(true).expect("set_output");
    check_true!(rtc.get_control().expect("get_control") & 0x90 == 0x80, "output_high", passed, failed);
    rtc.set_output(false).expect("set_output");
    check_true!(rtc.get_control().expect("get_control") & 0x90 == 0x00, "output_low", passed, failed);

    rtc.write_ram(0, b"Periph").expect("write_ram");
    let mut buf = [0u8; 6];
    rtc.read_ram(0, &mut buf).expect("read_ram");
    check_true!(&buf == b"Periph", "ram_roundtrip", passed, failed);
    rtc.write_ram(55, &[0x5A]).expect("write_ram");
    rtc.read_ram(55, &mut buf[..1]).expect("read_ram");
    check_true!(buf[0] == 0x5A, "ram_last_byte", passed, failed);

    println!("===DONE: {} passed, {} failed===", passed, failed);
    if failed > 0 { std::process::exit(1); }
}
