use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::comms::{TEA5767Full, tea5767::{BAND_US_EUROPE, CLOCK_32K, DE_EMPHASIS_50US, SSL_MID}};
use std::thread::sleep;
use std::time::Duration;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x60);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut fm = TEA5767Full::new(dev, Delay, addr, 87.5).expect("init TEA5767");   // Create TEA5767 driver, (i2c, delay, addr, frequency_mhz=87.5 MHz)

    // --- Scan the US/Europe band from the bottom ---
    // Each seek starts one 100 kHz step above the current station and stops on
    // the next one; None means the search ran into the top of the band.
    fm.configure(BAND_US_EUROPE, CLOCK_32K, true, DE_EMPHASIS_50US, SSL_MID).expect("configure");   // Configure tuner, (band, clock, high_side_injection, de_emphasis, search_stop_level)
    fm.set_frequency(87.5).expect("tune");                     // Tune to frequency, (frequency_mhz MHz)
    fm.mute(true).expect("mute");                              // Mute/unmute, (enable)

    let mut count = 0u32;
    let mut best = (0u8, false, 0.0f32);
    while let Some(freq) = fm.seek(true).expect("seek") {      // Seek next station, (up=true) → Option<f32> MHz
        // --- Let the stereo decoder lock, then log the station ---
        // The IF counter should read about 0x37 (225 kHz); counts outside
        // 0x31-0x3E hint that the search stopped beside the carrier.
        sleep(Duration::from_millis(200));
        let s = fm.read_status().expect("status");             // Read all status fields, () → Tea5767Status
        let bar = &"###############"[..s.signal_level as usize];
        let note = if (0x31..=0x3E).contains(&s.if_counter) { "" } else { "  off-tune?" };
        println!("{:6.2} MHz  level {:2} {:15} {:6}  IF {:#04X}{}",
                 freq, s.signal_level, bar, if s.stereo { "STEREO" } else { "mono" }, s.if_counter, note);
        count += 1;
        if (s.signal_level, s.stereo) > (best.0, best.1) || count == 1 {
            best = (s.signal_level, s.stereo, freq);
        }
    }
    println!("Scan complete: {} station(s) found", count);

    // --- Play the best station: strongest level, stereo wins ties ---
    if count > 0 {
        fm.set_frequency(best.2).expect("tune");               // Tune to frequency, (frequency_mhz MHz)
        fm.mute(false).expect("unmute");                       // Mute/unmute, (enable)
        println!("Now playing {:.2} MHz", best.2);
    }
}
