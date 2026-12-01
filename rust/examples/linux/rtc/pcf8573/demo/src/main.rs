//! Minute alarm clock: checks whether the clock survived a power failure
//! (POWF) and sets it if not, prints the time every second for 10 s, arms an
//! alarm for the next full minute (hours and minutes only) and reports it
//! when COMP fires, then rounds the time with adjust_time and restarts the
//! seconds with reset_prescaler.

use std::thread::sleep;
use std::time::{Duration, Instant};

use linux_embedded_hal::I2cdev;
use periph::chips::rtc::{Pcf8573Full, Pcf8573Time};

fn fmt(t: Pcf8573Time) -> String {
    format!("{:02}-{:02} {:02}:{:02}", t.month, t.day, t.hour, t.minute)
}

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut rtc = Pcf8573Full::new(dev, 0x68);                       // Create PCF8573 Full driver, (i2c, addr=0x68)

    // --- Has the clock kept time? ---
    // POWF is latched after a power failure; the counters are undefined then.
    let failed = rtc.power_failed().expect("power_failed");          // Read the power-fail flag, () → bool
    println!("power failed: {}", failed);
    if failed {
        rtc.set_time(Pcf8573Time { month: 1, day: 1, hour: 0, minute: 0 }).expect("set_time");  // Set the clock, (Time) → Result<()>
        println!("clock set to 01-01 00:00, flags {:?}", rtc.read_flags().expect("read_flags"));  // Read the flags byte, () → Flags
    }

    // --- Show the time ---
    // The chip has no seconds register, so the minute changes without warning.
    for _ in 0..10 {
        println!("{}", fmt(rtc.get_time().expect("get_time")));      // Read the clock, () → Time
        sleep(Duration::from_secs(1));
    }

    // --- Alarm at the next full minute ---
    // With NODA set only hours and minutes are compared; COMP is set 4 ms
    // after the minute counter advances and stays set until cleared.
    let t = rtc.get_time().expect("get_time");                       // Read the clock, () → Time
    let mut alarm = t;
    alarm.minute = (t.minute + 1) % 60;
    if alarm.minute == 0 {
        alarm.hour = (t.hour + 1) % 24;
    }
    rtc.clear_alarm_flag().expect("clear_alarm_flag");               // Clear the alarm flag, () → ()
    rtc.set_alarm(alarm).expect("set_alarm");                        // Set the alarm, (Time) → Result<()>
    rtc.set_compare_date(false).expect("set_compare_date");          // Select date compare, (compare_date) → ()
    println!("alarm set for {}", fmt(rtc.get_alarm().expect("get_alarm")));  // Read the alarm, () → Time

    let start = Instant::now();
    let mut fired = false;
    while !fired && start.elapsed() < Duration::from_secs(65) {
        fired = rtc.poll_interrupt().expect("poll_interrupt");       // Poll & clear COMP, () → bool
        sleep(Duration::from_millis(500));
    }
    if fired {
        println!("ALARM at {}", fmt(rtc.get_time().expect("get_time")));
    } else {
        println!("no alarm within 65 s");
    }
    println!("alarm flag now: {}", rtc.alarm_flag().expect("alarm_flag"));  // Read the alarm flag, () → bool
    rtc.clear_alarm_flag().expect("clear_alarm_flag");               // Clear the alarm flag, () → ()

    // --- Trim the time ---
    // adjust_time rounds to the nearest minute; reset_prescaler restarts the
    // seconds at 0 (call it on a known second boundary).
    rtc.adjust_time().expect("adjust_time");                         // Round to the nearest minute, () → ()
    rtc.reset_prescaler().expect("reset_prescaler");                 // Restart the seconds, () → ()
    let after = rtc.get_time().expect("get_time");                   // Read the clock, () → Time
    println!("after adjust: {}", fmt(after));

    // --- Leap day ---
    // There is no year register: in a leap year write 29 February yourself on
    // 28 February before midnight. Here only the current day is rewritten.
    rtc.set_day(after.day).expect("set_day");                        // Write the days counter, (day 1–31) → Result<()>
    rtc.clear_power_failed().expect("clear_power_failed");           // Clear the power-fail flag, () → ()
    println!("done");
}
