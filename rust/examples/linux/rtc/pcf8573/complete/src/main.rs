//! Exercises every public method of the PCF8573 Full driver: clock,
//! power-fail flag, flags byte, alarm register and NODA, the COMP flag, time
//! adjust, prescaler reset, the days counter and the interrupt poll.

use linux_embedded_hal::I2cdev;
use periph::chips::rtc::{Pcf8573Full, Pcf8573Time};

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut rtc = Pcf8573Full::new(dev, 0x68);                       // Create PCF8573 Full driver, (i2c, addr=0x68)
                                                                     // no bus access in the constructor

    rtc.set_time(Pcf8573Time { month: 9, day: 23, hour: 14, minute: 30 }).expect("set_time");  // Set the clock, (Time) → Result<()>
                                                                     // one execute-address write, then prescaler reset; clears POWF
    let now = rtc.get_time().expect("get_time");                     // Read the clock, () → Time {month, day, hour, minute}
                                                                     // no seconds, weekday or year on this chip
    let failed = rtc.power_failed().expect("power_failed");          // Read the power-fail flag, () → bool
                                                                     // latched; the counters are undefined after a power failure
    rtc.clear_power_failed().expect("clear_power_failed");           // Clear the power-fail flag, () → ()
                                                                     // rewrites the time counter unchanged
    let flags = rtc.read_flags().expect("read_flags");               // Read the flags byte, () → Flags {noda, comp, powf, sec_level, min_level}
                                                                     // sec_level / min_level are the SEC and MIN output levels

    rtc.set_alarm(Pcf8573Time { month: 9, day: 24, hour: 7, minute: 0 }).expect("set_alarm");  // Set the alarm, (Time) → Result<()>
                                                                     // compared with the time counter once per minute
    let alarm = rtc.get_alarm().expect("get_alarm");                 // Read the alarm, () → Time
    rtc.set_compare_date(false).expect("set_compare_date");          // Select date compare, (compare_date) → ()
                                                                     // false sets NODA: hours and minutes only, every day
    let alarm_set = rtc.alarm_flag().expect("alarm_flag");           // Read the alarm flag, () → bool
                                                                     // COMP; the COMP output is high while it is set
    rtc.clear_alarm_flag().expect("clear_alarm_flag");               // Clear the alarm flag, () → ()
                                                                     // control 0x60

    rtc.adjust_time().expect("adjust_time");                         // Round to the nearest minute, () → ()
                                                                     // seconds < 30: −seconds, ≥ 30: carry into the minutes
    rtc.reset_prescaler().expect("reset_prescaler");                 // Restart the seconds, () → ()
                                                                     // seconds count from 0, no minute carry
    rtc.set_day(29).expect("set_day");                               // Write the days counter, (day 1–31) → Result<()>
                                                                     // inserts 29 February in a leap year
    let fired = rtc.poll_interrupt().expect("poll_interrupt");       // Poll & clear COMP, () → bool
                                                                     // call from a COMP rising-edge handler or a polling loop

    println!("time {:?} power failed {} flags {:?}", now, failed, flags);
    println!("alarm {:?} comp {} fired {}", alarm, alarm_set, fired);
}
