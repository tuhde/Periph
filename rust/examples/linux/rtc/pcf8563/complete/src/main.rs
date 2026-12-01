//! Exercises every method of the PCF8563 Full driver: calendar clock,
//! voltage-low flag, STOP bit, alarm, countdown timer, CLKOUT, century bit,
//! flags and the interrupt API.

use linux_embedded_hal::I2cdev;
use periph::chips::rtc::{
    Pcf8563Alarm, Pcf8563DateTime, Pcf8563Full, Pcf8563SourceClock, PCF8563_SOURCE_ALARM, PCF8563_SOURCE_TIMER,
};

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut rtc = Pcf8563Full::new(dev, 0x51).expect("init PCF8563"); // Create PCF8563 Full driver, (i2c, addr=0x51)
                                                                      // reads the control registers as a bus check; no writes

    let target = Pcf8563DateTime { year: 2026, month: 9, day: 23, weekday: 3, hour: 14, minute: 30, second: 0 };
    rtc.set_datetime(target).expect("set_datetime");                // Write the calendar clock, (DateTime, year 2000–2099) → ()
                                                                      // one burst 0x02–0x08; clears VL, C = 0
    let dt = rtc.get_datetime().expect("get_datetime");              // Read the calendar clock, () → DateTime
                                                                      // one burst read; the counters are frozen during the access
    let valid = rtc.clock_valid().expect("clock_valid");             // Query clock integrity, () → bool
                                                                      // false after power-up or a brown-out (VL = 1)
    rtc.clear_vl().expect("clear_vl");                               // Clear voltage-low flag, () → ()
                                                                      // rewrites the seconds value unchanged
    rtc.stop().expect("stop");                                       // Stop the clock, () → ()
                                                                      // STOP = 1; CLKOUT at 32.768 kHz keeps running
    rtc.start().expect("start");                                     // Release the clock, () → ()

    let alarm = Pcf8563Alarm { minute: Some(0), hour: Some(9), day: None, weekday: None };
    rtc.set_alarm(alarm).expect("set_alarm");                        // Configure alarm, (Alarm; None = ignored) → ()
                                                                      // fires daily at 09:00
    let read_alarm = rtc.get_alarm().expect("get_alarm");            // Read alarm, () → Alarm
                                                                      // disabled fields decode as None
    let af = rtc.alarm_flag().expect("alarm_flag");                  // Read alarm flag, () → bool
    rtc.clear_alarm_flag().expect("clear_alarm_flag");               // Clear alarm flag, () → ()
                                                                      // writes AF = 0 and TF = 1 (unchanged)
    rtc.disable_alarm().expect("disable_alarm");                     // Disable alarm, () → ()
                                                                      // all AE_x = 1 and AIE = 0

    rtc.configure_timer(10, Pcf8563SourceClock::Hz1, false).expect("configure_timer"); // Start countdown timer, (value 1–255, SourceClock, pulsed) → ()
                                                                      // 10 / 1 Hz = 10 s period, then TF is set
    let remaining = rtc.read_timer().expect("read_timer");           // Read timer counter, () → u8
                                                                      // live value, read twice until consistent
    let tf = rtc.timer_flag().expect("timer_flag");                  // Read timer flag, () → bool
    rtc.clear_timer_flag().expect("clear_timer_flag");               // Clear timer flag, () → ()
    rtc.disable_timer().expect("disable_timer");                     // Stop timer, () → ()
                                                                      // TE = 0, TD = 11 (1/60 Hz) for power saving

    rtc.set_clock_output(Some(1)).expect("set_clock_output");        // Drive CLKOUT, (Some(32768|1024|32|1) | None) → ()
                                                                      // 1 Hz square wave on the open-drain CLKOUT pin
    rtc.set_clock_output(None).expect("set_clock_output");           // Drive CLKOUT, (Some(32768|1024|32|1) | None) → ()
                                                                      // None = high impedance, saves power
    rtc.set_century(0).expect("set_century");                        // Write century bit, (value 0|1) → ()
                                                                      // toggled by the chip at the 99 → 00 rollover

    rtc.enable_interrupt(PCF8563_SOURCE_ALARM | PCF8563_SOURCE_TIMER).expect("enable_interrupt"); // Enable sources, (source) → ()
                                                                      // sets AIE and TIE
    let flags = rtc.poll_interrupt().expect("poll_interrupt");       // Poll & clear flags, () → u8
                                                                      // returns AF/TF and clears the ones that were set
    rtc.disable_interrupt(PCF8563_SOURCE_ALARM | PCF8563_SOURCE_TIMER).expect("disable_interrupt"); // Disable sources, (source) → ()

    println!("{:04}-{:02}-{:02} {:02}:{:02}:{:02} valid={}",
             dt.year, dt.month, dt.day, dt.hour, dt.minute, dt.second, valid);
    println!("alarm {:?} af={} timer={} tf={} flags=0x{:02X}", read_alarm, af, remaining, tf, flags);
}
