use linux_embedded_hal::I2cdev;
use periph::chips::rtc::{Ds1307DateTime, Ds1307Full, Ds1307SquareWave};

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut rtc = Ds1307Full::new(dev, 0x68).expect("init DS1307"); // Create DS1307 Full driver, (i2c, addr=0x68)
                                                        // reads SECONDS once, no writes

    rtc.set_datetime(Ds1307DateTime {
        year: 2026, month: 11, day: 29, weekday: 7, hour: 14, minute: 30, second: 0,
    }).expect("set_datetime");                          // Set the calendar clock, (datetime, year 2000–2099, weekday 1=Mon…7=Sun) → ()
                                                        // one 7-byte write; CH = 0 starts the oscillator, 24-hour mode
    let dt = rtc.get_datetime().expect("get_datetime"); // Read the calendar clock, () → DateTime
                                                        // one burst read of 0x00–0x06; hour is always 0–23
    let running = rtc.is_running().expect("is_running"); // Query oscillator, () → bool
                                                        // true when SECONDS.CH = 0
    let ok = rtc.valid().expect("valid");               // Query time validity, () → bool
                                                        // false after a first power-up or a lost backup cell
    rtc.halt().expect("halt");                          // Stop the oscillator, () → ()
                                                        // CH = 1: minimises the backup current
    rtc.start().expect("start");                        // Start the oscillator, () → ()
                                                        // CH = 0, the seconds value is kept

    rtc.set_time(9, 5, 0).expect("set_time");           // Set the time, (hour 0–23, minute, second) → ()
                                                        // keeps CH and the current 12/24-hour mode
    let time = rtc.get_time().expect("get_time");       // Read the time, () → (hour, minute, second)
    rtc.set_date(2026, 11, 30, 1).expect("set_date");   // Set the date, (year, month, day, weekday 1=Mon…7=Sun) → ()
    let date = rtc.get_date().expect("get_date");       // Read the date, () → (year, month, day, weekday)

    rtc.set_hour_mode(true).expect("set_hour_mode");    // Select 12/24-hour mode, (hour12) → ()
                                                        // re-enters the current hour in the new format
    rtc.set_hour_mode(false).expect("set_hour_mode");   // Back to 24-hour mode, (hour12) → ()

    rtc.set_square_wave(Some(Ds1307SquareWave::Hz1))    // Enable square wave, (Some(Hz1|Hz4096|Hz8192|Hz32768) | None) → ()
        .expect("set_square_wave");                     // SQWE = 1; open-drain SQW/OUT needs a pull-up
    rtc.set_square_wave(None).expect("set_square_wave"); // Disable square wave, (None) → ()
                                                        // SQWE = 0, the pin follows OUT
    rtc.set_output(true).expect("set_output");          // Drive SQW/OUT as a level, (level) → ()
                                                        // SQWE = 0, OUT = 1: open drain released
    let control = rtc.get_control().expect("get_control"); // Read CONTROL, () → u8
                                                        // OUT bit 7, SQWE bit 4, RS bits 1:0

    rtc.write_ram(0, b"Periph").expect("write_ram");    // Write battery-backed RAM, (address 0–55, data) → ()
                                                        // starts at register 0x08 + address, no wrap past 55
    let mut data = [0u8; 6];
    rtc.read_ram(0, &mut data).expect("read_ram");      // Read battery-backed RAM, (address 0–55, buf) → ()

    println!("{:?} running={} valid={}", dt, running, ok);
    println!("time {:?} date {:?}", time, date);
    println!("CONTROL=0x{:02X} RAM={}", control, String::from_utf8_lossy(&data));
}
