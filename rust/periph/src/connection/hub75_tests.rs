//! Host tests of the HUB75 connection: test vectors, timing and state handling.

use std::vec;
use std::vec::Vec;

use embedded_hal::digital::{ErrorType, OutputPin};

use super::hub75::mock::MockEngine;
use super::hub75::*;

#[test]
fn timing_reference_values() {
    let references = [
        (64, 16, 10_000_000, 24, 101, 15, 150),
        (64, 16, 20_000_000, 48, 102, 28, 153),
        (256, 16, 20_000_000, 47, 100, 31, 144),
        (64, 32, 10_000_000, 11, 106, 7, 144),
        (256, 32, 20_000_000, 21, 103, 15, 128),
    ];
    for (columns, scan, clock, sep_base, sep_hz, str_base, str_hz) in references {
        for (mode, base, hz) in [(OeMode::Separate, sep_base, sep_hz), (OeMode::Stream, str_base, str_hz)] {
            let t = timing(mode, columns, scan, 8, clock, 100, 400).unwrap();
            assert_eq!(t.base, base, "{mode:?} {columns}x{scan} @{clock}");
            assert_eq!((clock as u64 + t.frame_period / 2) / t.frame_period, hz);
        }
    }
    assert!(timing(OeMode::Separate, 64, 16, 8, 100_000, 100, 400).is_none());
    assert!(timing(OeMode::Stream, 64, 16, 8, 100_000, 100, 400).is_none());
    assert_eq!(
        [on_time(24, 255), on_time(24, 128), on_time(1, 127), on_time(1, 128)],
        [24, 12, 0, 1]
    );
}

#[test]
fn stream_control_keeps_binary_weights() {
    for (columns, scan, depth, brightness, swap) in
        [(64u32, 16u32, 8u8, 255u8, 0u32), (64, 32, 8, 255, 1), (256, 32, 8, 100, 0), (64, 8, 4, 255, 0)]
    {
        let t = timing(OeMode::Stream, columns, scan, depth, 20_000_000, 100, 400).unwrap();
        let mut buffer = vec![0x2Au16; (columns * scan) as usize * depth as usize];
        stream_control(&mut buffer, columns, scan, depth, &t, brightness, swap);
        let mut lit = vec![0u32; (scan * depth as u32) as usize];
        let mut latched: Option<usize> = None;
        let mut period = 0u64;
        for frame in 0..2 {
            for row in 0..scan {
                for p in 0..depth {
                    let reps = if p > t.k { 1 << (p - t.k) } else { 1 };
                    for _ in 0..reps {
                        for x in 0..columns {
                            let index = (row * depth as u32 + p as u32) * columns + (x ^ swap);
                            let word = buffer[index as usize];
                            assert_eq!(word & 0x3F, 0x2A);
                            assert_eq!((word >> 6) & 1 == 1, x == columns - 1);
                            period += frame;
                            if frame == 1 && word & 0x80 == 0 {
                                let shown = latched.unwrap();
                                lit[shown] += 1;
                                assert_eq!(((word >> 8) & 31) as usize, shown / depth as usize);
                            }
                        }
                        latched = Some((row * depth as u32 + p as u32) as usize);
                    }
                }
            }
        }
        for (slot, &total) in lit.iter().enumerate() {
            let p = (slot % depth as usize) as u8;
            let reps: u32 = if p > t.k { 1 << (p - t.k) } else { 1 };
            assert_eq!(total, reps * on_time(t.base << p.min(t.k), brightness));
        }
        assert_eq!(period, t.frame_period);
    }
}

/// Pixels per level of one uniform 4x4 cell, as (level, count) pairs.
fn cell(depth: u8, value: u8, dither: Dither, gain: f32) -> Vec<(u16, usize)> {
    let mut planes = vec![0u8; 64 * 16 * depth as usize];
    let mut tables = [0u16; TABLE_WORDS];
    let mut connection = Hub75Connection::new(MockEngine::new(&mut planes), 10_000_000, &mut tables);
    let config = PanelConfig {
        bit_depth: depth,
        dither,
        gain: [gain; 3],
        min_refresh_hz: 50,
        ..Default::default()
    };
    connection.start(&config).unwrap();
    connection.write_frame(&vec![value; connection.frame_bytes()]).unwrap();
    let mut levels: Vec<u16> =
        (0..16).map(|i| connection.engine().level(i % 4, i / 4, 0)).collect();
    levels.sort_unstable();
    let mut counts: Vec<(u16, usize)> = Vec::new();
    for level in levels {
        match counts.last_mut() {
            Some(last) if last.0 == level => last.1 += 1,
            _ => counts.push((level, 1)),
        }
    }
    counts
}

