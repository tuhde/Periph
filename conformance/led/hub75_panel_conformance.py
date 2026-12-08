#!/usr/bin/env python3
"""Conformance checker for the HUB75 panel (led category). See
specs/testing_framework.md, "Conformance Implementation", and
specs/led/hub75_panel_timing.conf for the bounds checked here.

Checks (see specs/led/hub75_panel.md, Timing Constraints):
  - blanking: OE high between two slots, >= blanking_ns.
  - refresh: period of one refresh, <= 1 / min_refresh_hz.

The panel has no chip decoder: the `hub75` transport decoder
(sigrok/hub75/pd.py) consumes the logic lines directly and emits the
blanking_start/end and refresh_start/end markers in its `timing` row. A refresh
starts when the row address wraps, so at least one address channel is needed.

Reads SIGROK_DRIVER/SIGROK_CONN/SIGROK_CHANNELS from the environment, e.g.
SIGROK_CHANNELS="D0=CLK,D1=LAT,D2=OE,D3=A,D4=B,D5=C,D6=D". The data lines are
not needed.

The hardware tests keep the panel refreshing for two seconds; the trigger
(re)starts one of them while the capture is running.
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

TIMING_CONF = REPO_ROOT / 'specs' / 'led' / 'hub75_panel_timing.conf'

CHECKS = {
    'blanking': (
        lambda t: 'blanking_start' in t,
        lambda t: 'blanking_end' in t,
    ),
    'refresh': (
        lambda t: 'refresh_start' in t,
        lambda t: 'refresh_end' in t,
    ),
}


def _reset_via_serial(port):
    """Toggle RTS/DTR to reset a flashed board so its test runs again."""
    import serial
    s = serial.Serial(port, 115200, timeout=0.1)
    s.dtr = False
    s.rts = True
    time.sleep(0.1)
    s.rts = False
    time.sleep(0.05)
    s.close()


def build_trigger(args):
    """Return trigger(check_name) -> None, which makes the panel refresh."""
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
    raise SystemExit(f"ERROR: don't know how to start a refresh for --lang {args.lang}")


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
              "(testconfig_wiring's per-chip case block for led/hub75_panel) "
              "to run conformance checks.", file=sys.stderr)
        sys.exit(2)
    sigrok_conn = os.environ.get('SIGROK_CONN') or None

    trigger = build_trigger(args)
    rc = sc.run_checks('HUB75 panel', None, sigrok_channels, CHECKS, trigger,
                       str(TIMING_CONF), sigrok_driver, sigrok_conn,
                       protocol='hub75', extra_decoder_opts=':show_columns=no')
    sys.exit(rc)


if __name__ == '__main__':
    main()
