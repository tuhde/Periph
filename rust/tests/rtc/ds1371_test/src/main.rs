use linux_embedded_hal::I2cdev;
use periph::chips::rtc::{Ds1371DateTime, Ds1371Full, Ds1371Minimal, Ds1371SquareWave, DS1371_SOURCE_ALARM};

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
        .unwrap_or(0x68);

    let mut passed = 0i32;
    let mut failed = 0i32;

    let i2c = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut rtc = Ds1371Minimal::new(i2c, addr).expect("init");
    rtc.set_seconds(1_798_761_600).expect("set_seconds");
    let seconds = rtc.get_seconds().expect("get_seconds");
    check_true!((1_798_761_600..=1_798_761_602).contains(&seconds), "seconds_roundtrip", passed, failed);
    let target = Ds1371DateTime { year: 2027, month: 1, day: 1, weekday: 5, hour: 12, minute: 0, second: 0 };
    rtc.set_datetime(target).expect("set_datetime");
    let dt = rtc.get_datetime().expect("get_datetime");
    check_true!(dt.year == 2027 && dt.month == 1 && dt.day == 1 && dt.weekday == 5, "datetime_roundtrip_date", passed, failed);
    check_true!(dt.hour == 12 && dt.minute == 0, "datetime_roundtrip_time", passed, failed);

    let mut rtc = Ds1371Full::new(rtc.release(), addr).expect("init full");
    check_true!(!rtc.oscillator_stopped().expect("osf"), "oscillator_running_after_set", passed, failed);
    rtc.set_square_wave(Some(Ds1371SquareWave::Hz1)).expect("square wave");
    check_true!(rtc.get_control().expect("control") & 0x0E == 0x00, "square_wave_1hz", passed, failed);

    rtc.disable_alarm().expect("disable_alarm");
    rtc.write_ram(&[0x12, 0x34, 0x56]).expect("write_ram");
    check_true!(rtc.read_ram().expect("read_ram") == [0x12, 0x34, 0x56], "ram_roundtrip", passed, failed);

    rtc.set_alarm(1, true).expect("set_alarm");
    check_true!(rtc.get_control().expect("control") & 0x69 == 0x49, "alarm_control_bits", passed, failed);
    std::thread::sleep(std::time::Duration::from_millis(2200));
    check_true!(rtc.alarm_flag().expect("af"), "alarm_flag_set", passed, failed);
    rtc.clear_alarm_flag().expect("clear af");
    rtc.disable_interrupt(DS1371_SOURCE_ALARM).expect("disable_interrupt");
    check_true!(!rtc.alarm_flag().expect("af"), "alarm_flag_cleared", passed, failed);

    println!("===DONE: {} passed, {} failed===", passed, failed);
    if failed > 0 { std::process::exit(1); }
}
