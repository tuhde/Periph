use std::thread::sleep;
use std::time::{Duration, Instant};

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::rtc::{
    Max31341Alarm, Max31341DateTime, Max31341Full, Max31341SquareWave, Max31341Threshold, Max31341TimerFrequency,
    Max31341TrickleResistor, MAX31341_SOURCE_ALARM1, MAX31341_SOURCE_ANALOG, MAX31341_SOURCE_DIGITAL,
    MAX31341_SOURCE_TIMER,
};

fn fmt(dt: &Max31341DateTime) -> String {
    format!("{:04}-{:02}-{:02} {:02}:{:02}:{:02}", dt.year, dt.month, dt.day, dt.hour, dt.minute, dt.second)
}

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut rtc = Max31341Full::new(dev, Delay, 0x69).expect("init MAX31341"); // Create MAX31341 Full driver, (i2c, delay, addr=0x69)
    println!("MAX31341 revision {}", rtc.revision().expect("revision")); // Read REVID, () → u8

    // --- A stopped oscillator means the time is not valid ---
    // OSF is set after the first power-up; the chip comes out of reset with the
    // oscillator off, which new() fixes. Set a known time once.
    if rtc.oscillator_stopped().expect("osf") {                 // Read and consume OSF, () → bool
        let start = Max31341DateTime { year: 2027, month: 1, day: 1, weekday: 5, hour: 12, minute: 0, second: 0 };
        rtc.set_datetime(start).expect("set_datetime");         // Write date/time, (DateTime) → ()
        println!("oscillator had stopped - clock set");
    }
    rtc.clear_flags().expect("clear_flags");                    // Drop stale flags, () → u8
    rtc.set_timeout(true).expect("timeout");                    // Keep the I²C bus timeout, (enabled) → ()

    // --- The running clock ---
    for _ in 0..10 {
        println!("{}", fmt(&rtc.get_datetime().expect("get_datetime"))); // Read date/time, () → DateTime
        sleep(Duration::from_secs(1));
    }

    // --- Alarm 1 five seconds ahead (hour, minute and second match) ---
    let now = rtc.get_datetime().expect("get_datetime");
    let total = u32::from(now.hour) * 3600 + u32::from(now.minute) * 60 + u32::from(now.second) + 5;
    let alarm = Max31341Alarm {
        second: Some((total % 60) as u8),
        minute: Some((total / 60 % 60) as u8),
        hour: Some((total / 3600 % 24) as u8),
        day: None,
        date: None,
    };
    rtc.set_alarm(1, alarm).expect("set_alarm");                // Program alarm, (index, Alarm) → ()
    println!("alarm 1 set: {:?}", rtc.get_alarm(1).expect("get_alarm")); // Decode alarm, (index) → Alarm
    rtc.enable_interrupt(MAX31341_SOURCE_ALARM1).expect("enable"); // A1IE + INTCN = 1, (source) → ()
    let started = Instant::now();
    let mut fired = false;
    while !fired && started.elapsed() < Duration::from_secs(8) {
        let status = rtc.poll_interrupt().expect("poll");       // Read and clear flags, () → u8
        println!("flags 0x{status:02X}");
        fired = status & MAX31341_SOURCE_ALARM1 != 0;
        sleep(Duration::from_millis(500));
    }
    println!("{}", if fired { "alarm 1 fired" } else { "alarm 1 did not fire" });
    rtc.disable_interrupt(MAX31341_SOURCE_ALARM1).expect("disable"); // Clear A1IE, (source) → ()
    rtc.disable_alarm(1).expect("disable_alarm");               // A1IE = 0, (index) → ()
    println!("alarm 1 flag now {}", rtc.alarm_flag(1).expect("alarm_flag")); // Read and consume A1F, (index) → bool

    // --- Repeating countdown: 32 counts at 16 Hz = 2 s ---
    rtc.set_timer(32, Max31341TimerFrequency::Hz16, true).expect("set_timer"); // Countdown, (count, TimerFrequency, repeat) → ()
    for _ in 0..3 {
        sleep(Duration::from_millis(2100));
        let flags = rtc.clear_flags().expect("flags");
        println!("timer flag {} count {}", flags & MAX31341_SOURCE_TIMER != 0, rtc.read_timer().expect("read_timer")); // Read Timer_Count, () → u8
    }
    rtc.pause_timer().expect("pause");                          // TPAUSE = 1, () → ()
    let held = rtc.read_timer().expect("read_timer");
    sleep(Duration::from_secs(1));
    println!("paused at {held} -> still {}", rtc.read_timer().expect("read_timer"));
    rtc.resume_timer().expect("resume");                        // TPAUSE = 0, () → ()
    rtc.stop_timer().expect("stop_timer");                      // TE = 0, () → ()

    // --- 1 Hz square wave on INTB/CLKOUT ---
    rtc.set_external_clock(None).expect("ext clock");           // Internal oscillator, (Option<ExternalClock>) → ()
    rtc.set_square_wave(Some(Max31341SquareWave::Hz1)).expect("sqw"); // Square wave, (Option<SquareWave>) → ()
    println!("1 Hz square wave on INTB/CLKOUT");
    sleep(Duration::from_secs(3));

    // --- 64 bytes of RAM ---
    rtc.write_ram(0, b"hello MAX31341").expect("write_ram");    // Write RAM, (address, data) → ()
    let mut ram = [0u8; 14];
    rtc.read_ram(0, &mut ram).expect("read_ram");               // Read RAM, (address, &mut buf) → ()
    println!("RAM: {}", String::from_utf8_lossy(&ram));

    // --- Backup supply on AIN ---
    // Only with a super-capacitor or rechargeable cell on AIN: power management
    // with automatic switch-over and a 3 kΩ trickle charger. Skipped by default.
    let supercap_attached = false;
    if supercap_attached {
        rtc.set_power_management(None).expect("power");         // D_MODE = 01, automatic, (manual_backup) → ()
        rtc.set_trickle_charger(Some(Max31341TrickleResistor::K3), false).expect("trickle"); // 3 kΩ + Schottky, (resistor, diode) → ()
    } else {
        rtc.set_trickle_charger(None, false).expect("trickle"); // Charger off
        println!("trickle charger skipped (no super-capacitor)");
    }

    // --- Analog comparator and digital input ---
    // Drive AIN across 1.7 V (or toggle D1) during the next 3 s to see the flags.
    rtc.set_comparator(Max31341Threshold::V1_7, false).expect("comparator"); // D_MODE = 00, BREF, AIP, (Threshold, rising) → ()
    rtc.set_digital_interrupt_polarity(false).expect("eip1");   // D1 falling edge, (rising) → ()
    rtc.clear_flags().expect("flags");
    sleep(Duration::from_secs(3));
    let flags = rtc.clear_flags().expect("flags");
    println!("analog flag {} digital flag {}", flags & MAX31341_SOURCE_ANALOG != 0, flags & MAX31341_SOURCE_DIGITAL != 0);

    // --- Data retention: 5 nA, the clock stops ---
    let before = rtc.get_datetime().expect("get_datetime");
    rtc.enter_data_retention().expect("enter");                 // DATA_RETEN, then OSCONZ, () → ()
    sleep(Duration::from_secs(2));
    rtc.exit_data_retention().expect("exit");                   // back to normal operation, () → ()
    println!("before {} after {}", fmt(&before), fmt(&rtc.get_datetime().expect("get_datetime")));

    // --- Stopping the oscillator sets OSF ---
    rtc.stop_oscillator().expect("stop");                       // OSCONZ = 1, () → ()
    sleep(Duration::from_secs(1));
    rtc.start_oscillator().expect("start");                     // OSCONZ = 0, () → ()
    println!("OSF after stop/start: {}", rtc.oscillator_stopped().expect("osf"));
    rtc.soft_reset().expect("soft_reset");                      // SWRSTN 0 → 1, () → ()
}
