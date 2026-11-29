//! Demo for the DS1307 — a battery-backed clock with a scratch-pad RAM.
//!
//! Checks whether the clock holds a valid time and sets a fixed date and time if it was halted,
//! prints the time every second for 10 s, switches to 12-hour mode and back, halts and restarts
//! the oscillator, outputs a 1 Hz square wave and then a static high/low level on SQW/OUT,
//! stores a short message in the battery-backed RAM and reads it back, and finally invites you
//! to cycle the main supply to see that time and RAM survive on the backup cell (skipped unless
//! `--battery` is passed).

use std::thread::sleep;
use std::time::Duration;

use linux_embedded_hal::I2cdev;
use periph::chips::rtc::{Ds1307DateTime, Ds1307Full, Ds1307SquareWave};

fn show(rtc: &mut Ds1307Full<I2cdev>) {
    let dt = rtc.get_datetime().expect("get_datetime"); // Read the calendar clock, () → DateTime
    println!("{:04}-{:02}-{:02} {:02}:{:02}:{:02}", dt.year, dt.month, dt.day, dt.hour, dt.minute, dt.second);
}

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let battery = std::env::args().any(|a| a == "--battery");

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut rtc = Ds1307Full::new(dev, 0x68).expect("init DS1307"); // Create DS1307 Full driver, (i2c, addr=0x68)

    // --- Is the stored time valid? ---
    // A fresh chip (or one whose backup cell was missing) powers up with CH = 1: the oscillator
    // is stopped and the time is meaningless. set_datetime writes all seven registers in one
    // transaction and clears CH, starting the clock.
    if !rtc.valid().expect("valid") {                   // Query time validity, () → bool
        rtc.set_datetime(Ds1307DateTime {               // Set the calendar clock, (datetime) → ()
            year: 2026, month: 11, day: 29, weekday: 7, hour: 12, minute: 0, second: 0,
        }).expect("set_datetime");
        println!("clock was halted: set to 2026-11-29 12:00:00");
    }
    println!("running: {}", rtc.is_running().expect("is_running")); // Query oscillator, () → bool

    // --- Watch it tick ---
    for _ in 0..10 {
        show(&mut rtc);
        sleep(Duration::from_secs(1));
    }

    // --- 12-hour mode ---
    // The chip can count in 12-hour AM/PM format; the driver still returns 0–23, so only the
    // raw HOURS register changes (bit 6 = 12-hour, bit 5 = PM).
    rtc.set_hour_mode(true).expect("set_hour_mode");    // Select 12/24-hour mode, (hour12) → ()
    println!("12-hour mode, time {:?}", rtc.get_time().expect("get_time")); // Read the time, () → (hour, minute, second)
    rtc.set_hour_mode(false).expect("set_hour_mode");   // Back to 24-hour mode, (hour12) → ()

    // --- Halt and restart ---
    // While halted (CH = 1) the time stands still and the backup current drops.
    rtc.halt().expect("halt");                          // Stop the oscillator, () → ()
    let before = rtc.get_time().expect("get_time");
    sleep(Duration::from_secs(2));
    println!("halted for 2 s: {:?} -> {:?}", before, rtc.get_time().expect("get_time"));
    rtc.start().expect("start");                        // Start the oscillator, () → ()

    // --- Correct the time and date separately ---
    let (hour, minute, _) = rtc.get_time().expect("get_time");
    rtc.set_time(hour, minute, 0).expect("set_time");   // Set the time, (hour, minute, second) → ()
    rtc.set_date(2026, 11, 29, 7).expect("set_date");   // Set the date, (year, month, day, weekday) → ()
    println!("date: {:?}", rtc.get_date().expect("get_date")); // Read the date, () → (year, month, day, weekday)

    // --- SQW/OUT ---
    // Connect an LED (with resistor) or a scope to SQW/OUT with a pull-up. At 1 Hz the LED
    // blinks; the clock registers update on its falling edge.
    rtc.set_square_wave(Some(Ds1307SquareWave::Hz1)).expect("set_square_wave"); // Enable square wave, (Some(freq) | None) → ()
    println!("1 Hz square wave for 5 s, CONTROL=0x{:02X}", rtc.get_control().expect("get_control")); // Read CONTROL, () → u8
    sleep(Duration::from_secs(5));
    rtc.set_output(false).expect("set_output");         // Drive SQW/OUT as a level, (level) → ()
    println!("static low for 2 s");
    sleep(Duration::from_secs(2));
    rtc.set_output(true).expect("set_output");
    println!("static high (released), CONTROL=0x{:02X}", rtc.get_control().expect("get_control"));

    // --- Battery-backed RAM ---
    // 56 bytes survive a power loss as long as the backup cell is fitted.
    rtc.write_ram(0, b"hello DS1307").expect("write_ram"); // Write battery-backed RAM, (address 0–55, data) → ()
    let mut text = [0u8; 12];
    rtc.read_ram(0, &mut text).expect("read_ram");      // Read battery-backed RAM, (address 0–55, buf) → ()
    println!("RAM: {}", String::from_utf8_lossy(&text));

    // --- Power cycle (only with a backup cell) ---
    // Manual step: remove the 5 V supply for a few seconds while the 3 V cell on VBAT stays
    // connected, then restore it. Time keeps running and the RAM keeps the message.
    if battery {
        println!("remove VCC briefly now, then restore it ...");
        sleep(Duration::from_secs(15));
        show(&mut rtc);
        rtc.read_ram(0, &mut text).expect("read_ram");
        println!("RAM after power cycle: {}", String::from_utf8_lossy(&text));
    }
}
