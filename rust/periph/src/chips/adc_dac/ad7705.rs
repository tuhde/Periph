//! AD7705 2-channel, 16-bit sigma-delta ADC driver (Analog Devices).
//!
//! Communicates over SPI (Mode 3, up to 5 MHz, MSB first). Two-phase register
//! access: write the Communication Register (selects target register +
//! read/write direction + channel), then transfer the data bytes in a single
//! CS-held transaction. `DRDY` is polled over SPI by inspecting bit 7 of the
//! Communication Register, matching the datasheet's 3-wire microcontroller
//! interface technique (no dedicated `DRDY` GPIO required).
//!
//! Default configuration baked into Minimal:
//! - Channel 1 selected
//! - Gain 1, bipolar, unbuffered analog input
//! - 50 Hz output rate on a 2.4576/4.9152 MHz clock or 20 Hz on 1/2 MHz
//! - Self-calibration run once at construction
//!
//! Generic over [`SpiDevice`] from `embedded-hal` 1.0; chip drivers never
//! assert or deassert CS themselves — the `SpiDevice` implementation owns CS.
//!
//! The AD7705 is the 2-channel version of the AD7706 (same register map, access protocol and
//! calibration), so this module reuses the AD7706 driver with `CHANNELS` = 2.

use super::ad7706::{AD770xFull, AD770xMinimal};

pub use super::ad7706::{
    GAIN_1, GAIN_128, GAIN_16, GAIN_2, GAIN_32, GAIN_4, GAIN_64, GAIN_8, MCLK_1MHZ, MCLK_2MHZ,
    MCLK_2_4576MHZ, MCLK_4_9152MHZ,
};

/// AD7705 minimal driver — Channel 1 voltage read with sensible defaults.
pub type AD7705Minimal<SPI> = AD770xMinimal<SPI, 2>;

/// AD7705 full driver — adds per-channel configuration, calibration, and power control.
///
/// Wraps [`AD7705Minimal`] via composition (Rust has no inheritance); one-line
/// forwards expose the inherited API. No register-level logic is duplicated.
pub type AD7705Full<SPI> = AD770xFull<SPI, 2>;

#[cfg(test)]
mod tests {
    use super::*;
    use embedded_hal_mock::eh1::spi::{Mock as SpiMock, Transaction as SpiTransaction};

    // write_reg_channel() issues a single spi.write(&buf) call (comm byte +
    // data bytes together) -> one transaction wrapping one Write op.
    fn w(buf: &[u8]) -> Vec<SpiTransaction<u8>> {
        vec![
            SpiTransaction::transaction_start(),
            SpiTransaction::write_vec(buf.to_vec()),
            SpiTransaction::transaction_end(),
        ]
    }

    // read_reg_channel()/wait_drdy() issue one explicit
    // spi.transaction([Write(comm), Read(buf)]) call -> one transaction
    // wrapping both ops.
    fn r(comm: u8, response: &[u8]) -> Vec<SpiTransaction<u8>> {
        vec![
            SpiTransaction::transaction_start(),
            SpiTransaction::write_vec(vec![comm]),
            SpiTransaction::read_vec(response.to_vec()),
            SpiTransaction::transaction_end(),
        ]
    }

    // DRDY ready immediately (0/DRDY bit clear).
    fn drdy_ready() -> Vec<SpiTransaction<u8>> {
        r(0x08, &[0x00])
    }

    // Init sequence shared by every test below: mclk_hz=4_915_200 ->
    // CLKDIV=1,CLK=1,FS=00 (50 Hz) -> Clock reg = 0x0C (matches the spec's
    // own worked example). Setup reg =
    // MODE_SELF_CAL|GAIN_1|BIPOLAR|UNBUFFERED|FSYNC_RUN = 0x40.
    fn init_seq() -> Vec<SpiTransaction<u8>> {
        let mut t = Vec::new();
        t.extend(w(&[0x20, 0x0C]));
        t.extend(w(&[0x10, 0x40]));
        t.extend(drdy_ready());
        t
    }

    #[test]
    fn init_sequence() {
        let mut t = init_seq();

        // read_raw / read_voltage: Channel 1, gain 1, bipolar.
        // Data Register CH1 read comm = REG_DATA|RW_READ|CH1 = 0x38.
        // code=0xC000 (49152) -> ((49152-32768)/32768)*(2.5/1) = 1.25 V
        t.extend(drdy_ready());
        t.extend(r(0x38, &[0xC0, 0x00]));
        t.extend(drdy_ready());
        t.extend(r(0x38, &[0xC0, 0x00]));

        let mut sensor = AD7705Minimal::new(SpiMock::new(&t), 2.5, MCLK_4_9152MHZ).expect("init");
        assert_eq!(sensor.read_raw().unwrap(), 0xC000);
        assert!((sensor.read_voltage().unwrap() - 1.25).abs() < 1e-6);
        sensor.spi.done();
    }

