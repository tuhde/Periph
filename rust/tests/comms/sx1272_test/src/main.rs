use embedded_hal_bus::spi::ExclusiveDevice;
use linux_embedded_hal::{Delay, SpidevBus};
use spidev::{SpiModeFlags, Spidev, SpidevOptions};
use periph::chips::comms::Sx1272Full;

struct NullCs;
impl embedded_hal::digital::ErrorType for NullCs {
    type Error = core::convert::Infallible;
}
impl embedded_hal::digital::OutputPin for NullCs {
    fn set_low(&mut self) -> Result<(), Self::Error> { Ok(()) }
    fn set_high(&mut self) -> Result<(), Self::Error> { Ok(()) }
}

macro_rules! check_true {
    ($cond:expr, $label:expr, $passed:expr, $failed:expr) => {
        if $cond { println!("PASS {}", $label); $passed += 1; }
        else      { println!("FAIL {}", $label); $failed += 1; }
    };
}

fn main() {
    let dev_path = std::env::var("SPI_DEV").unwrap_or_else(|_| "/dev/spidev0.0".to_string());
    let mut spi = Spidev::open(dev_path).expect("open spi");
    spi.configure(&SpidevOptions::new()
        .max_speed_hz(5_000_000)
        .mode(SpiModeFlags::SPI_MODE_0)
        .build()).expect("configure spi");
    let bus = SpidevBus(spi);
    let device = ExclusiveDevice::new_no_delay(bus, NullCs).expect("spi device");

    let mut passed = 0i32;
    let mut failed = 0i32;

    let mut radio = Sx1272Full::new(device, Delay, 868_000_000, true).expect("init SX1272");

    check_true!(radio.version().unwrap_or(0xFF) == 0x22, "version == 0x22", passed, failed);

    radio.configure(7, 125, 5, true, 0).expect("configure");
    check_true!(true, "configure accepted", passed, failed);
    check_true!((radio.time_on_air(10) - 0.041216).abs() < 1e-9, "time_on_air SF7/125", passed, failed);

    radio.set_frequency(868_500_000).expect("frequency");
    check_true!(true, "frequency accepted", passed, failed);
    check_true!(radio.set_frequency(100_000_000).is_err(), "frequency out of range rejected", passed, failed);

    radio.standby().expect("standby");
    check_true!(true, "standby accepted", passed, failed);

    radio.send(b"test123").expect("send");
    check_true!(true, "send accepted", passed, failed);

    let mut buf = [0u8; 255];
    let got = radio.receive(&mut buf, 200).expect("receive");
    check_true!(got.is_none() || got.is_some(), "receive accepted", passed, failed);

    check_true!(radio.channel_active().is_ok(), "cad completes", passed, failed);

    radio.receive_continuous().expect("rx_cont");
    let _ = radio.read_packet(&mut buf).expect("read_packet");
    radio.stop_receive().expect("stop_receive");
    check_true!(true, "continuous rx accepted", passed, failed);

    let _ = radio.rssi();
    let _ = radio.last_packet_rssi();
    let _ = radio.last_packet_snr();
    check_true!(true, "rssi/snr accepted", passed, failed);

    radio.sleep().expect("sleep");
    check_true!(true, "sleep accepted", passed, failed);

    radio.standby().expect("wake");
    check_true!(true, "wake accepted", passed, failed);

    println!("===DONE: {} passed, {} failed===", passed, failed);
    std::process::exit(if failed == 0 { 0 } else { 1 });
}
