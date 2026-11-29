use std::thread::sleep;
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use linux_embedded_hal::I2cdev;
use periph::chips::rtc::{
    Ds1371DateTime, Ds1371Full, Ds1371SquareWave, DS1371_SOURCE_ALARM, DS1371_SOURCE_WATCHDOG, DS1371_STATUS_ALARM,
};

fn iso(dt: &Ds1371DateTime) -> String {
    format!("{:04}-{:02}-{:02}T{:02}:{:02}:{:02}Z", dt.year, dt.month, dt.day, dt.hour, dt.minute, dt.second)
}

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut rtc = Ds1371Full::new(dev, 0x68).expect("init DS1371");         // Create DS1371 Full driver, (i2c, addr=0x68)

    // --- A stopped oscillator means the counter is meaningless ---
    // OSF is set at first power-up and after any oscillator stop. The counter
    // has no epoch of its own, so seed it with the host's Unix time.
    if rtc.oscillator_stopped().expect("oscillator_stopped") {              // Read OSF, () → bool
        let now = SystemTime::now().duration_since(UNIX_EPOCH).expect("clock").as_secs() as u32;
        rtc.set_seconds(now).expect("set_seconds");                         // Write counter, (seconds) → ()
        println!("oscillator was stopped - counter set from host time");
    }

    // --- Elapsed-time clock: the counter is plain Unix time ---
    for _ in 0..10 {
        let seconds = rtc.get_seconds().expect("get_seconds");              // Read counter, () → u32
        let dt = rtc.get_datetime().expect("get_datetime");                 // Read UTC date/time, () → DateTime
        println!("{}  {}", seconds, iso(&dt));
        sleep(Duration::from_secs(1));
    }

    // --- 1 Hz square wave on SQW/INT (restarted by every counter write) ---
    rtc.set_square_wave(Some(Ds1371SquareWave::Hz1)).expect("square wave"); // Square wave, (Option<SquareWave>) → ()
    println!("1 Hz square wave on SQW/INT, CONTROL=0x{:02X}", rtc.get_control().expect("get_control")); // Read CONTROL, () → u8
    sleep(Duration::from_secs(3));

    // --- Periodic alarm: AF every 5 s, SQW/INT low until cleared ---
    rtc.set_alarm(5, true).expect("set_alarm");                             // Periodic alarm, (seconds, enable_interrupt) → Result
    rtc.enable_interrupt(DS1371_SOURCE_ALARM).expect("enable_interrupt");   // Alarm mode + INTCN/AIE/WACE, (source) → Result
    let start = Instant::now();
    let mut fired = false;
    while !fired && start.elapsed() < Duration::from_secs(7) {
        fired = rtc.poll_interrupt().expect("poll_interrupt") & DS1371_STATUS_ALARM != 0; // Read STATUS and clear AF, () → u8
        sleep(Duration::from_millis(50));
    }
    println!("{}", if fired { "alarm fired" } else { "alarm did not fire" });
    if rtc.alarm_flag().expect("alarm_flag") {                              // Read AF, () → bool
        rtc.clear_alarm_flag().expect("clear_alarm_flag");                  // Clear AF, () → ()
    }
    rtc.disable_interrupt(DS1371_SOURCE_ALARM).expect("disable_interrupt"); // Clear AIE/WACE/INTCN, (source) → Result

    // --- Watchdog: 2048 ticks = 0.5 s, fed three times, then left to expire ---
    rtc.set_watchdog(2048).expect("set_watchdog");                          // Arm watchdog, (ticks) → Result
    for _ in 0..3 {
        sleep(Duration::from_millis(200));
        rtc.feed_watchdog().expect("feed_watchdog");                        // Reload watchdog, () → ()
        println!("fed watchdog, AF = {}", rtc.alarm_flag().expect("alarm_flag"));
    }
    println!("watchdog seed {} ticks", rtc.get_watchdog().expect("get_watchdog")); // Read counter seed (also feeds), () → u32
    sleep(Duration::from_millis(600));
    println!("watchdog expired, AF = {}", rtc.alarm_flag().expect("alarm_flag"));        // AF stays set during the 250 ms pulse
    sleep(Duration::from_millis(300));
    println!("after the 250 ms pulse, AF = {}", rtc.alarm_flag().expect("alarm_flag"));  // AF clears itself in watchdog mode
    rtc.disable_interrupt(DS1371_SOURCE_WATCHDOG).expect("disable_interrupt"); // Clear AIE/WACE/INTCN, (source) → Result

    // --- With the counter disabled its three bytes are RAM ---
    rtc.disable_alarm().expect("disable_alarm");                            // WACE = AIE = 0, () → ()
    rtc.write_ram(&[0xCA, 0xFE, 0x42]).expect("write_ram");                 // Write RAM, (&[u8; 3]) → ()
    println!("RAM {:02X?}", rtc.read_ram().expect("read_ram"));             // Read RAM, () → [u8; 3]

    // --- Stopping the oscillator halts the counter and sets OSF ---
    rtc.stop_oscillator().expect("stop_oscillator");                        // EOSC = 1, () → ()
    sleep(Duration::from_secs(1));
    println!("OSF after stop: {}", rtc.oscillator_stopped().expect("oscillator_stopped"));
    rtc.start_oscillator().expect("start_oscillator");                      // EOSC = 0, () → ()
    rtc.clear_oscillator_flag().expect("clear_oscillator_flag");            // Clear OSF, () → ()
    println!("OSF after restart and clear: {}", rtc.oscillator_stopped().expect("oscillator_stopped"));

    // --- set_datetime takes calendar fields instead of seconds ---
    let target = Ds1371DateTime { year: 2027, month: 1, day: 1, weekday: 5, hour: 0, minute: 0, second: 0 };
    rtc.set_datetime(target).expect("set_datetime");                        // Write UTC date/time, (DateTime) → Result
    println!("counter set to {}", iso(&rtc.get_datetime().expect("get_datetime")));
}