#[test]
fn conversion_vectors() {
    assert_eq!(table_value(8, 1.0, 2.2, 10), 7);
    assert_eq!(table_value(8, 1.0, 2.2, 15), 16);
    assert_eq!(table_value(8, 1.0, 2.2, 64), 390);
    assert_eq!(table_value(8, 1.0, 2.2, 255), 8160);
    assert_eq!(table_value(6, 1.0, 2.2, 128), 443);
    assert_eq!(table_value(8, 0.5, 2.2, 128), 896);
    assert_eq!(table_value(8, 0.5, 2.2, 255), 4080);
    let vectors: [(u8, u8, f32, &[(u16, usize)], &[(u16, usize)]); 7] = [
        (8, 10, 1.0, &[(0, 16)], &[(0, 12), (1, 4)]),
        (8, 15, 1.0, &[(1, 16)], &[(0, 8), (1, 8)]),
        (8, 64, 1.0, &[(12, 16)], &[(12, 13), (13, 3)]),
        (8, 255, 1.0, &[(255, 16)], &[(255, 16)]),
        (6, 128, 1.0, &[(14, 16)], &[(13, 2), (14, 14)]),
        (8, 128, 0.5, &[(28, 16)], &[(28, 16)]),
        (8, 255, 0.5, &[(128, 16)], &[(127, 8), (128, 8)]),
    ];
    for (depth, value, gain, none, ordered) in vectors {
        assert_eq!(cell(depth, value, Dither::None, gain), none, "none D={depth} v={value}");
        assert_eq!(cell(depth, value, Dither::Ordered, gain), ordered, "ordered D={depth} v={value}");
    }
}

#[test]
fn chain_correction_maps_columns_to_panels() {
    let mut planes = vec![0u8; 96 * 8 * 8];
    let mut tables = [0u16; 3 * TABLE_WORDS];
    let mut connection = Hub75Connection::new(MockEngine::new(&mut planes), 10_000_000, &mut tables);
    let correction = [
        Correction { gain: Some([0.5, 1.0, 1.0]), ..Default::default() },
        Correction::default(),
        Correction { gamma: Some([2.0; 3]), ..Default::default() },
    ];
    connection
        .start(&PanelConfig {
            width: 32,
            height: 16,
            chain: 3,
            gamma: [1.0; 3],
            panel_correction: Some(&correction),
            ..Default::default()
        })
        .unwrap();
    assert_eq!((connection.columns(), connection.rows()), (96, 16));
    connection.write(&vec![128; connection.frame_bytes()]).unwrap();
    let engine = connection.engine();
    assert_eq!(engine.level(0, 0, 0), 64);
    assert_eq!(engine.level(40, 0, 0), 128);
    assert_eq!(engine.level(95, 0, 0), 64);
    assert_eq!(engine.level(95, 0, 1), 128);
}

#[test]
fn driver_init_sequence() {
    let mut planes = vec![0u8; 32 * 8 * 8];
    let mut tables = [0u16; TABLE_WORDS];
    let mut connection = Hub75Connection::new(MockEngine::new(&mut planes), 10_000_000, &mut tables);
    connection
        .start(&PanelConfig {
            width: 32,
            height: 16,
            driver_init: &[(0xFFC0, 11), (0x0040, 12)],
            ..Default::default()
        })
        .unwrap();
    let engine = connection.engine();
    assert_eq!(engine.init_count, 64);
    for i in 0..64usize {
        let (word, latch) = if i < 32 { (0xFFC0u16, 11) } else { (0x0040, 12) };
        let data = if (word >> (15 - i % 16)) & 1 == 1 { 0x3F } else { 0 };
        let lat = if i % 32 >= 32 - latch { 0x40 } else { 0 };
        assert_eq!(engine.init_clocks[i], data | lat, "clock {i}");
    }
}

fn start_error(config: PanelConfig<'_>, clock: u32) -> Option<Error> {
    let mut planes = vec![0u8; 64 * 1024];
    let mut tables = [0u16; TABLE_WORDS];
    let mut connection = Hub75Connection::new(MockEngine::new(&mut planes), clock, &mut tables);
    connection.start(&config).err()
}

