//! Alarm clock: checks whether the clock survived (voltage-low flag), sets it
//! from the host time if not, prints the time for 10 s, arms an alarm for the
//! next full minute and polls for it, runs a 3 s one-shot countdown, then
//! puts a 1 Hz square wave on CLKOUT for a few seconds.

use std::thread::sleep;
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use linux_embedded_hal::I2cdev;
use periph::chips::rtc::{
    Pcf8563Alarm, Pcf8563DateTime, Pcf8563Full, Pcf8563SourceClock, PCF8563_SOURCE_ALARM, PCF8563_SOURCE_TIMER,
};

/// Convert seconds since the Unix epoch (UTC) to a calendar date/time.
fn from_unix(secs: u64) -> Pcf8563DateTime {
    let days = (secs / 86_400) as i64;
    let rem = secs % 86_400;
    // Civil-from-days (Howard Hinnant's algorithm).
    let z = days + 719_468;
    let era = z.div_euclid(146_097);
    let doe = z - era * 146_097;
    let yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let day = (doy - (153 * mp + 2) / 5 + 1) as u8;
    let month = if mp < 10 { mp + 3 } else { mp - 9 } as u8;
    let year = (yoe + era * 400 + if month <= 2 { 1 } else { 0 }) as u16;
    Pcf8563DateTime {
        year,
        month,
        day,
        weekday: ((days + 4).rem_euclid(7)) as u8, // 1970-01-01 was a Thursday
        hour: (rem / 3600) as u8,
        minute: (rem / 60 % 60) as u8,
        second: (rem % 60) as u8,
    }
}

fn fmt(dt: &Pcf8563DateTime) -> String {
    format!("{:04}-{:02}-{:02} {:02}:{:02}:{:02}", dt.year, dt.month, dt.day, dt.hour, dt.minute, dt.second)
}

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut rtc = Pcf8563Full::new(dev, 0x51).expect("init PCF8563"); // Create PCF8563 Full driver, (i2c, addr=0x51)

    // --- Has the clock kept time? ---
    // VL is set at power-up and whenever VDD dropped below the low-voltage
    // threshold; the time can only be trusted again after it has been set.
    let valid = rtc.clock_valid().expect("clock_valid");             // Query clock integrity, () → bool
    println!("clock valid: {}", valid);
    if !valid {
        let now = SystemTime::now().duration_since(UNIX_EPOCH).expect("system time").as_secs();
        rtc.set_datetime(from_unix(now)).expect("set_datetime");     // Write the calendar clock, (DateTime) → ()
        println!("clock set from the host time (UTC)");
    }

    // --- Show the time ---
    for _ in 0..10 {
        println!("{}", fmt(&rtc.get_datetime().expect("get_datetime"))); // Read the calendar clock, () → DateTime
        sleep(Duration::from_secs(1));
    }

    // --- Alarm at the next full minute ---
    // The alarm has minute resolution: matching on the minute alone fires
    // once the seconds roll over to 00. The flags are polled here; wire INT
    // to a GPIO to react without polling.
    let now = rtc.get_datetime().expect("get_datetime");             // Read the calendar clock, () → DateTime
    let next_minute = (now.minute + 1) % 60;
    rtc.set_alarm(Pcf8563Alarm { minute: Some(next_minute), ..Default::default() }).expect("set_alarm"); // Configure alarm, (Alarm) → ()
    rtc.enable_interrupt(PCF8563_SOURCE_ALARM).expect("enable_interrupt"); // Enable sources, (source) → ()
    println!("alarm set for minute {}", next_minute);
    let deadline = Instant::now() + Duration::from_secs(65);
    while Instant::now() < deadline {
        if rtc.poll_interrupt().expect("poll_interrupt") & PCF8563_SOURCE_ALARM != 0 { // Poll & clear flags, () → u8
            break;
        }
        sleep(Duration::from_millis(500));
    }
    println!("ALARM at {}", fmt(&rtc.get_datetime().expect("get_datetime")));
    rtc.disable_alarm().expect("disable_alarm");                     // Disable alarm, () → ()

    // --- 3 s one-shot countdown ---
    // The timer reloads automatically; stop it after the first TF to make it
    // one-shot.
    rtc.configure_timer(3, Pcf8563SourceClock::Hz1, false).expect("configure_timer"); // Start countdown timer, (value 1–255, SourceClock, pulsed) → ()
    let start = Instant::now();
    while start.elapsed() < Duration::from_secs(5) {
        if rtc.poll_interrupt().expect("poll_interrupt") & PCF8563_SOURCE_TIMER != 0 { // Poll & clear flags, () → u8
            break;
        }
        sleep(Duration::from_millis(50));
    }
    println!("timer expired after {} ms", start.elapsed().as_millis());
    rtc.disable_interrupt(PCF8563_SOURCE_ALARM | PCF8563_SOURCE_TIMER).expect("disable_interrupt"); // Disable sources, (source) → ()
    rtc.disable_timer().expect("disable_timer");                     // Stop timer, () → ()

    // --- 1 Hz on CLKOUT, then off ---
    // Probe the CLKOUT pin (open drain, needs a pull-up) to see the square wave.
    rtc.set_clock_output(Some(1)).expect("set_clock_output");        // Drive CLKOUT, (Some(32768|1024|32|1) | None) → ()
    println!("CLKOUT 1 Hz for 5 s");
    sleep(Duration::from_secs(5));
    rtc.set_clock_output(None).expect("set_clock_output");           // Drive CLKOUT, (Some(32768|1024|32|1) | None) → ()
    println!("CLKOUT off");
}