    #[test]
    fn configure_channel2_independent_of_channel1() {
        // Regression test for a driver bug found while writing this test:
        // configure() only updated the shared gain/bipolar/buffered fields
        // when channel==1, so read_voltage_channel(2) silently converted
        // using channel 1's gain/bipolar instead of channel 2's. A second,
        // separate bug: configure_clock() was hardcoded to always write
        // Channel 1's Clock Register, even when configuring channel 2.
        let mut t = init_seq();

        // configure(2, gain=4, bipolar=false, buffered=true, 250 Hz):
        // Clock reg CH2 (comm=0x21): CLKDIV=1,CLK=1,FS=index(250)=2 -> 0x0E
        // Setup reg CH2 (comm=0x11): MODE_NORMAL|GAIN_4(0x10)|UNIPOLAR(0x04)|BUFFERED(0x02) = 0x16
        t.extend(w(&[0x21, 0x0E]));
        t.extend(w(&[0x11, 0x16]));

        // Data Register CH2 read comm = REG_DATA|RW_READ|CH2 = 0x39.
        // code=0x8000 (32768), gain=4, unipolar -> (32768/65536)*(2.5/4) = 0.3125 V
        t.extend(drdy_ready());
        t.extend(r(0x39, &[0x80, 0x00]));

        // Channel 1 was never configured -> still uses the ctor default
        // (gain 1, bipolar), unaffected by channel 2's configure() above.
        t.extend(drdy_ready());
        t.extend(r(0x38, &[0xC0, 0x00]));

        let mut full = AD7705Full::new(SpiMock::new(&t), 2.5, MCLK_4_9152MHZ).expect("init");
        full.configure(2, 4, false, true, 250).unwrap();
        assert!((full.read_voltage_channel(2).unwrap() - 0.3125).abs() < 1e-6);
        assert!((full.read_voltage_channel(1).unwrap() - 1.25).abs() < 1e-6);

        // configure() with an invalid channel/gain is a silent no-op in this
        // driver (Ok(()) without any SPI activity) -- no transactions
        // queued for these, so any unexpected access would panic.
        full.configure(3, 1, true, false, 50).unwrap();
        full.configure(1, 3, true, false, 50).unwrap();

        full.inner.spi.done();
    }

    #[test]
    fn calibration_uses_configured_channel_state() {
        let mut t = init_seq();
        t.extend(w(&[0x21, 0x0E]));
        t.extend(w(&[0x11, 0x16]));

        // self_calibrate(2): setup = MODE_SELF_CAL(0x40)|GAIN_4(0x10)|UNIPOLAR(0x04)|BUFFERED(0x02) = 0x56
        // -- channel 2's configured state, not channel 1's defaults.
        t.extend(w(&[0x11, 0x56]));
        t.extend(drdy_ready());

        // system_calibrate_zero(1) / system_calibrate_full(1): channel 1's
        // untouched defaults (gain 1, bipolar).
        t.extend(w(&[0x10, 0x80]));  // MODE_ZERO_SYS|GAIN_1|BIPOLAR
        t.extend(drdy_ready());
        t.extend(w(&[0x10, 0xC0]));  // MODE_FULL_SYS|GAIN_1|BIPOLAR
        t.extend(drdy_ready());

        let mut full = AD7705Full::new(SpiMock::new(&t), 2.5, MCLK_4_9152MHZ).expect("init");
        full.configure(2, 4, false, true, 250).unwrap();
        full.self_calibrate(2).unwrap();
        full.system_calibrate_zero(1).unwrap();
        full.system_calibrate_full(1).unwrap();
        full.inner.spi.done();
    }

    #[test]
    fn calibration_registers_and_power_control() {
        let mut t = init_seq();

        // Zero-Scale reg CH1 read comm = REG_OFFSET|RW_READ|CH1 = 0x68.
        t.extend(r(0x68, &[0x12, 0x34, 0x56]));
        t.extend(w(&[0x60, 0xAB, 0xCD, 0xEF]));

        // Full-Scale reg CH1 read comm = REG_GAIN|RW_READ|CH1 = 0x78.
        t.extend(r(0x78, &[0x01, 0x02, 0x03]));
        t.extend(w(&[0x70, 0x04, 0x05, 0x06]));

        // standby(): comm(COMM,WRITE,CH1)|STBY_SLEEP = 0x04.
        t.extend(w(&[0x04]));

        // wakeup(): comm(COMM,WRITE,CH1)|STBY_RUN = 0x00, then wait_drdy.
        t.extend(w(&[0x00]));
        t.extend(drdy_ready());

        let mut full = AD7705Full::new(SpiMock::new(&t), 2.5, MCLK_4_9152MHZ).expect("init");
        assert_eq!(full.get_offset_calibration(1).unwrap(), 0x123456);
        full.set_offset_calibration(0xABCDEF, 1).unwrap();
        assert_eq!(full.get_gain_calibration(1).unwrap(), 0x010203);
        full.set_gain_calibration(0x040506, 1).unwrap();
        full.standby().unwrap();
        full.wakeup().unwrap();
        full.inner.spi.done();
    }
}
