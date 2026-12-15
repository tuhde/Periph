#!/usr/bin/env python3
"""Conformance checker for Si4702/Si4703 (comms category). See
specs/testing_framework.md, "Conformance Implementation", and
specs/comms/si4703_timing.conf for the timing bounds checked here.

Checks (see specs/comms/si4703.md, Timing Constraints):
  - powerup: from the write setting ENABLE to the first write setting TUNE or
    SEEK, >= powerup_min_ms (the chip needs 110 ms to power up).
  - xtal_startup: from the write setting XOSCEN to the write setting ENABLE,
    >= xtal_startup_min_ms (500 ms crystal oscillator start-up; only seen with
    the crystal oscillator option).

Both key off the named annotation pairs emitted by sigrok/si4703/pd.py
(powerup_start/_done, xtal_startup_start/_done).

Usage (invoked by each language's platform script's run_conformance(), not
directly). Reads SIGROK_DRIVER/SIGROK_CONN/SIGROK_CHANNELS from the
environment (set from the per-chip case block for comms/si4703).
"""
import argparse
import os
import subprocess
import sys
import time
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent.parent
sys.path.insert(0, str(REPO_ROOT / 'conformance'))
import _sigrok_conformance as sc  # noqa: E402

TIMING_CONF = REPO_ROOT / 'specs' / 'comms' / 'si4703_timing.conf'
DECODER_ID = 'si4703'

CHECKS = {
    'powerup': (
        lambda t: 'powerup_start' in t,
        lambda t: 'powerup_done' in t,
    ),
    'xtal_startup': (
        lambda t: 'xtal_startup_start' in t,
        lambda t: 'xtal_startup_done' in t,
    ),
}


def _reset_via_serial(port):
    """Toggle RTS/DTR to reset an already-flashed embedded board so its
    firmware's test sequence runs again inside the capture window - the
    same auto-reset trick cpp/read_serial_zephyr.py already uses for a
    fresh HIL run after flashing."""
    import serial
    s = serial.Serial(port, 115200, timeout=0.1)
    s.dtr = False
    s.rts = True
    time.sleep(0.1)
    s.rts = False
    time.sleep(0.05)
    s.close()


def build_trigger(args):
    """Return trigger(check_name) -> None: drives one real Si4703 HIL
    run (construction performs the power-up sequence; the crystal start-up
    pair only appears with the crystal oscillator wiring) during the capture window.
    Which mechanism this is depends on how the calling script invoked us."""
    if args.binary:
        return lambda name: subprocess.run([args.binary], check=False)
    if args.port:
        return lambda name: _reset_via_serial(args.port)
    if args.mp_test:
        return lambda name: subprocess.run(
            ['mpremote', 'connect', args.mp_port, 'mount', args.mp_mount, 'run', args.mp_test],
            check=False)
    if args.cp_test:
        return lambda name: subprocess.run(
            [sys.executable, str(REPO_ROOT / 'python' / 'cp_runner.py'), args.cp_port, args.cp_test],
            check=False)
    if args.jbang_test:
        return lambda name: subprocess.run(['jbang', args.jbang_test], check=False)

    if args.lang == 'python':
        # Si4703 has a dedicated Linux HIL test (unlike ENS160/AHT21's
        # shared i2c_auto-based file) - test_linux.sh's run_hil() prefers
        # _test_linux.py, falling back to _test.py.
        test_file = REPO_ROOT / 'python' / 'tests' / 'comms' / 'si4703_test_linux.py'
        return lambda name: subprocess.run(
            [sys.executable, str(test_file)], check=False, cwd=str(REPO_ROOT / 'python'))
    if args.lang == 'nodejs':
        test_file = REPO_ROOT / 'nodejs' / 'tests' / 'comms' / 'si4703_test.js'
        return lambda name: subprocess.run(['node', str(test_file)], check=False)

    raise SystemExit(f"ERROR: don't know how to trigger a transaction for --lang {args.lang}")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--lang', required=True)
    parser.add_argument('--binary')
    parser.add_argument('--port')
    parser.add_argument('--serial-timeout', type=float, default=20)
    parser.add_argument('--mp-port')
    parser.add_argument('--mp-mount')
    parser.add_argument('--mp-test')
    parser.add_argument('--cp-port')
    parser.add_argument('--cp-test')
    parser.add_argument('--jbang-test')
    args = parser.parse_args()

    sigrok_driver = os.environ.get('SIGROK_DRIVER')
    sigrok_channels = os.environ.get('SIGROK_CHANNELS')
    if not sigrok_driver or not sigrok_channels:
        print("ERROR: SIGROK_DRIVER and SIGROK_CHANNELS must be set "
              "(testconfig_wiring's per-chip case block for comms/si4703) "
              "to run conformance checks.", file=sys.stderr)
        sys.exit(2)
    sigrok_conn = os.environ.get('SIGROK_CONN') or None

    trigger = build_trigger(args)
    rc = sc.run_checks('Si4703', DECODER_ID, sigrok_channels, CHECKS, trigger,
                        str(TIMING_CONF), sigrok_driver, sigrok_conn)
    sys.exit(rc)


if __name__ == '__main__':
    main()
