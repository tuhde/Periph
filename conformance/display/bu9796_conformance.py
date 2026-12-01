#!/usr/bin/env python3
"""Conformance checker for BU9796 (display category). See
specs/testing_framework.md, "Conformance Implementation", and
specs/display/bu9796_timing.conf for the timing bound checked here.

Checks (see specs/display/bu9796.md, Timing Constraints):
  - poweron_ready: from power-on to the first START, >=
    poweron_ready_min_us (the datasheet start sequence waits >= 100 us
    after VDD rises before the first I2C transaction). No dedicated power-sense channel exists in
    this repo's testconfig_wiring (only SCL/SDA are captured), so this is
    measured from capture start to the first decoded transaction of any
    kind - the operator is expected to power the board right as the
    capture begins. See find_delta_samples()'s is_start=None case in
    _sigrok_conformance.py - the same pattern
    conformance/environmental/aht21_conformance.py's own poweron_ready
    check uses (BU9796 has no other bus-checked timing constraint: the
    display-on to display-off minimum of one frame is flagged by the
    decoder itself when the samplerate is known, and VDD/VLCD sequencing
    is not visible on SCL/SDA).

Usage (invoked by each language's platform script's run_conformance(), not
directly): see build_trigger() below for the --lang-specific flags. Reads
SIGROK_DRIVER/SIGROK_CONN/SIGROK_CHANNELS from the environment (set by the
calling script from testconfig_wiring/testconfig's per-chip case block for
display/bu9796 - see specs/testing_framework.md, "Chip Wiring and Sigrok
Configuration").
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

TIMING_CONF = REPO_ROOT / 'specs' / 'display' / 'bu9796_timing.conf'
DECODER_ID = 'bu9796'

CHECKS = {
    'poweron_ready': (
        None,  # start = capture start, see module docstring
        lambda t: True,  # first decoded transaction of any kind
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
    """Return trigger(check_name) -> None. poweron_ready needs the operator
    to physically power-cycle the display (nothing else in this repo's
    tooling can do that) rather than re-running the HIL binary/board reset
    every other check would use, so it gets its own branch regardless of
    --lang - see conformance/environmental/aht21_conformance.py's identical
    poweron_ready handling."""
    def rerun():
        if args.binary:
            subprocess.run([args.binary], check=False)
        elif args.port:
            _reset_via_serial(args.port)
        elif args.mp_test:
            subprocess.run(['mpremote', 'connect', args.mp_port, 'mount', args.mp_mount,
                             'run', args.mp_test], check=False)
        elif args.cp_test:
            subprocess.run([sys.executable, str(REPO_ROOT / 'python' / 'cp_runner.py'),
                             args.cp_port, args.cp_test], check=False)
        elif args.jbang_test:
            subprocess.run(['jbang', args.jbang_test], check=False)
        elif args.lang == 'python':
            # BU9796 has a dedicated Linux HIL test - test_linux.sh's
            # run_hil() prefers _test_linux.py, falling back to _test.py.
            subprocess.run([sys.executable,
                             str(REPO_ROOT / 'python' / 'tests' / 'display' / 'bu9796_test_linux.py')],
                            check=False, cwd=str(REPO_ROOT / 'python'))
        elif args.lang == 'nodejs':
            subprocess.run(['node', str(REPO_ROOT / 'nodejs' / 'tests' / 'display' / 'bu9796_test.js')],
                            check=False)
        else:
            raise SystemExit(f"ERROR: don't know how to trigger a transaction for --lang {args.lang}")

    def trigger(name):
        print('=== Power-cycle the BU9796 now (capture is running) ===', file=sys.stderr)
        time.sleep(args.serial_timeout if args.port else 1.0)

    return trigger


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
              "(testconfig_wiring's per-chip case block for display/bu9796) "
              "to run conformance checks.", file=sys.stderr)
        sys.exit(2)
    sigrok_conn = os.environ.get('SIGROK_CONN') or None

    trigger = build_trigger(args)
    rc = sc.run_checks('BU9796', DECODER_ID, sigrok_channels, CHECKS, trigger,
                        str(TIMING_CONF), sigrok_driver, sigrok_conn)
    sys.exit(rc)


if __name__ == '__main__':
    main()