#[derive(Default)]
struct Pin(Option<bool>);

impl ErrorType for Pin {
    type Error = core::convert::Infallible;
}

impl OutputPin for Pin {
    fn set_low(&mut self) -> Result<(), Self::Error> {
        self.0 = Some(false);
        Ok(())
    }
    fn set_high(&mut self) -> Result<(), Self::Error> {
        self.0 = Some(true);
        Ok(())
    }
}

#[test]
fn errors_and_state() {
    let base = PanelConfig::default();
    assert_eq!(start_error(base, 10_000_000), None);
    for config in [
        PanelConfig { width: 0, ..base },
        PanelConfig { height: 48, ..base },
        PanelConfig { scan: Some(3), ..base },
        PanelConfig { scan: Some(32), ..base },
        PanelConfig { bit_depth: 11, ..base },
        PanelConfig { gamma: [0.0; 3], ..base },
        PanelConfig { gain: [1.5; 3], ..base },
        PanelConfig { min_refresh_hz: 0, ..base },
        PanelConfig { panel_correction: Some(&[Correction { gamma: None, gain: None }; 2]), ..base },
        PanelConfig { width: 40, driver_init: &[(0xFFC0, 11)], ..base },
    ] {
        assert_eq!(start_error(config, 10_000_000), Some(Error::InvalidConfig), "{config:?}");
    }
    assert_eq!(start_error(base, 26_000_000), Some(Error::InvalidConfig));
    assert_eq!(
        start_error(PanelConfig { min_refresh_hz: 60_000, ..base }, 10_000_000),
        Some(Error::RefreshTooSlow)
    );

    let mut planes = vec![0u8; 100];
    let mut tables = [0u16; TABLE_WORDS];
    let mut small = Hub75Connection::new(MockEngine::new(&mut planes), 10_000_000, &mut tables);
    assert_eq!(small.start(&base), Err(Error::OutOfMemory));
    assert_eq!(small.start(&base), Err(Error::WrongState));
    let mut planes = vec![0u8; 8192 * 2];
    let mut no_tables = [0u16; 10];
    let mut small = Hub75Connection::new(MockEngine::new(&mut planes), 10_000_000, &mut no_tables);
    assert_eq!(small.start(&base), Err(Error::OutOfMemory));
    let mut planes = vec![0u8; 8192 * 2];
    let mut tables = [0u16; TABLE_WORDS];
    let mut engine = MockEngine::new(&mut planes);
    engine.address_lines = 3;
    let mut missing = Hub75Connection::new(engine, 10_000_000, &mut tables);
    assert_eq!(missing.start(&base), Err(Error::InvalidPins));

    let mut en = Pin::default();
    let mut planes = vec![0u8; 8192 * 2];
    let mut tables = [0u16; TABLE_WORDS];
    {
        let mut connection =
            Hub75Connection::new(MockEngine::new(&mut planes), 10_000_000, &mut tables)
                .with_en_pin(&mut en, true);
        assert_eq!(connection.write_frame(&[0]), Err(Error::WrongState));
        connection.start(&PanelConfig { max_clock_hz: 5_000_000, ..base }).unwrap();
        assert_eq!(connection.clock_hz(), 5_000_000);
        assert_eq!(connection.start(&base), Err(Error::WrongState));
        let frame = vec![255u8; connection.frame_bytes()];
        connection.write_frame(&frame).unwrap();
        assert_eq!(connection.write_frame(&frame[1..]), Err(Error::BadFrameSize));
        assert_eq!(connection.read(&mut [0]), Err(Error::Unsupported));
        assert_eq!(connection.write_read(&[0], &mut [0]), Err(Error::Unsupported));
        connection.disable();
        assert_eq!(connection.engine().brightness, 0);
        connection.write_frame(&vec![0; connection.frame_bytes()]).unwrap();
        assert_eq!(connection.engine().frames, 1);
        connection.set_brightness(40).unwrap();
        assert_eq!(connection.engine().brightness, 0, "stays dark while disabled");
        connection.enable();
        assert_eq!(connection.engine().brightness, 40);
        assert_eq!(connection.engine().level(0, 0, 0), 255);
        connection.close();
        assert!(!connection.engine().running);
        assert_eq!(connection.clear(), Err(Error::WrongState));
    }
    assert_eq!(en.0, Some(true));
}
