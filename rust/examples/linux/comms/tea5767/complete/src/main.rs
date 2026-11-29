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
    let mut fm = TEA5767Full::new(dev, Delay, addr, 100.0).expect("init TEA5767");   // Create TEA5767 driver, (i2c, delay, addr, frequency_mhz=100.0 MHz)
                                                               // writes all five control bytes and waits for the tuning to settle

    fm.set_frequency(97.5).expect("tune");                     // Tune to frequency, (frequency_mhz MHz)
                                                               // computes the PLL word and blocks until the ready flag is set
    println!("{:.2}", fm.frequency().expect("frequency"));     // Read tuned frequency, () → f32 MHz
                                                               // converts the chip's actual PLL word back to MHz

    fm.mute(true).expect("mute");                              // Mute/unmute, (enable)
                                                               // enable=true mutes both channels
    fm.mute(false).expect("unmute");

    println!("{:?}", fm.seek(true).expect("seek"));            // Seek next station, (up=true) → Option<f32> MHz
                                                               // autonomous search; None means the band limit was reached

    fm.configure(BAND_US_EUROPE, CLOCK_32K, true, DE_EMPHASIS_50US, SSL_MID).expect("configure");
                                                               // Configure tuner, (band, clock, high_side_injection, de_emphasis, search_stop_level)
                                                               // recomputes the PLL word and re-tunes to the current frequency

    fm.set_mono(false).expect("mono");                         // Force mono/allow stereo, (enable)
                                                               // false lets the stereo decoder work
    fm.set_channel_mute(false, false).expect("channel mute");  // Mute single channels, (left, right)
                                                               // a muted channel also forces mono
    fm.set_soft_mute(true).expect("soft mute");                // Soft mute on/off, (enable)
                                                               // attenuates the audio as the signal gets weak
    fm.set_high_cut_control(true).expect("hcc");               // High cut control on/off, (enable)
                                                               // narrows the audio bandwidth on weak signals
    fm.set_stereo_noise_cancel(true).expect("snc");            // Stereo noise cancelling on/off, (enable)
                                                               // blends stereo to mono on weak signals

    fm.set_port(1, false).expect("port");                      // Drive software port, (port 1–2, high)
                                                               // open-collector output; high=true releases the pin
    fm.set_search_indicator(true).expect("indicator");         // Ready flag on SWPORT1, (enable)
                                                               // SWPORT1 then goes HIGH when a tuning completes

    println!("{}", fm.is_ready().expect("ready"));             // Check ready flag, () → bool
                                                               // true once the last preset or search has completed
    println!("{}", fm.band_limit_reached().expect("blf"));     // Check band limit flag, () → bool
                                                               // true if a search ran into the band edge
    println!("{}", fm.is_stereo().expect("stereo"));           // Check stereo indicator, () → bool
                                                               // true if the station is received in stereo
    println!("{}", fm.signal_level().expect("level"));         // Read level ADC, () → u8 0–15
                                                               // about 3 dB per step, no absolute scale
    println!("{:#04X}", fm.if_counter().expect("if"));         // Read IF counter, () → u8 0–127
                                                               // about 0x37 (225 kHz) when on tune
    println!("{:?}", fm.read_status().expect("status"));       // Read all status fields, () → Tea5767Status
                                                               // one 5-byte read: frequency_mhz, ready, band_limit, stereo, signal_level, if_counter

    fm.standby(true).expect("standby");                        // Enter/leave standby, (enable)
                                                               // low-current mode; the bus stays active
    sleep(Duration::from_millis(1000));
    fm.standby(false).expect("wake");
}
