#![no_std]
#![no_main]

use esp_backtrace as _;
use esp_bootloader_esp_idf::esp_app_desc;
use esp_hal::delay::Delay;
use esp_hal::i2c::master::{Config, I2c};
use esp_hal::main;
use esp_println::println;
use periph::chips::rtc::{Ds1307DateTime, Ds1307Full, Ds1307SquareWave};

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

    let i2c = I2c::new(peripherals.I2C0, Config::default())
        .expect("i2c config")
        .with_sda(peripherals.GPIO1)
        .with_scl(peripherals.GPIO2);
    let mut rtc = Ds1307Full::new(i2c, ADDR).expect("init DS1307");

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
    loop { Delay::new().delay_millis(1000); }
}
