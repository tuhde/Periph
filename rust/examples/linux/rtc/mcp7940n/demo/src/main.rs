use std::thread::sleep;
use std::time::{Duration, Instant};

use linux_embedded_hal::I2cdev;
use periph::chips::rtc::{
    Mcp7940nAlarm, Mcp7940nAlarmMatch, Mcp7940nDateTime, Mcp7940nFull, MCP7940N_SOURCE_ALARM0, MCP7940N_SOURCE_ALARM1,
};

fn fmt(dt: &Mcp7940nDateTime) -> String {
    format!("{:04}-{:02}-{:02} {:02}:{:02}:{:02}", dt.year, dt.month, dt.day, dt.hour, dt.minute, dt.second)
}

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut rtc = Mcp7940nFull::new(dev, 0x6F).expect("init MCP7940N"); // Create MCP7940N Full driver, (i2c, addr=0x6F)

    // --- Power-fail time-stamps ---
    // Read them first: writing the weekday register (set_datetime, enable_battery)
    // clears PWRFAIL and the stamps.
    if rtc.power_failed().expect("power_failed") {              // Read PWRFAIL, () → bool
        let (down, up) = rtc.read_power_fail_times().expect("stamps"); // Read time-stamps, () → (PowerFailTime, PowerFailTime)
        println!("power failed: down {:?} up {:?}", down, up);
    } else {
        println!("no power failure logged");
    }

    // --- Set the clock from the host and start the oscillator ---
    // Host local time via the `date` command keeps this example free of extra crates.
    let out = std::process::Command::new("date").arg("+%Y %m %d %w %H %M %S").output().expect("date");
    let f: Vec<u16> = String::from_utf8_lossy(&out.stdout).split_whitespace().map(|v| v.parse().unwrap_or(0)).collect();
    let now = Mcp7940nDateTime {
        year: f[0], month: f[1] as u8, day: f[2] as u8, weekday: f[3] as u8,
        hour: f[4] as u8, minute: f[5] as u8, second: f[6] as u8,
    };
    rtc.set_datetime(now).expect("set_datetime");               // Write date/time, ST = 1, (DateTime) → ()
    rtc.enable_battery(true).expect("battery");                 // VBATEN = 1: keep time on VBAT, (on) → ()
    let t0 = Instant::now();
    while !rtc.oscillator_running().expect("oscrun") && t0.elapsed() < Duration::from_secs(5) { // Read OSCRUN, () → bool
        sleep(Duration::from_millis(100));
    }
    println!("oscillator running: {}", rtc.oscillator_running().expect("oscrun"));

    // --- The running clock ---
    for _ in 0..10 {
        println!("{}", fmt(&rtc.get_datetime().expect("get_datetime"))); // Read date/time, () → DateTime
        sleep(Duration::from_secs(1));
    }

    // --- Two alarms, polled (Rust has no callback API) ---
    // Alarm 0 at the next full minute (minutes match), alarm 1 at the next second.
    let t = rtc.get_datetime().expect("get_datetime");
    rtc.set_alarm(0, Mcp7940nAlarm {                            // Program alarm, (index, Alarm) → ()
        second: 0, minute: (t.minute + 1) % 60, hour: 0, weekday: 0, date: 1, month: 1,
        matching: Mcp7940nAlarmMatch::Minutes, active_high: false,
    }).expect("set_alarm");
    rtc.set_alarm(1, Mcp7940nAlarm {
        second: (t.second + 1) % 60, minute: 0, hour: 0, weekday: 0, date: 1, month: 1,
        matching: Mcp7940nAlarmMatch::Seconds, active_high: false,
    }).expect("set_alarm");
    println!("alarm 0: {:?}", rtc.get_alarm(0).expect("get_alarm")); // Decode alarm, (index) → AlarmStatus
    let both = MCP7940N_SOURCE_ALARM0 | MCP7940N_SOURCE_ALARM1;
    rtc.enable_interrupt(both).expect("enable_interrupt");      // ALMxEN = 1, SQWEN = 0, (source) → ()
    let mut seen = 0u8;
    let t0 = Instant::now();
    while seen != both && t0.elapsed() < Duration::from_secs(65) {
        seen |= rtc.poll_interrupt().expect("poll");            // Read and clear alarm flags, () → u8
        sleep(Duration::from_millis(500));
    }
    println!("alarm 0 fired: {} alarm 1 fired: {}", seen & MCP7940N_SOURCE_ALARM0 != 0, seen & MCP7940N_SOURCE_ALARM1 != 0);
    rtc.disable_interrupt(both).expect("disable_interrupt");    // ALMxEN = 0, (source) → ()

    // --- Battery-backed SRAM: a counter that survives VCC loss ---
    let mut count = [0u8; 1];
    rtc.read_sram(0, &mut count).expect("read_sram");           // Read SRAM, (address, &mut [u8]) → ()
    count[0] = count[0].wrapping_add(1);
    rtc.write_sram(0, &count).expect("write_sram");             // Write SRAM, (address, &[u8]) → ()
    println!("SRAM counter: {}", count[0]);

    // --- Digital trimming ---
    rtc.set_trim(10.0, false).expect("set_trim");               // +10 ppm (add clocks), (ppm, coarse) → ()
    println!("trim: {:.2} ppm", rtc.get_trim().expect("get_trim")); // Read trim, () → f32
}
