# AGENTS.md

This file provides guidance to OpenCode when implementing chip and transport drivers in this repository.

Read [CLAUDE.md](CLAUDE.md) first for repo layout, category structure, and the Minimal/Full implementation pattern. Read [TESTING.md](TESTING.md) for the per-platform test runners and test-file templates. This file only covers what is specific to writing code.

## Role

OpenCode implements. It does not modify specs, datasheets, or CLAUDE.md.

OpenCode may extend an existing transport implementation by adding methods if a chip driver requires a capability not yet present. Any addition must be documented with the same inline format as the rest of the file (docstring / Doxygen / JSDoc / `///`) and must be consistent with the transport's interface contract in `specs/transport_<name>.md`.

The spec in `specs/<category>/<chip>.md` is the single source of truth. Implement exactly what it defines — no more, no less.

**Documentation is part of implementation.** A platform is not done until its driver, tests, examples, and inline documentation are all complete. Submitting code without documentation is the same as submitting incomplete code.

**The implementation checklist is mandatory.** Every chip and transport spec contains an `## Implementation Checklist` section. This is not optional reading — it is the definition of done. Open it before writing a single line of code and tick each box as the item is committed. The PR may not be opened until every box is ticked.

- Chip checklist: `specs/<category>/<chip>.md` → `## Implementation Checklist`
- Transport checklist: `specs/transport_<name>.md` → `## Implementation Checklist`
- Feature checklist: `specs/feature_<name>.md` → `## Implementation Checklist`

**Discovery registry.** Every new chip with I²C transport needs an entry in `registry/chips.json` (addresses, identity register or `null`, probe safety). Claude Code adds it during spec prep with `"driver": null`; when you implement the chip, set `driver` to the driver name (the spec stem), run `node registry/scripts/generate.js`, and commit the regenerated tables; CI fails on a missing entry or stale tables. See `specs/feature_i2c_discovery.md`.

**README chip table.** Claude Code adds the chip's row to the root `README.md` "Supported chips" table during spec prep with every language column left empty (a `-` would mean "deliberately never implemented", so do not use it for pending work). Flip each language's cell to `✓` when that language's implementation is complete.

## Finding the work

When given an issue number, find the "Ready for implementation" comment on that issue. It contains:

- **Spec** — path to the spec file (e.g. `specs/power/ina226.md`)
- **Stages** — which stages (Minimal, Full) are requested

Only pick up issues labelled `needs-implementation`. An issue labelled `needs-spec` is still waiting on Claude Code; do not start coding against it. An issue labelled `in-progress` is already being worked on.

## Branch naming

Do **not** commit directly to `main`. There is no `feature/<chip>` branch; the spec is already on `main`. Create your own implementation branch from `main`:

```
impl/<chip>/OC-<model>
```

- `<chip>` — lowercase chip or transport name (e.g. `ina226`, `neopixel`)
- `<model>` — the LLM you are running on, lowercase, hyphens for spaces (e.g. `gpt-4o`, `claude-sonnet-4-5`, `gemini-2-5-pro`)

Example: `impl/ina226/OC-gpt-4o`

Create your implementation branch from the current `main` and open a PR targeting `main` (with CI enabled) when done. Implementation branches stay untouched for later reimplementation by another model.

**Label the PR itself**, not just the issue: `gh pr edit <num> --add-label chip` (or `transport`), plus any `transport:*` labels the issue carries. GitHub's release-notes generator (`.github/release.yml`) groups the changelog by PR label, not issue label, so an unlabeled PR falls into the catch-all "Other Changes" section of the next release.

### Reimplementation by a different model

If the issue has already been implemented by another model, it may be reopened and its labels reset to `needs-implementation`. In that case, treat it as a fresh implementation: create a new `impl/<chip>/OC-<model>` branch from `main` using your own model name. Do not modify or build on the existing `impl/` branch from the previous model — leave it untouched.

## Pre-push checklist (CI failures seen in practice)

CI runs far more than compilation, and the embedded jobs (Pico SDK, ESP-IDF, STM32Cube) take 10+ minutes each. Run these locally before every push; PR #494 (BMA150) failed 10 jobs by skipping them.

1. **Regenerated files must be committed.** Run each generator without `--check`, then commit the result:
   - `node registry/scripts/validate.js --check` and `node registry/scripts/generate.js` (regenerates `cpp/src/discovery/DiscoveryRegistry.h` and the other language tables)
   - `node python/scripts/generate-readme.js`, `node rust/scripts/generate-readme.js`, `node cpp/scripts/generate-readme.js`, `node nodejs/scripts/generate-readmes.js`
   - `python/uiflow1/generate.sh`
2. **A new or changed registry entry needs the discovery tests updated in every language** (C++, Go, Rust, Node.js, Python, Java). Listing the chip as a candidate is not enough: decide whether the address now has an identity probe and whether a write-sensitive candidate sharing the address (e.g. PCF8574 at 0x38) makes the probe get skipped, and adjust the `no probes` / `ProbeSkipped` expectations. Run `go test ./periph/discovery/`, `cargo test --manifest-path rust/Cargo.toml -p periph --features std discovery`, and `cpp/scripts/build-all.sh linux`.
3. **Compile every language you touched.** For the JVM run `mvn -q compile` in `jvm/` (Java, Kotlin, Groovy). Check imports of helpers such as `it.uhde.periph.connection.Register`; compare with a sibling driver (e.g. `Adxl345Full`). Never rely on CI to find a missing import.
4. **C++ unit tests must not assert on the mock's whole write log.** Earlier writes (e.g. enabling a bit) make "bit not set" checks fail. Clear the log before the call under test, or assert on the last write.
5. **Never rewrite `specs/<category>/<chip>_timing.conf` wholesale.** The sigrok conformance checker reads its keys (e.g. `wake_up_max_ms`, `wake_up_samplerate`, `wake_up_capture_ms`); dropping them silently disables the check. Keep every existing key and put prose in comments.

## Issue label workflow

OpenCode is responsible for keeping the labels on its issue in sync with reality. Use `gh issue edit <num> --add-label X --remove-label Y`.

| State | Labels | When |
|-------|--------|------|
| Ready to start | `needs-implementation` | Set by Claude Code when the spec lands |
| Picked up | `in-progress` (remove `needs-implementation`) | First thing you do after creating your implementation branch |
| Minimal stage merged | `in-progress`, `stage:minimal` | After committing the Minimal stage on your implementation branch |
| Full stage merged | `in-progress`, `stage:minimal`, `stage:full` | After committing the Full stage |
| Finished | `done`, `needs-testing` (remove `in-progress`) | After all platforms across all stages are committed and the PR is open |

The `chip` / `transport` label stays on the issue throughout — those describe what the issue *is*, not its state.

## Where things go

Every chip is implemented across all six languages and every supported platform within each language, plus both the UIFlow 1 and UIFlow 2 Blockly blocks under Python — the two don't interoperate, so neither substitutes for the other. Replace `<chip>` with the lowercase chip name (e.g. `ina226`) and `<Chip>` with the title-case chip name (e.g. `INA226`).

| Artifact | Path |
|----------|------|
| Python driver (all 3 targets) | `python/periph/chips/<category>/<chip>.py` |
| Python examples | `python/examples/<category>/<chip>/{minimal,complete,demo}.py` |
| UIFlow 1 manifest + blocks | `python/uiflow1/<category>/<chip>/{<chip>.json,<chip>_*.py}` |
| UIFlow 1 generated `.m5b` | `python/uiflow1/<category>/<chip>/<chip>.m5b` — run `python/uiflow1/generate.sh` after any manifest/block edit and commit the output; CI's `generate.sh --check` fails the build if it's stale |
| UIFlow 2 wrapper class | `python/uiflow2/<category>/<chip>/<Chip>.py` — see `python/uiflow2/UIFLOW2_BLOCKS.md` for the YAML-docstring convention |
| UIFlow 2 exported `.m5b2` | `python/uiflow2/<category>/<chip>/<Chip>.m5b2` — built by hand in the UiFlow 2 web IDE's Block Designer (no generator, no CI check); commit the output alongside the wrapper class |
| C++ driver (all platforms) | `cpp/src/chips/<category>/<Chip>.h` and `<Chip>.cpp` |
| C++ Arduino examples | `cpp/examples/arduino/<category>/<Chip>/{minimal,complete,demo}/{minimal,complete,demo}.ino` |
| C++ Zephyr examples | `cpp/examples/zephyr/<category>/<Chip>/{minimal,complete,demo}/{main.cpp,CMakeLists.txt,prj.conf}` |
| C++ ESP-IDF examples | `cpp/examples/espidf/<category>/<Chip>/{minimal,complete,demo}/{CMakeLists.txt,sdkconfig.defaults,main/CMakeLists.txt,main/main.cpp}` |
| C++ Pico SDK examples | `cpp/examples/picosdk/<category>/<Chip>/{minimal,complete,demo}/{CMakeLists.txt,src/main.cpp}` |
| C++ STM32Cube examples | `cpp/examples/stm32cube/<category>/<Chip>/{minimal,complete,demo}/{CMakeLists.txt,Core/Src/main.cpp}` |
| Node.js driver | `nodejs/packages/periph/src/chips/<category>/<chip>.js` |
| Node.js examples | `nodejs/packages/periph/examples/<category>/<chip>/{minimal,complete,demo}.js` |
| Node-RED node | `nodejs/packages/node-red-contrib-periph-<category>/nodes/<chip>/{<chip>.js,<chip>.html}` |
| Node-RED demo flow | `nodejs/packages/node-red-contrib-periph-<category>/examples/<chip>/demo.json` |
| Rust driver (no_std, embedded-hal) | `rust/periph/src/chips/<category>/<chip>.rs` |
| Rust examples (Linux) | `rust/examples/linux/<category>/<chip>/{minimal,complete,demo}/{Cargo.toml,src/main.rs}` |
| Rust examples (ESP32-S3) | `rust/examples/embedded/esp32s3/<category>/<chip>/{minimal,complete,demo}/{Cargo.toml,src/main.rs,rust-toolchain.toml,.cargo/config.toml}` |
| JVM Java driver | `jvm/periph-java/src/main/java/it/uhde/periph/chips/<category>/<Chip>Minimal.java` and `<Chip>Full.java` |
| JVM Kotlin driver | `jvm/periph-kotlin/src/main/kotlin/it/uhde/periph/chips/<category>/<Chip>Minimal.kt` and `<Chip>Full.kt` |
| JVM Groovy driver | `jvm/periph-groovy/src/main/groovy/it/uhde/periph/chips/<category>/<Chip>Minimal.groovy` and `<Chip>Full.groovy` |
| JVM examples (Java) | `jvm/examples/java/<category>/<chip>/{Minimal,Complete,Demo}.java` |
| JVM examples (Kotlin) | `jvm/examples/kotlin/<category>/<chip>/{Minimal,Complete,Demo}.kt` |
| JVM examples (Groovy) | `jvm/examples/groovy/<category>/<chip>/{Minimal,Complete,Demo}.groovy` |
| Go driver | `go/periph/chips/<category>/<chip>.go` |
| Go examples (Linux host) | `go/examples/linux/<category>/<chip>/{minimal,complete,demo}/<tier>.go` |
| Go examples (TinyGo) | `go/examples/tinygo/<category>/<chip>/{minimal,complete,demo}/<tier>.go` |
| Sigrok decoder | `sigrok/<chip>/pd.py` and `sigrok/<chip>/__init__.py` |

For test file paths and runner scripts, see [TESTING.md](TESTING.md). When adding a chip, every platform's test must be added too — Linux, MicroPython, CircuitPython, Arduino, Zephyr, Node.js, Rust Linux, Rust ESP32-S3, JVM, Go Linux, and Go TinyGo.

Remove `.gitkeep` from a target directory when adding the first real file.

For chips with I²C or SMBus transport, add the chip's default I²C address to `chip_defaults`.

## Pre-push CI checklist (recurring failures)

Run these locally before pushing a chip branch; each has failed a chip PR before (BMA150, PR #494).

- **Generated files — regenerate, never hand-edit, then `--check`:** `node registry/scripts/generate.js` (also rewrites `cpp/src/discovery/DiscoveryRegistry.h`), `node {python,rust,cpp}/scripts/generate-readme.js`, `node nodejs/scripts/generate-readmes.js`, `python3 python/scripts/generate-mip-packages.py` (new `<chip>.json` + `package.json` files), `python/uiflow1/generate.sh`.
- **Discovery tests:** adding a chip to `registry/chips.json` changes the candidate list at its I²C address. Update the expected candidates in all four `discovery` unit tests (C++, Go, Rust, Python). If another chip at that address is write-sensitive, probing is skipped (`write_sensitive_candidate`); assert that instead of "nothing to probe".
- **Unit-test mocks accumulate writes:** a mock's `writes()` holds every write since construction. For "set X false/off" checks look at the *last* write to the register, not "any write has the bit set".
- **CMake relative paths differ by depth:** `cpp/tests/<cat>/<chip>_test_*` is 3 levels below `cpp/` (`../../..`); `cpp/examples/<platform>/<cat>/<Chip>/<tier>` is 5. Copy from a sibling of the *same kind* (test vs example), never across.
- **Clone a template chip from tracked files only:** when scaffolding a new chip from an existing one, enumerate the source with `git ls-files <template dir>`, never `os.walk`, `cp -r`, `glob('**')` or `shutil.copytree`. A recursive copy also takes whatever untracked junk sits in the template directory (stray `main/complete/`, sibling-chip folders, build output) and plants it in the new chip, where the next scaffold copies it again. In November 2026 this multiplied into more than 2,000 stray files across every language tree.
- **No stray untracked files:** before committing, run `git status --short` and check every `??` entry. Anything outside the new chip's own paths (see "Where things go") is debris: delete it rather than leaving it or committing it.
- **Pico SDK:** `project(<name> C CXX ASM)`, not `CXX` only.
- **ESP-IDF:** using `esp_timer_get_time()` needs both `#include "esp_timer.h"` and `esp_timer` in `main/CMakeLists.txt` `REQUIRES`.
- **Java:** import `it.uhde.periph.connection.Register` when using `Register.toSigned`. Build with `mvn -o -pl periph-connection,periph-java compile`.
- **Embedded builds are mandatory, not optional:** run `cpp/scripts/build-all.sh {picosdk,stm32cube,espidf} <Chip>` (filter is case-sensitive; use the `BMA150` form to catch examples as well as `bma150` tests). Toolchain setup: see the local-SDK notes in the maintainer docs/TOOLCHAINS.md.
- **Run every language's own full test suite, not just the one you edited:** `mvn -o test` (builds Java + Kotlin + Groovy; a Java-only compile misses Kotlin/Groovy breakage), `go test ./...`, `cargo test -p periph --features std`, the `nodejs/` and `python/` `*_test_unit` files. Previous rounds failed in languages that were never run.
- **Also generated:** `node cpp/scripts/generate-keywords.js`, `node cpp/scripts/generate-periph-header.js`.
- **Port register bit-masks exactly:** read-modify-write masks must match the C++ reference (e.g. wake-up enable is bit 0, so mask `0xF8` or clear it explicitly; `0xF9` leaves it set). Copy the C++ reference mask logic, then port the C++ unit test's expectations too. Test multi-bit fields with a non-zero value (e.g. debounce counters: LG = INT_CTRL bits 3:2, HG = bits 5:4); tests that only use the default 0 hide shift bugs.
- **Group Spock/JUnit assertions per action:** after `sleep(); wake();` the last write reflects only `wake()`. Use separate `when:`/`then:` blocks.
- **Kotlin:** one `companion object` per class; Float vs Double constants must match their users; use `org.junit.jupiter.api.Assertions.*` like sibling tests.
- **Groovy:** `@CompileStatic` needs `import groovy.transform.CompileStatic` and goes on the class, not before `package`.
- **Disk:** `rust/target` can grow past 10 GB; delete it after a local workspace build (it is gitignored).
- **Never commit `target/`:** the ESP32-S3 test crates and examples are outside the workspace and each builds its own `target/` (~900 MB). `.gitignore` covers `rust/**/target/`; run `git ls-files | grep '/target/'` before pushing — it must print nothing.
- **C++ end-to-end:** `cpp/scripts/build-all.sh linux <chip>` and `... discovery`; also `go test ./periph/discovery/` and `cargo test -p periph --features std discovery`. Revert any `rust/Cargo.lock` churn.

## Connection interface

> **When implementing a transport:** open `specs/transport_<name>.md` first and work through its `## Implementation Checklist` top-to-bottom. Every platform listed there must be delivered before the PR is opened.

Chip drivers accept a single `Connection` object. `Connection` is not a wrapper — it's the renamed, expanded bus implementation itself (`I2CTransport` is now `I2CConnection`, etc.); chip drivers import and construct the concrete `*Connection` class directly. See `specs/feature_connection_design.md` for the full design (§4 covers the rename; §4.1 has the exact old→new mapping per language).

**Register-based chips accept `RegisterConnection`, not the bare `Connection`.** `I2CConnection`, `SMBusConnection`, and `SPIConnection` all implement `RegisterConnection`, which adds register-addressed access on top of `Connection`'s raw bytes; `SPIConnection` additionally takes the chip's register-addressing convention (read bit, optional multi-byte bit) at construction, so chip drivers never branch on bus type themselves. `I2CConnection`/`SMBusConnection` also take an optional register address width (1–4 bytes, big-endian, default 1) at construction, for chips like ADE7953 and VL53L0X/VL53L1X that address registers with more than one byte — SPI stays single-byte (§11 of the spec explains why). See `specs/feature_register_access_design.md` for the full design — required reading before implementing any new register-based chip. Chips with no register concept (HX711, NeoPixel, SiPo, DHTxx, UART-based GNSS, MFRC522's FIFO protocol) accept plain `Connection` and keep using `read(n)` / `write(data)` / `write_read(data, n)`.

Python and JS have no method overloading, and `I2CConnection`/`SMBusConnection` are shared concrete classes some existing chips already use for plain (non-register) `read(n)`/`write(data)` — e.g. PCF8575, PCF8574, MCP23017. Overloading `read`/`write` there by argument count would silently break those call sites, so the register API uses distinct names in those two languages (matching Go's existing `ReadReg`/`WriteReg`, same rationale). C++, Java, and Rust are unaffected (real overloading, or already-distinct free-function names).

```python
# Python
connection.read_reg(reg: int, length: int) -> bytes   # register-addressed, any bus
connection.write_reg(reg: int, data: bytes | int)      # register-addressed, any bus
```

```cpp
// C++ — same signatures on Arduino, Linux, Zephyr, ESP-IDF, Pico SDK, and STM32Cube
connection.read(uint8_t reg, uint8_t* buf, size_t len);
connection.write(uint8_t reg, const uint8_t* data, size_t len);
```

```js
// Node.js — camelCase, Buffers, async
await connection.readReg(reg, length)   // returns Buffer
await connection.writeReg(reg, data)    // data: Buffer | number
```

```rust
// Rust — no wrapper required; free functions generic over embedded-hal traits
register::read_register(&mut self.i2c, self.addr, REG_ADDR, &mut buf)?;
register::write_register(&mut self.i2c, self.addr, REG_ADDR, &data)?;
// SPI equivalents: register::spi_read_register / spi_write_register, given a
// SpiRegisterConvention (see specs/feature_register_access_design.md §6.4)
```

```go
// Go — conn is a connection.RegisterConnection; identical on Linux and TinyGo
raw, err := conn.ReadReg(regAddr, 2)
if err != nil {
    return 0, err
}
```

All register reads follow this pattern, using the shared `to_signed(value, bits)` helper
(per-language location in `specs/feature_register_access_design.md` §5) instead of inline
two's-complement math:

```python
# Python
raw   = self._conn.read_reg(REG_ADDR, 2)
value = (raw[0] << 8) | raw[1]                # big-endian, unsigned
value = to_signed(value, 16)                   # signed
```

```js
// Node.js
const raw   = await this._conn.readReg(REG_ADDR, 2);
const value = raw.readUInt16BE(0);             // unsigned
const value = raw.readInt16BE(0);              // signed
```

```rust
// Rust
let mut buf = [0u8; 2];
register::read_register(&mut self.i2c, self.addr, REG_ADDR, &mut buf)?;
let value = ((buf[0] as u16) << 8) | buf[1] as u16;   // unsigned
let value = value as i16;                              // signed
```

```go
// Go
raw, err := conn.ReadReg(regAddr, 2)
if err != nil {
    return 0, err
}
value := uint16(raw[0])<<8 | uint16(raw[1])          // unsigned
value := int16(uint16(raw[0])<<8 | uint16(raw[1]))   // signed
```

## Linux GPIO pin numbering

On Linux, any GPIO line number a connection takes (constructor arg, env var in a test, `testconfig` value) is a **gpiod line offset** — exactly the number shown by `gpioinfo`/`gpiodetect` for that chip, which on Raspberry Pi's `pinctrl-bcm2711` matches the BCM GPIO number directly. Never use header pin positions, and never use sysfs-style global offsets (`gpiochip512` base + BCM offset) when documenting, prompting for, or hardcoding a pin number — always check `gpioinfo` first. Node.js host GPIO access goes through [`opengpio`](https://www.npmjs.com/package/opengpio) (libgpiod character-device API, `{chip, line}` addressing), which uses this convention natively.

## Class structure

Full extends Minimal by **adding** API surface; it never re-implements what Minimal already does. The mechanism for "extends" varies by language:

```python
# Python — inheritance
class INA226Minimal:
    def __init__(self, connection): ...
    # store as self._conn

class INA226Full(INA226Minimal):
    def __init__(self, connection):
        super().__init__(connection)
```

```cpp
// C++ — public inheritance
class INA226Minimal {
public:
    INA226Minimal(Connection& conn, ...);
protected:
    Connection& _conn;
};
class INA226Full : public INA226Minimal {
public:
    INA226Full(Connection& conn, ...);
};
```

```js
// Node.js — ES class extends
class INA226Full extends INA226Minimal { /* only new methods */ }
module.exports = { INA226Minimal, INA226Full };
```

```rust
// Rust — composition, since Rust has no inheritance.
// Full owns a Minimal and re-exports its methods as one-line delegates,
// then adds its own. This is the Rust analog of "Full never duplicates Minimal".
pub struct Ina226Minimal<I2C> { conn: Connection<I2C>, addr: u8, ... }
pub struct Ina226Full<I2C>    { inner: Ina226Minimal<I2C>, mode: u8 }
impl<I2C: I2c> Ina226Full<I2C> {
    pub fn voltage(&mut self) -> Result<f32, I2C::Error> { self.inner.voltage() }
    // ... and Full-only methods below
}
```

```go
// Go — struct embedding, since Go has no inheritance either.
// Embedding promotes every one of Minimal's methods onto Full automatically —
// no delegate methods to write by hand, unlike Rust's composition.
type Ina226Full struct {
    Ina226Minimal
    mode uint8
}
func NewIna226Full(conn connection.Connection, rShunt, maxCurrent float64) (*Ina226Full, error) {
    m, err := NewIna226Minimal(conn, rShunt, maxCurrent)
    if err != nil {
        return nil, err
    }
    return &Ina226Full{Ina226Minimal: *m}, nil
}
// Full-only methods only — f.Voltage() is already promoted from the embedded Ina226Minimal
```

## Block devices

Storage chips (SD, SD NAND, SPI NOR, SPI NAND) follow `specs/feature_block_device.md`. Only the **Full**
class implements `BlockDevice`; the Minimal class stays the raw chip API. `BlockDevice` lives in a
`storage/` directory next to `connection/` in each language; chips never implement a filesystem.
Use the SPI optional extensions (`idle_clocks`, `set_speed`, `read_into`, `specs/transport_spi.md`) rather
than chip-private bit-banging. Every storage chip must pass the shared contract suite using the RAM mock.

## IO Expander drivers

IO expander chips follow the same two-stage pattern as other chips, but their primary API is a **GPIO facade**: the driver exposes individual `Pin` proxy objects that implement each platform's native GPIO interface. Users interact with pins exactly as they would with hardware GPIO.

The spec for every IO expander chip uses `specs/_template_chip_io_expander.md` instead of the standard chip template.

### Pin proxy pattern

The driver class (`<Chip>Minimal`, `<Chip>Full`) owns the connection and exposes a `pin(n)` factory. Each call returns a `Pin` proxy object that holds a back-reference to the driver and the pin index. Pin objects do not cache state — every read/write goes to the chip over the connection.

Platform details follow.

### Python — MicroPython

Implement an inner `Pin` class in the same file as the driver. It mirrors `machine.Pin` so existing code that accepts a `machine.Pin` also accepts an IO expander pin.

```python
class PCF8574Minimal:
    IN  = 0
    OUT = 1
    PULL_UP = 2
    IRQ_RISING  = 0x01
    IRQ_FALLING = 0x02

    def pin(self, n):
        return self._Pin(self, n)

    class _Pin:
        def __init__(self, chip, n, mode=0):
            self._chip = chip
            self._n = n
            self._mode = mode

        def init(self, mode, pull=None): ...
        def value(self, x=None):
            if x is None:
                return (self._chip.read_port(self._n // 8) >> (self._n % 8)) & 1
            else:
                self._chip._set_pin(self._n, x)
        def on(self):     self.value(1)
        def off(self):    self.value(0)
        def toggle(self): self.value(1 - self.value())
```

Full adds `watch(handler, trigger)` / `unwatch()` to the pin proxy. Interrupt delivery on MicroPython uses the chip's INT pin; pass a `MicroPythonPin` as `int_pin` in the `Connection` constructor and it will be available as `self._conn.int_pin` inside the driver.

### Python — CircuitPython

Implement a `_Pin` class matching `digitalio.DigitalInOut`. Mirror the property names exactly so the pin is a drop-in for CircuitPython GPIO:

```python
import digitalio

class _Pin:
    def __init__(self, chip, n):
        self._chip = chip
        self._n = n
        self._direction = digitalio.Direction.INPUT

    @property
    def direction(self): return self._direction
    @direction.setter
    def direction(self, d):
        self._direction = d
        self._chip._set_direction(self._n, d == digitalio.Direction.OUTPUT)

    @property
    def value(self):
        return bool((self._chip.read_port(self._n // 8) >> (self._n % 8)) & 1)
    @value.setter
    def value(self, v): self._chip._set_pin(self._n, int(v))

    def switch_to_input(self, pull=None): self.direction = digitalio.Direction.INPUT
    def switch_to_output(self, value=False, drive_mode=digitalio.DriveMode.PUSH_PULL):
        self.direction = digitalio.Direction.OUTPUT
        self.value = value
    def deinit(self): pass
```

Full adds `pull` and `drive_mode` properties.

### Python — Linux

Use the same `_Pin` interface as MicroPython (not CircuitPython) so a single mental model covers both embedded targets. The Linux target is host-only; if the chip supports interrupts, deliver them via `LinuxPollingPin` (5 ms thread) by default when `Connection.int_pin` is `None`, or via `LinuxSysfsPin` when a GPIO number is wired.

### C++

Define `IOExpanderPin` as a nested class (or a separate header `IOExpanderPin.h` if it grows large). Reuse Arduino GPIO constants so the API is immediately familiar:

```cpp
class PCF8574Minimal {
public:
    class IOExpanderPin {
    public:
        IOExpanderPin(PCF8574Minimal& chip, uint8_t n) : _chip(chip), _n(n) {}
        void mode(uint8_t m);        // INPUT, OUTPUT, INPUT_PULLUP
        void write(uint8_t v);       // HIGH, LOW
        uint8_t read();
        void high()   { write(HIGH); }
        void low()    { write(LOW);  }
        void toggle() { write(!read()); }
    private:
        PCF8574Minimal& _chip;
        uint8_t _n;
    };

    IOExpanderPin pin(uint8_t n) { return IOExpanderPin(*this, n); }
};
```

The same `IOExpanderPin` class compiles on Arduino, Linux GCC, Zephyr, ESP-IDF, Pico SDK, and STM32Cube. Use `#ifdef __linux__` or `#ifdef CONFIG_GPIO` only where interrupt delivery differs (Linux: `poll()` thread; Zephyr: `gpio_add_callback()`).

Full adds `attachInterrupt(void (*handler)(void), uint8_t mode)` / `detachInterrupt()` to `IOExpanderPin`. `mode` uses Arduino constants: `RISING`, `FALLING`, `CHANGE`, `HIGH`, `LOW`.

### Node.js

Implement a `_Pin` class with `read()`/`write()` methods. These are `async` (returning Promises), not the synchronous `readSync()`/`writeSync()` `onoff` `Gpio` uses, nor opengpio's synchronous `.value` — `Connection.read()`/`write()` are async everywhere (needed so UART shares one contract with I2C/SPI/SMBus), so a synchronous pin proxy can no longer correctly return a live bus value. This means IO-expander pin proxies are not directly drop-in `opengpio` `Input`/`Output` substitutes; that trade-off was deliberate (see `specs/feature_connection_design.md`):

```js
class _Pin {
    constructor(chip, n, direction) {  // direction: 'in' | 'out', fixed for the pin's lifetime
        this._chip = chip;
        this._n = n;
        this._direction = direction;
    }
    get direction() { return this._direction; }
    async read()          { return (await this._chip._readPort(this._n >> 3) >> (this._n & 7)) & 1; }
    async write(v)        { await this._chip._setPin(this._n, v); }
    stop()                {}   // no-op; shadow register state lives on the chip instance
}
```

Full adds `watch(handler, trigger)` / `unwatch()` to the pin proxy. Interrupt delivery uses `this._conn.intPin` (an `EpollInputPin` or `PollingInputPin`); if `intPin` is null, `on_interrupt` falls back to a 5 ms polling interval.

**`asGpio()` — opengpio interop facade.** Add `asGpio()` to `_Pin`, returning a synchronous object matching the [`opengpio`](https://www.npmjs.com/package/opengpio) `Input`/`Output` shape (boolean `.value` getter/setter, fixed `direction`, `stop()`), so a pin can be passed anywhere real opengpio-shaped GPIO is expected — e.g. as `enPin` in a `Connection`, or as one of `SiPoConnection`'s/`HX711Connection`'s bit-banged GPIO lines (both of those, and `UARTConnection`'s RS-485 DE pin, take real opengpio `Input`/`Output` objects addressed by `{chip, line}`, replacing the deprecated sysfs-based `onoff`). Output-direction facades read back the shadow register directly (authoritative — nothing else changes an output pin's logical state) and write through fire-and-forget; input-direction facades are backed by a 5 ms background poll refreshing a cached value, so `.value` there is eventually consistent, not a live bus read like the pin's own `read()`.

### Rust

The driver wraps its I2C bus in `core::cell::RefCell<I2C>` so multiple `Pin` objects can hold a shared `&'_` reference without fighting the borrow checker. Each pin operation borrows and releases the `RefCell` atomically — this is single-threaded and safe on embedded targets, but must not be used from multiple ISR contexts simultaneously (document this with a `# Safety` note).

```rust
use core::cell::RefCell;
use embedded_hal::i2c::I2c;
use embedded_hal::digital::{OutputPin, InputPin, Error, ErrorType};

pub struct Pcf8574Minimal<I2C> {
    i2c: RefCell<I2C>,
    addr: u8,
    out_state: u8,
}

pub struct ExPin<'a, I2C> {
    chip: &'a Pcf8574Minimal<I2C>,
    n: u8,
}

impl<I2C> Pcf8574Minimal<I2C> {
    pub fn pin(&self, n: u8) -> ExPin<'_, I2C> { ExPin { chip: self, n } }
}

impl<I2C: I2c> ErrorType for ExPin<'_, I2C> {
    type Error = I2C::Error;
}

impl<I2C: I2c> OutputPin for ExPin<'_, I2C> {
    fn set_high(&mut self) -> Result<(), I2C::Error> { self.chip.set_pin(self.n, true) }
    fn set_low(&mut self)  -> Result<(), I2C::Error> { self.chip.set_pin(self.n, false) }
}

impl<I2C: I2c> InputPin for ExPin<'_, I2C> {
    fn is_high(&mut self) -> Result<bool, I2C::Error> { ... }
    fn is_low(&mut self)  -> Result<bool, I2C::Error> { ... }
}
```

Full adds `embedded_hal::digital::StatefulOutputPin` where the chip can read back output latch state.

Re-export pin types from the category `mod.rs`:
```rust
pub use pcf8574::{Pcf8574Minimal, Pcf8574Full, ExPin};
```

### Go

No borrow checker, so no `RefCell` equivalent is needed: `Pin` just holds a plain pointer back to the chip and the pin index, and Go allows that alias freely.

```go
type Pin struct {
    chip *PCF8574Minimal
    n    uint8
}

func (c *PCF8574Minimal) Pin(n uint8) Pin { return Pin{chip: c, n: n} }

func (p Pin) Get() (bool, error) { return p.chip.readPin(p.n) }
func (p Pin) Set(v bool) error   { return p.chip.setPin(p.n, v) }
func (p Pin) Toggle() error {
    v, err := p.Get()
    if err != nil {
        return err
    }
    return p.Set(!v)
}
```

Full adds `Watch(trigger Trigger, handler func(bool)) error` / `Unwatch() error` — the unified per-pin vocabulary (see Interrupt support below). Deliver interrupts via `connection.GpioInputPin` reading the chip's INT pin (Linux: `/dev/gpiochip*` edge-event ioctl; TinyGo: `machine.Pin.SetInterrupt`), falling back to `connection.PollingInputPin` when no INT pin is wired, unless the chip only supports software polling, in which case document that in the spec instead of pretending it's edge-driven.

## Connection construction and power management

All chip constructors accept a single `Connection` object. `Connection` is not a wrapper around a separate bus object — it's the bus implementation itself, renamed and expanded (`I2CTransport` → `I2CConnection`, etc.). Construct the concrete `*Connection` class directly, passing the optional INT pin / EN pin at construction:

**Python:**
```python
from periph.connection.i2c_linux import I2CConnection
from periph.connection.input_pin import LinuxSysfsPin
from periph.connection.output_pin import LinuxOutputPin

conn = I2CConnection(bus=1, addr=0x68)                                                        # bus only
conn = I2CConnection(bus=1, addr=0x68, int_pin=LinuxSysfsPin(17))                              # with INT pin
conn = I2CConnection(bus=1, addr=0x68, en_pin=LinuxOutputPin(18))                              # with EN pin
conn = I2CConnection(bus=1, addr=0x68, int_pin=LinuxSysfsPin(17), en_pin=LinuxOutputPin(18))
```

**C++** (identical on Arduino, Linux GCC, Zephyr, ESP-IDF, Pico SDK, and STM32Cube):
```cpp
I2CConnection conn(bus, addr);                        // bus only
I2CConnection conn(bus, addr, &gpioPin);              // with INT pin
I2CConnection conn(bus, addr, &gpioPin, &enPin);      // with INT + EN pin
```

**Node.js:**
```js
const conn = new I2CConnection(busNumber, addr);
const conn = new I2CConnection(busNumber, addr, intPin, enPin);
```

**JVM:**
```java
Connection conn = new I2CConnection(bus, addr);
Connection conn = new I2CConnection(bus, addr, gpioPin, enPin);
```

**Rust** — the one case that still wraps a generic bus, since Rust never had a periph-owned `I2CTransport` to rename (chip drivers are generic directly over `embedded_hal::i2c::I2c`). `Connection<BUS>` wraps bus + enabled state only; INT and EN pins are managed by the caller directly via `embedded_hal::digital` traits.
```rust
let conn = Connection::new(i2c);
```

**Go** (identical on Linux and TinyGo) — construct the concrete connection with its `New*Connection` constructor:
```go
conn, err := connection.NewI2CConnection(bus, addr, nil, nil)                    // bus only
conn, err := connection.NewI2CConnection(bus, addr, intPin, nil)                 // with INT pin
conn, err := connection.NewI2CConnection(bus, addr, intPin, enPin)               // with INT + EN pin
```

### Enable / disable

`conn.enable()` / `conn.disable()` are the unified on/off switch. When disabled, all `connection.read()` / `connection.write()` calls are silently no-ops (reads return zeros). If an `en_pin` is wired, the pin is driven accordingly. Chip drivers do not need any code changes to support this — gating is transparent.

```python
conn.disable()    # stop all bus access; drive EN pin low if wired
conn.enable()     # resume; drive EN pin high if wired
conn.is_enabled() # query state
```

## Interrupt support

Interrupts are implemented in the `Full` driver class for all chips with an INT output.
Level 1 = single fixed condition; Level 2 = selectable sources; Level 3 = multiple INT lines.
See `specs/feature_connection_design.md` for design rationale and the full platform matrix.

### Vocabulary

Adapt capitalisation to the language convention (snake_case Python/Rust, camelCase JS/JVM/C++).

| Concept | Method |
|---------|--------|
| Subscribe to INT assertions | `on_interrupt(callback)` |
| Unsubscribe | `off_interrupt()` |
| Read & clear status | `poll_interrupt() -> int` |
| Enable one interrupt source | `enable_interrupt(source)` — Level 2/3 only |
| Disable one interrupt source | `disable_interrupt(source)` — Level 2/3 only |
| Per-pin subscribe | `watch(handler, trigger)` — IO expanders only |
| Per-pin unsubscribe | `unwatch()` — IO expanders only |

### Per-language implementation rules

**Python (MicroPython / CircuitPython)**
`on_interrupt` calls `self._conn.int_pin.on_edge(self._int_handler, InputPin.FALLING)`.
`off_interrupt` calls `self._conn.int_pin.off_edge(self._int_handler)` to remove only this chip's handler.
`_int_handler` calls `poll_interrupt()` and dispatches to the stored callback.
If `self._conn.int_pin is None`, start a 5 ms polling `Thread` as fallback.
Keep the handler short — no I/O beyond the register read.
Multiple chips may share one `InputPin`; each registers its own `_int_handler` independently.
Level signals the driver samples at a moment of its own choosing (a BUSY output, a data-ready line) are not interrupts: read them with `is_high()` / `isHigh()` / `IsHigh()` (Rust: `embedded_hal::digital::InputPin::is_high()`), interpret the polarity in the chip driver, and keep edge handlers for INT lines (see `specs/feature_inputpin_level_read.md`).

**Python (Linux)**
Default to `LinuxPollingPin` (5 ms thread) when `int_pin` is `None`; expose `LinuxSysfsPin(gpio_num)` as opt-in for lower latency.

**C++**
Use `conn.intPin()` to access the `InputPin*`. Call `onEdge(&_intHandler)` to register and `offEdge(&_intHandler)` to deregister. Platform `#ifdef` guards belong exclusively in `InputPinLinux.h` / `InputPinArduino.h` / `InputPinZephyr.h` / `InputPinESPIDF.h` / `InputPinPicoSDK.h` / `InputPinSTM32Cube.h` — never in the chip driver.

**Node.js**
`onInterrupt` calls `this._conn.intPin.onEdge(this._intHandler, …)`. `offInterrupt` calls `this._conn.intPin.offEdge(this._intHandler)`. `pollInterrupt` is `async`.
If `this._conn.intPin` is `null`, start a 5 ms `setInterval` polling fallback.

**Rust**
Full drivers expose only `poll_interrupt() -> Result<u8, E>`.
Document in the driver docstring: caller is responsible for wiring this into an ISR or polling loop.

**JVM**
`onInterrupt(IntConsumer)` is the driver-level API.
If `connection.intPin()` is `null`, default to `new PollingInputPin(5)` internally.

**Go**
`OnInterrupt(cb) error` calls `conn.IntPin.OnEdge(connection.Falling, handler)` and stores the returned unsubscribe closure; `OffInterrupt() error` calls it. Go function values are not comparable, so `InputPin` has no `OffEdge` — `OnEdge` returns the unsubscribe closure directly instead. If `conn.IntPin` is `nil`, start a `connection.PollingInputPin` goroutine as fallback. Every fallible method returns `error`, per Go convention elsewhere in this file.

### Interrupt sources (Level 2/3 chips)

Define a companion `<Chip>Source` constants class / object / enum in the same file as the driver. One constant per condition, values matching the chip's interrupt-status register bit layout. Threshold values and other parameters are set via separate `Full` setter methods, not through `enable_interrupt`.

```python
class MPU6050Source:
    DATA_READY    = 0x01
    MOTION        = 0x40
    FIFO_OVERFLOW = 0x10
```

## Python conventions

Three supported targets: **MicroPython** (primary), **CircuitPython**, **Linux kernel** (via `smbus2`). The chip driver is the same single file for all three; each target has its own connection implementation.

### Chip drivers

Chip drivers are platform-agnostic — they only call the `Connection` interface. Write to the most restrictive common denominator:

- No f-strings, no walrus operator, no `match` statements — MicroPython lags CPython
- Avoid heap allocation in frequently-called methods; reuse `bytearray` buffers where practical
- Use `struct.pack` / `struct.unpack` for multi-byte register values
- No type annotations — MicroPython does not enforce them and they add overhead
- Constants as class-level variables prefixed with `_` (e.g. `_REG_CONFIG = 0x00`)

### Connection implementations

| File | Platform | Bus object |
|------|----------|------------|
| `i2c_micropython.py` | MicroPython | `machine.I2C` / `machine.SoftI2C` |
| `i2c_circuitpython.py` | CircuitPython | `busio.I2C` |
| `i2c_linux.py` | Linux kernel | `smbus2.SMBus` or bus number (int) |

Users import the connection class for their target:
```python
from periph.connection.i2c_micropython import I2CConnection    # MicroPython
from periph.connection.i2c_circuitpython import I2CConnection  # CircuitPython
from periph.connection.i2c_linux import I2CConnection          # Linux
```

## C++ conventions

Six supported targets: **Arduino**, **Linux GCC**, **Zephyr RTOS**, **ESP-IDF** (driver-ng driver/i2c_master.h, driver/spi_master.h, driver/uart.h, driver/gpio.h; ESP-IDF ≥5.3, CI builds with v6.1; bare-metal, no Arduino core, no RTOS), **Raspberry Pi Pico SDK** (bare-metal, no Arduino core, no RTOS), **STM32Cube** (bare-metal STM32 HAL for STM32F4, reference board NUCLEO-F411RE, built with `arm-none-eabi-gcc` against `STM32CUBE_FW_PATH`; polling-only, no DMA/interrupts, no RTOS). The chip driver (`cpp/src/chips/<category>/<Chip>.{h,cpp}`) is shared across all six; each target has its own connection implementation.

### Chip drivers

- No STL (`std::vector`, `std::string`, etc.) — not available on all Arduino targets
- No exceptions — use return codes or a `valid()` flag pattern for errors (see `SMBusConnection`)
- No heap allocation in drivers (`new` / `malloc`) — use stack or member variables only
- Register constants as `static constexpr uint8_t` in the class header
- 16-bit register reads: receive two bytes, combine as `(buf[0] << 8) | buf[1]`
- Signed 16-bit: cast as `static_cast<int16_t>((buf[0] << 8) | buf[1])`

### Connection implementations

| File | Platform | Bus object |
|------|----------|------------|
| `I2CConnection.h/.cpp` | Arduino | `Wire` (or any `TwoWire&`) |
| `I2CConnectionLinux.h/.cpp` | Linux GCC | `/dev/i2c-N` via `linux/i2c-dev.h` |
| `I2CConnectionZephyr.h` | Zephyr RTOS | `const struct device*` from devicetree, header-only |
| `I2CConnectionESPIDF.h` | ESP-IDF | `i2c_master_dev_handle_t` (driver-ng `driver/i2c_master.h`, ESP-IDF ≥5.3), header-only |
| `I2CConnectionPicoSDK.h` | Raspberry Pi Pico SDK | `i2c_inst_t*` from `hardware_i2c`, header-only |
| `I2CConnectionSTM32Cube.h` | STM32Cube | `I2C_HandleTypeDef*` (HAL, blocking); write-then-read is STOP/START, not repeated START; records HAL status in `last_status()`/`error_count()`, header-only |
| `SMBusConnection.h/.cpp` | Arduino | PEC-capable variant of `I2CConnection` |
| `SMBusConnectionLinux.h/.cpp` | Linux GCC | PEC-capable variant of `I2CConnectionLinux` |
| `SMBusConnectionZephyr.h` | Zephyr RTOS | wraps the Zephyr `i2c` driver API, address validation + PEC, header-only |
| `SMBusConnectionESPIDF.h` | ESP-IDF | wraps `I2CConnectionESPIDF` + software CRC-8, header-only |
| `SMBusConnectionPicoSDK.h` | Raspberry Pi Pico SDK | wraps `I2CConnectionPicoSDK` + software CRC-8, header-only |
| `SMBusConnectionSTM32Cube.h` | STM32Cube | wraps `I2CConnectionSTM32Cube` + software CRC-8, header-only |
| `SPIConnection.h/.cpp` | Arduino | `SPIClass&` (or any compatible object) |
| `SPIConnectionLinux.h/.cpp` | Linux GCC | `/dev/spidevBUS.DEVICE` via `spidev`, CS owned by the kernel driver |
| `SPIConnectionZephyr.h` | Zephyr RTOS | wraps the Zephyr `spi` driver API, header-only |
| `SPIConnectionESPIDF.h` | ESP-IDF | `spi_device_handle_t` (driver-ng `driver/spi_master.h`), CS owned by driver, header-only |
| `SPIConnectionPicoSDK.h` | Raspberry Pi Pico SDK | `spi_inst_t*` from `hardware_spi` + manual CS GPIO |
| `SPIConnectionSTM32Cube.h` | STM32Cube | `SPI_HandleTypeDef*` + manual CS GPIO (port, pin), header-only |
| `UARTConnection.h/.cpp` | Arduino | `HardwareSerial&` |
| `UARTConnectionLinux.h/.cpp` | Linux GCC | POSIX `termios` + `libgpiod` for RS-485 |
| `UARTConnectionZephyr.h` | Zephyr RTOS | interrupt-driven UART API |
| `UARTConnectionESPIDF.h` | ESP-IDF | `uart_port_t` installed via `uart_driver_install()`, `gpio_num_t` DE pin for RS-485, header-only |
| `UARTConnectionPicoSDK.h` | Raspberry Pi Pico SDK | `uart_inst_t*` from `hardware_uart` (1-or-0 `available()`) |
| `UARTConnectionSTM32Cube.h` | STM32Cube | `UART_HandleTypeDef*`, optional `GPIO` DE pin for RS-485, polling only (`available()` stays unknown), header-only |
| `NeoPixelConnection.h/.cpp` | Arduino | SPI bit-encoding on `SPIClass&` |
| `NeoPixelConnectionLinux.h/.cpp` | Linux GCC | SPI bit-encoding via `spidev` |
| `NeoPixelConnectionZephyr.h` | Zephyr RTOS | SPI bit-encoding on `struct device*` |
| `NeoPixelConnectionESPIDF.h` | ESP-IDF | SPI bit-encoding on `spi_device_handle_t` (2.4 MHz, mode 0), header-only |
| `NeoPixelConnectionPicoSDK.h` | Raspberry Pi Pico SDK | SPI bit-encoding on `spi_inst_t*` (no PIO) |
| `NeoPixelConnectionSTM32Cube.h` | STM32Cube | SPI bit-encoding on `SPI_HandleTypeDef*` (2.4 MHz, mode 0), header-only |
| `HX711Connection.h/.cpp` | Arduino | `digitalRead`/`digitalWrite` bit-bang |
| `HX711ConnectionLinux.h/.cpp` | Linux GCC | bit-bang via `GpiodLineLinux` (libgpiod v2), `(chip_path, dout_line, pd_sck_line)` |
| `HX711ConnectionZephyr.h` | Zephyr RTOS | `gpio_pin_get_dt`/`_set_dt` bit-bang |
| `HX711ConnectionESPIDF.h` | ESP-IDF | `gpio_num_t` DOUT/PD_SCK pins, `gpio_set_level`/`gpio_get_level` bit-bang, header-only |
| `HX711ConnectionPicoSDK.h` | Raspberry Pi Pico SDK | `gpio_get`/`gpio_put` bit-bang |
| `HX711ConnectionSTM32Cube.h` | STM32Cube | `HAL_GPIO_ReadPin`/`WritePin` bit-bang, DWT cycle counter for µs delays, header-only |
| `SiPoConnection.h/.cpp` | Arduino | hardware SPI or bit-bang SER IN/SRCK |
| `SiPoConnectionLinux.h/.cpp` | Linux GCC | hardware SPI or bit-bang lines via `GpiodLineLinux` (libgpiod v2); `-1` disables SRCLR/G |
| `SiPoConnectionZephyr.h` | Zephyr RTOS | hardware SPI or `spi-bitbang` devicetree node |
| `SiPoConnectionESPIDF.h` | ESP-IDF | `spi_device_handle_t` (1 MHz, mode 0) or bit-bang GPIO, header-only |
| `SiPoConnectionPicoSDK.h` | Raspberry Pi Pico SDK | hardware SPI or bit-bang `gpio_put` |
| `SiPoConnectionSTM32Cube.h` | STM32Cube | hardware SPI (`SPI_HandleTypeDef*`) or bit-bang `HAL_GPIO_WritePin`, header-only |
| `DisplayConnectionBase.h` / `SoftSPI.h` | all | shared display-connection logic (framing, reset, BUSY wait, wire modes) and a bit-banged SPI over `OutputPin`/`InputPin`; header-only, no exceptions, `valid()` instead of throwing (`specs/transport_display.md`) |
| `DisplayConnection.h` | Arduino | `SPIClass&` or `SoftSPI&`, CS# as `OutputPin*`, header-only |
| `DisplayConnectionLinux.h` | Linux GCC | `/dev/spidevBUS.DEVICE` (`SPI_3WIRE` for hardware half-duplex) or `SoftSPI&`, header-only |
| `DisplayConnectionZephyr.h` | Zephyr RTOS | Zephyr `spi` API (`SPI_HALF_DUPLEX`) or `SoftSPI&`, header-only |
| `DisplayConnectionESPIDF.h` | ESP-IDF | `spi_device_handle_t` (`SPI_DEVICE_3WIRE`) or `SoftSPI&`, header-only |
| `DisplayConnectionPicoSDK.h` | Raspberry Pi Pico SDK | `spi_inst_t*` (full-duplex only) or `SoftSPI&`, header-only |
| `DisplayConnectionSTM32Cube.h` | STM32Cube | `SPI_HandleTypeDef*` (`SPI_DIRECTION_1LINE` for hardware half-duplex) or `SoftSPI&`, header-only |
| `DHTxxConnection.h/.cpp` | Arduino | single-wire bit-bang on a `uint8_t` data pin |
| `DHTxxConnectionLinux.h/.cpp` | Linux GCC | single-wire bit-bang via `libgpiod` v2 |
| `GpiodLineLinux.h/.cpp` | Linux GCC | one libgpiod v2 line request (chip path + offset); shared by `InputPinLinux`, `OutputPinLinux`, `HX711ConnectionLinux`, `SiPoConnectionLinux` |
| `DHTxxConnectionZephyr.h` | Zephyr RTOS | single-wire bit-bang on a `gpio_dt_spec`, header-only |
| `DHTxxConnectionESPIDF.h` | ESP-IDF | single-wire bit-bang on a `gpio_num_t` pin, header-only |
| `DHTxxConnectionPicoSDK.h` | Raspberry Pi Pico SDK | single-wire bit-bang on a GPIO pin number, header-only |
| `DHTxxConnectionSTM32Cube.h` | STM32Cube | single-wire bit-bang on a GPIO port/pin, DWT cycle counter for µs delays, header-only |
| `InputPinSTM32Cube.h` / `OutputPinSTM32Cube.h` | STM32Cube | `GPIO_TypeDef*` + pin; `InputPinSTM32Cube` arms an EXTI line in `onEdge()` and needs the project's `EXTIx_IRQHandler` to call `HAL_GPIO_EXTI_IRQHandler()`, header-only |

Linux-only connection classes are guarded with `#ifdef __linux__` so the Arduino library compiles cleanly.

### Zephyr examples

Each Zephyr example is a standalone Zephyr application at `cpp/examples/zephyr/<category>/<Chip>/<tier>/` containing `main.cpp`, `CMakeLists.txt`, and `prj.conf`. `CPP_DIR` is five levels up (pointing to `cpp/`):

```cmake
cmake_minimum_required(VERSION 3.20)
find_package(Zephyr REQUIRED HINTS $ENV{ZEPHYR_BASE})
project(<chip>_<tier>_zephyr)

set(CPP_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../../../../../)

target_sources(app PRIVATE
    main.cpp
    ${CPP_DIR}/src/chips/<category>/<Chip>.cpp
)
target_include_directories(app PRIVATE
    ${CPP_DIR}/src/connection
    ${CPP_DIR}/src/chips/<category>
)
```

Header-only chips (HX711, DHT11) omit the `.cpp` line from `target_sources`.

Standard `prj.conf`:
```
CONFIG_I2C=y
CONFIG_CPP=y
CONFIG_STD_CPP17=y
CONFIG_NEWLIB_LIBC=y
CONFIG_FPU=y
```

Build: `cd cpp/examples/zephyr/<category>/<Chip>/<tier> && west build -b <board>`

### Zephyr module (`cpp/zephyr/module.yml`)

`cpp/` is itself a Zephyr module. `cpp/CMakeLists.txt` globs every `src/chips/**/*.cpp` into a `periph` library and exposes `src/connection` plus every `src/chips/<category>` directory as public include paths, for external consumers (`ZEPHYR_EXTRA_MODULES=.../cpp`, then `target_link_libraries(app PRIVATE periph)` — see the README's Zephyr module section). This is separate from the example apps above, which intentionally keep their own manual `target_sources`/`target_include_directories` lists so each example stays a self-contained, copy-pasteable `west build` app.

When adding a new chip, `cpp/CMakeLists.txt` needs no changes — chip sources and category include dirs are picked up by glob at configure time.

### ESP-IDF examples

Each ESP-IDF example is a standalone ESP-IDF project under `cpp/examples/espidf/<category>/<Chip>/<tier>/`, containing a top-level `CMakeLists.txt`, `sdkconfig.defaults`, and a `main/` component directory with its own `CMakeLists.txt` and `main.cpp`. The example entry point is `extern "C" void app_main(void)`. The main component's `CMakeLists.txt` pulls the chip driver source from `cpp/src/chips/<category>/` and registers the example as a single-component ESP-IDF app:

```cmake
set(CPP_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../../../../../../)

idf_component_register(
    SRCS "main.cpp"
        ${CPP_DIR}/src/chips/<category>/<Chip>.cpp
    INCLUDE_DIRS "."
        ${CPP_DIR}/src/connection
        ${CPP_DIR}/src/chips/<category>
    REQUIRES esp_driver_i2c
)
```

`REQUIRES` lists the per-peripheral driver component for each `driver/*.h` header the app uses, directly or through a `*ConnectionESPIDF.h`: `esp_driver_i2c` (`i2c_master.h`), `esp_driver_spi` (`spi_master.h`), `esp_driver_uart` (`uart.h`), `esp_driver_gpio` (`gpio.h`), `esp_driver_rmt` (`rmt_tx.h`). From ESP-IDF v6.0 on, the catch-all `driver` component no longer provides these headers.

The top-level `CMakeLists.txt` uses the standard ESP-IDF `project.cmake` include:
```cmake
cmake_minimum_required(VERSION 3.16)
include($ENV{IDF_PATH}/tools/cmake/project.cmake)
project(<chip>_minimal_espidf)
```

`sdkconfig.defaults` enables C++ but disables exceptions and RTTI (consistent with every other platform's C++ conventions):
```
CONFIG_IDF_TARGET="esp32"
CONFIG_COMPILER_CXX_EXCEPTIONS=n
CONFIG_COMPILER_CXX_RTTI=n
```

The example configures its own bus at file scope — `i2c_master_bus_config_t` + `i2c_new_master_bus()` for I²C, `spi_bus_initialize()` for SPI, `uart_driver_install()` + `uart_param_config()` + `uart_set_pin()` for UART, `gpio_set_direction()` for HX711 GPIO bit-bang — before constructing the chip driver. Config structs are zero-initialized and then assigned field by field (`i2c_master_bus_config_t bus_cfg = {}; bus_cfg.i2c_port = I2C_NUM_0; …`), never designated-initialized: ESP-IDF builds with `-Werror -Wmissing-field-initializers`, and new ESP-IDF releases add struct fields. Built with `idf.py build` and flashed with `idf.py -p <port> flash`.

Default I²C pins are `GPIO21` (SDA) and `GPIO22` (SCL) on `I2C_NUM_0`; default SPI is `SPI2_HOST` at 2.4 MHz (NeoPixel); default UART is `UART_NUM_1` at 9600 baud (NEO-6 GPS); default HX711 GPIO is `GPIO19` (DOUT) and `GPIO18` (PD_SCK). Override by editing the file-scope bus-config block at the top of `main.cpp`.

### Pico SDK examples

Each Pico SDK example is a standalone pico-sdk CMake project under `cpp/examples/picosdk/<category>/<Chip>/<tier>/`, containing `src/main.cpp` and `CMakeLists.txt`. The CMake file pulls the chip driver source from `cpp/src/chips/<category>/`:

```cmake
cmake_minimum_required(VERSION 3.13)
include($ENV{PICO_SDK_PATH}/pico_sdk_init.cmake)

project(<chip>_minimal_picosdk CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

pico_sdk_init()

set(CPP_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../../../../../)

add_executable(<chip>_minimal_picosdk
    src/main.cpp
    ${CPP_DIR}/src/chips/<category>/<Chip>.cpp
)
target_include_directories(<chip>_minimal_picosdk PRIVATE
    ${CPP_DIR}/src/connection
    ${CPP_DIR}/src/chips/<category>
)
target_link_libraries(<chip>_minimal_picosdk PRIVATE
    pico_stdlib
    hardware_i2c   # or hardware_spi / hardware_uart / hardware_gpio
)
pico_enable_stdio_usb(<chip>_minimal_picosdk 1)
pico_enable_stdio_uart(<chip>_minimal_picosdk 0)
pico_add_extra_outputs(<chip>_minimal_picosdk)
```

Each example configures its own bus at file scope (e.g. `i2c_init(i2c0, 100 * 1000)` and `gpio_set_function(4, GPIO_FUNC_I2C)` for the SDA pin) before constructing the chip driver. The example is built with `cmake -S … -B build` and produces a UF2 in `build/`; flash it with `picotool load -x`.

The default I²C pins are the pico-sdk documented defaults (`GP4` SDA, `GP5` SCL on `i2c0`). Override the pins by editing the file-scope `i2c_init` / `gpio_set_function` block at the top of `main.cpp`.

### STM32Cube examples

Each STM32Cube example is a standalone bare-metal CMake project under `cpp/examples/stm32cube/<category>/<Chip>/<tier>/`, containing `Core/Src/main.cpp` and `CMakeLists.txt`. It uses the shared toolchain file and NUCLEO-F411RE board files in `cpp/boards/stm32cube/` (linker script, startup file, clock config, `stm32f4xx_hal_conf.h`) and the HAL sources from `$STM32CUBE_FW_PATH` (see `TOOLCHAINS.md`). `CPP_DIR` is five levels up and `BOARD_DIR` is `cpp/boards/stm32cube`:

```cmake
cmake_minimum_required(VERSION 3.20)

set(BOARD_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../../../../../boards/stm32cube)
set(CPP_DIR   ${CMAKE_CURRENT_SOURCE_DIR}/../../../../..)

include(${BOARD_DIR}/toolchain-arm-none-eabi.cmake)

project(<chip>_minimal_stm32cube C CXX ASM)

if(NOT DEFINED ENV{STM32CUBE_FW_PATH})
    message(FATAL_ERROR "STM32CUBE_FW_PATH is not set — see TOOLCHAINS.md")
endif()
set(FW_DIR $ENV{STM32CUBE_FW_PATH})

add_executable(<chip>_minimal_stm32cube
    Core/Src/main.cpp
    ${BOARD_DIR}/nucleo-f411re/startup_stm32f411xe.s
    ${BOARD_DIR}/nucleo-f411re/Core/Src/system_clock_config.c
    ${CPP_DIR}/src/chips/<category>/<Chip>.cpp
    ${FW_DIR}/Drivers/CMSIS/Device/ST/STM32F4xx/Source/Templates/system_stm32f4xx.c
    ${FW_DIR}/Drivers/STM32F4xx_HAL_Driver/Src/stm32f4xx_hal.c
    # ... the HAL modules the example needs: _cortex, _rcc, _rcc_ex, _gpio, _dma, _pwr, _pwr_ex,
    #     _flash*, _exti, plus _i2c/_i2c_ex, _spi or _uart for the bus in use
)
# target_include_directories(...) adds board Core/Inc, src/connection, src/chips/<category>,
# and the CMSIS + HAL Inc dirs; copy the full block from an existing example.
```

Copy `cpp/examples/stm32cube/accelerometer/ADXL345/minimal/CMakeLists.txt` for the complete source and include list. Each example configures its own clocks and bus at file scope (`HAL_Init()`, `SystemClock_Config()`, then `__HAL_RCC_*_CLK_ENABLE()`, GPIO alternate-function setup and `HAL_I2C_Init()`/`HAL_SPI_Init()`/`HAL_UART_Init()`) before constructing the connection and chip driver. The connection classes only wrap an already-initialised handle. `printf` output goes over USART2 (PA2/PA3, the ST-LINK virtual COM port, 115200 baud) through a `_write()` override, and `SysTick_Handler` must call `HAL_IncTick()` so `HAL_Delay()` works.

Default I²C is I2C1 on PB8 (SCL) / PB9 (SDA), the Arduino header D15/D14. Build with `cmake -S . -B build && cmake --build build`; flash `build/<chip>_<tier>_stm32cube.bin` to `0x8000000` with `st-flash --reset write` (on-board ST-LINK). The F4 HAL has no repeated-START primitive for arbitrary-length writes, so `I2CConnectionSTM32Cube` issues STOP/START between the write and read phases; the HAL return codes are available through `last_status()`/`error_count()` rather than the `Connection` interface.

## Node.js connection interface

JS chip drivers use `connection.readReg(reg, length)` / `connection.writeReg(reg, data)` in camelCase (see Connection interface section above).

## Node.js driver structure

Plain JS driver (in `nodejs/packages/periph/src/chips/<category>/<chip>.js`):

```js
'use strict';

class INA226Minimal {
    constructor(connection, rShunt = 0.1, maxCurrent = 2.0) {
        this._conn = connection;
        this._currentLsb = maxCurrent / 32768;
        this._cal = Math.trunc(0.00512 / (this._currentLsb * rShunt));
        this._ready = this._init();
        this._ready.catch(() => {}); // surfaced by the public methods
    }
    async _init() {
        await this._writeReg(REG_CONFIG, CONFIG_DEFAULT);
        await this._writeReg(REG_CAL, this._cal);
    }
    async _writeReg(reg, value) { await this._conn.write(reg, value); }
    async _readReg(reg) { return this._conn.read(reg, 2); }
    async voltage() {
        await this._ready;
        return (await this._readReg(REG_BUS)) * 1.25e-3;
    }
}

class INA226Full extends INA226Minimal { ... }

module.exports = { INA226Minimal, INA226Full };
```

- CommonJS (`require`/`module.exports`) — required for Node-RED compatibility
- **A constructor never leaves a promise unhandled.** Bus traffic started in a constructor goes into `this._ready` with a no-op `.catch()` attached, and every public async method that needs the init awaits `this._ready` first, so a failed init rejects in the caller instead of terminating the process (#964). `_init` itself must not call those public methods (deadlock). `nodejs/tests/conformance/init_rejection_test_unit.js` checks every exported driver; a driver whose constructor needs more than a connection gets an entry in its `ARGS` table
- **Background work never leaves an error unhandled.** Interrupt poll timers, `intPin.onEdge()` handlers and fire-and-forget `asGpio()` setters have no caller to reject to, so they are wrapped in `guard(owner, fn)` from `src/background.js` (`fn` must return its promise). A failure sets `owner.lastError` and calls `owner.onError(err)` if the application assigned one, at most once per second; polling continues. Node-RED nodes assign `onError` and pass the error on with `node.error(...)`. `nodejs/tests/conformance/poll_failure_test_unit.js` checks this for every driver (#975)
- Timeouts (a chip that does not respond or finish in time) must be identifiable: Node.js throws `TimeoutError` from `src/errors.js`, or wraps a chip-specific error class in `asTimeout()` (both set `code: 'ETIMEDOUT'`); Go returns `periph.NewTimeoutError` / `periph.TimeoutErrorf`, which match `errors.Is(err, periph.ErrTimeout)` (#972).
- camelCase for methods and properties; UPPER_SNAKE for constants
- No TypeScript, no ES modules syntax

## Node-RED node structure

Every chip ships **two** Node-RED node types, both defined in the same pair of files in `nodejs/packages/node-red-contrib-periph-<category>/nodes/<chip>/`:

| Type id | Kind | Role |
|---------|------|------|
| `<chip>-device` | config node (`category: 'config'`) | One instance per physical chip. Owns the connection and driver, and everything that configures the chip itself (bus, address, ranges, calibration…). Closes the connection on `close`. |
| `<chip>` | flow node (`category: 'Peripheral'`, color `#C084FC`) | Reads/writes through a device node chosen in its `device` property. Holds only per-message options (e.g. a default channel). |

Naming rules:

- Type ids are the lowercase chip name with **no `periph-` prefix**: `ina226` and `ina226-device`. They must match the directory and file name, and must equal the key in the package's `"node-red": { "nodes": {} }` map (`"ina226": "nodes/ina226/ina226.js"`).
- The displayed name is the chip name in capital letters: `label` and `paletteLabel` of the flow node are `'INA226'`, and the device node's label starts with it (`INA226 @ 0x40 (bus 1)`). The name placeholder is also `INA226`.
- Both `RED.nodes.registerType(...)` calls live in `<chip>.js`, and both editor registrations (plus `data-template-name` blocks for `<chip>` and `<chip>-device`, and the `data-help-name="<chip>"` block) live in `<chip>.html`.
- The demo flow `examples/<chip>/demo.json` is a flat importable array holding the tab, **one `<chip>-device` node**, and the `<chip>` node referencing it by `device`.

**`<chip>.js`** — device node plus read node:
```js
'use strict';
module.exports = function(RED) {
    const { I2CConnection } = require('periph/src/connection/i2c');
    const { INA226Full } = require('periph/src/chips/power/ina226');

    function INA226DeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        try {
            node.connection = new I2CConnection(parseInt(config.bus), parseInt(config.address, 16));
            node.driver = new INA226Full(node.connection);
        } catch (e) {
            node.error('INA226 init failed: ' + e.message);
        }
        node.on('close', function() {
            if (node.connection) node.connection.close();
        });
    }
    RED.nodes.registerType('ina226-device', INA226DeviceNode);

    function INA226ReadNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        const deviceNode = RED.nodes.getNode(config.device) || {};
        node.on('input', async function(msg, send, done) {
            if (!deviceNode.driver) { done(new Error('No INA226 device configured')); return; }
            try {
                const d = deviceNode.driver;
                msg.payload = { voltage: await d.voltage(), current: await d.current(), power: await d.power() };
                send(msg);
                done();
            } catch (e) { done(e); }
        });
    }
    RED.nodes.registerType('ina226', INA226ReadNode);
};
```

Always look up properties on `deviceNode` at message time (never copy `deviceNode.driver` at construction): config nodes are created first, but drivers set up asynchronously (`node.ready`) may not be assigned yet.

**Chips that emit without an input** (interrupt lines, poll timers, receive loops): a config node cannot send messages, so the device node does `node.emit('periph-data', msg)` and the flow node subscribes with `deviceNode.on('periph-data', (m) => node.send(m))`, removing the listener on `close`. Set `inputs: 0` on a flow node that only receives.

**`<chip>.html`** — editor UI. Config fields go in the `<chip>-device` registration and its template (use `node-config-input-<field>` ids); the flow node registration has a `device: { value: '', type: '<chip>-device', required: true }` default and a template with a Device row (`node-input-device`). Any `oneditprepare` that toggles device fields (e.g. I²C/SPI transport switch) belongs to the `<chip>-device` registration and uses `#node-config-input-…` selectors.

Node-RED loads nodes only through the `"node-red": { "nodes": {} }` map in the package's `package.json` — a new chip must be added there (`"<chip>": "nodes/<chip>/<chip>.js"`) or it never appears in the palette. Packages have no `index.js` or `"main"` entry; Node-RED never uses one. The package `README.md` is generated (`node nodejs/scripts/generate-readmes.js`).

## Rust conventions

Two supported targets: **Linux** (host, via `linux-embedded-hal`) and **ESP32-S3** (bare metal, via `esp-hal`). The chip driver crate (`rust/periph`) is `no_std` and generic over `embedded-hal::i2c::I2c`, so it runs on both unchanged.

### Chip drivers

- The driver crate is `no_std`. Do not import `std`, `alloc`, or anything outside `core` and `embedded-hal`.
- Generic over the I²C bus via `Connection`: `pub struct <Chip>Minimal<I2C> { conn: Connection<I2C>, addr: u8, ... }` with `impl<I2C: I2c> <Chip>Minimal<I2C> { ... }`. The chip owns the `Connection`, which owns the bus.
- All fallible methods return `Result<T, I2C::Error>` — propagate the bus error type, never wrap it. Use `?` everywhere.
- Struct names use Rust title-case: `Ina226Minimal`, `Ina226Full` (not `INA226Minimal`).
- Register addresses are file-private `const u8`; public bit/flag constants are `pub const u16` (or appropriate width) at module scope, **not** inside an `impl`.
- Helper functions (`read_reg`, `write_reg`, `read_reg_signed`) live as free functions at the bottom of the file. No traits, no macros — flat is fine.
- `Full` cannot inherit from `Minimal`. Use composition: `pub struct <Chip>Full<I2C> { inner: <Chip>Minimal<I2C>, ... }`. Re-expose Minimal's public methods as one-line delegates (`self.inner.voltage()`), then add Full-only methods. The one-line forwards are the Rust equivalent of "Full never duplicates Minimal".
- Re-export the chip's public types from the category `mod.rs`: `pub use ina226::{Ina226Minimal, Ina226Full, BOL, ...};` so users write `periph::chips::power::Ina226Full`.

### Workspace layout

The `rust/Cargo.toml` workspace contains the library crate, all Linux examples (via `"examples/linux/*/*/*"` glob), and the Linux test crates. All `embedded/` example crates and all `_esp32s3` test crates are **excluded** from the workspace (they require the Espressif `esp` toolchain and cannot be mixed with the standard workspace build); add them under `[workspace] exclude = [...]`.

When adding a new chip, update `rust/Cargo.toml`:
- Add `tests/<category>/<chip>_test` to `members` (Linux examples are picked up automatically by the glob).
- Add `tests/<category>/<chip>_test_esp32s3` to `exclude`.

### Examples

Linux Rust examples use `linux-embedded-hal::I2cdev` directly — there is no separate Rust transport-wrapper crate.

```rust
use linux_embedded_hal::I2cdev;
use periph::connection::Connection;
use periph::chips::<category>::<Chip>Minimal;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x40);

    let dev  = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let conn = Connection::new(dev);
    let mut chip = <Chip>Minimal::new(conn, addr, 0.1, 2.0).expect("init");
    // ... primary-value loop ...
}
```

There is **no** ESP32-S3 example crate — only an ESP32-S3 *test* crate. Embedded smoke testing happens via `rust/test_esp32s3.sh` (see TESTING.md).

## JVM Java/Kotlin/Groovy conventions

Three languages, one connection library. The chip driver is implemented independently in each language; all three depend only on `periph-connection` (Java) and never on each other.

Target platform: **Linux host via i2c-dev / FFM** (all three languages use the same `I2CConnection`).

### Connection interface

Register-based chip drivers receive a `RegisterConnection` (a `Connection` with two added default methods, implemented by `I2CConnection`, `SMBusConnection`, and `SPIConnection`) and call its `read`/`write` overloads — real method overloading, so these coexist with `Connection`'s own `read(int n)` / `write(byte[] data)` without collision. All fallible methods throw `IOException`. Chips with no register concept keep accepting plain `Connection`. See `specs/feature_register_access_design.md` for the full design.

```java
// Java / Groovy
conn.read(int reg, int length) throws IOException;    // returns byte[]
conn.write(int reg, byte[] data) throws IOException;
```

```kotlin
// Kotlin — same signatures; IOException is an unchecked exception in Kotlin
conn.read(reg: Int, length: Int): ByteArray
conn.write(reg: Int, data: ByteArray)
```

Register reads follow the big-endian pattern:

```java
// Java / Groovy — unsigned 16-bit
byte[] b = conn.read(reg, 2);
int value = ((b[0] & 0xFF) << 8) | (b[1] & 0xFF);

// Java / Groovy — signed 16-bit
int value = (short) (((b[0] & 0xFF) << 8) | (b[1] & 0xFF));
```

```kotlin
// Kotlin — unsigned 16-bit
val b = conn.read(reg, 2)
val value = ((b[0].toInt() and 0xFF) shl 8) or (b[1].toInt() and 0xFF)

// Kotlin — signed 16-bit
val value = (((b[0].toInt() and 0xFF) shl 8) or (b[1].toInt() and 0xFF)).toShort().toInt()
```

### Class structure

**Java** — classical public inheritance; register constants as `protected static final int`:

```java
public class Ina226Minimal {
    protected static final int REG_CONFIG = 0x00;
    protected static final int DEFAULT_CONFIG = 0x4127;

    protected final Connection conn;
    protected final double currentLsb;
    protected final int cal;

    public Ina226Minimal(Connection conn) throws IOException { this(conn, 0.1, 2.0); }
    public Ina226Minimal(Connection conn, double rShunt, double maxCurrent) throws IOException { ... }

    public double voltage() throws IOException { ... }
    protected void writeReg(int reg, int val) throws IOException { ... }
    protected int  readReg(int reg)           throws IOException { ... }
    protected int  readRegSigned(int reg)     throws IOException { ... }
}

public class Ina226Full extends Ina226Minimal {
    public Ina226Full(Connection conn, double rShunt, double maxCurrent) throws IOException {
        super(conn, rShunt, maxCurrent);
    }
    // Full-only methods only
}
```

**Kotlin** — `open class` for Minimal; constants in `companion object`; `@JvmOverloads` on constructors with defaults:

```kotlin
open class Ina226Minimal @JvmOverloads constructor(
    protected val conn: Connection,
    rShunt: Double = 0.1,
    maxCurrent: Double = 2.0
) {
    companion object {
        const val REG_CONFIG    = 0x00
        const val DEFAULT_CONFIG = 0x4127
    }

    protected val currentLsb: Double = maxCurrent / 32768.0
    protected val cal: Int = (0.00512 / (currentLsb * rShunt)).toInt()

    init { writeReg(REG_CONFIG, DEFAULT_CONFIG); writeReg(REG_CAL, cal) }

    fun voltage(): Double = readReg(REG_BUS) * 1.25e-3

    protected fun writeReg(reg: Int, value: Int) { ... }
    protected fun readReg(reg: Int): Int { ... }
    protected fun readRegSigned(reg: Int): Int { ... }
}

class Ina226Full @JvmOverloads constructor(
    conn: Connection,
    rShunt: Double = 0.1,
    maxCurrent: Double = 2.0
) : Ina226Minimal(conn, rShunt, maxCurrent) {
    // Full-only methods only
}
```

**Groovy** — `@CompileStatic` for type safety; otherwise mirrors the Java structure:

```groovy
@CompileStatic
class Ina226Minimal {
    protected static final int REG_CONFIG    = 0x00
    protected static final int DEFAULT_CONFIG = 0x4127

    protected final Connection conn
    protected final double currentLsb
    protected final int    cal

    Ina226Minimal(Connection conn)                              { this(conn, 0.1d, 2.0d) }
    Ina226Minimal(Connection conn, double rShunt, double maxCurrent) {
        this.conn       = conn
        this.currentLsb = maxCurrent / 32768.0d
        this.cal        = (int)(0.00512d / (currentLsb * rShunt))
        writeReg(REG_CONFIG, DEFAULT_CONFIG)
        writeReg(REG_CAL, cal)
    }

    double voltage() { readReg(REG_BUS) * 1.25e-3d }

    protected void writeReg(int reg, int val) { ... }
    protected int  readReg(int reg)           { ... }
    protected int  readRegSigned(int reg)     { ... }
}

@CompileStatic
class Ina226Full extends Ina226Minimal {
    Ina226Full(Connection conn, double rShunt, double maxCurrent) {
        super(conn, rShunt, maxCurrent)
    }
    // Full-only methods only
}
```

- Always annotate Groovy chip driver classes with `@CompileStatic`.
- Use `double` (not `Double`) for primitive fields.
- Both driver classes go in **separate files** — never combine Minimal and Full in one `.java`, `.kt`, or `.groovy` file.

### Inline documentation

**Java** — Javadoc `/** */` with `@param`, `@return`, `@throws`:

```java
/**
 * Read the bus voltage.
 *
 * @return bus voltage in V (1.25 mV LSB, unsigned 16-bit)
 * @throws IOException on I²C error
 */
public double voltage() throws IOException { ... }
```

**Kotlin** — KDoc `/** */` with `@param`, `@return`; use Markdown headers (not HTML):

```kotlin
/**
 * Read the bus voltage.
 *
 * @return bus voltage in V (1.25 mV LSB, unsigned 16-bit)
 */
fun voltage(): Double = ...
```

**Groovy** — Groovydoc (same syntax as Javadoc, `/** */` with `@param`, `@return`):

```groovy
/**
 * Read the bus voltage.
 *
 * @return bus voltage in V (1.25 mV LSB, unsigned 16-bit)
 */
double voltage() { ... }
```

### Examples — JBang scripts

All JVM examples are standalone JBang scripts. Use these headers exactly:

```java
///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-java:${periph.version:RELEASE}        // or periph-kotlin / periph-groovy
```

For Kotlin examples, the headers are the same with `periph-kotlin`; file extension is `.kt`.  
For Groovy examples, same headers but `.groovy` extension and `//DEPS it.uhde:periph-groovy:${periph.version:RELEASE}`.

One `//DEPS` line is enough: each language artifact pulls in `periph-connection`. Never write a version number there.

Resource management:

- **Java:** `try (var conn = new I2CConnection(bus, addr)) { ... }` — `AutoCloseable`, try-with-resources
- **Kotlin:** `I2CConnection(bus, addr).use { conn -> ... }` — `Closeable.use { }`
- **Groovy:** `def conn = new I2CConnection(bus, addr); try { ... } finally { conn.close() }` — explicit finally block

### Tests — JBang scripts

JVM tests use the same JBang headers as examples. All three languages use `I2C_BUS` / `I2C_ADDR` environment variables, and print the standard `PASS`/`FAIL`/`===DONE===` output:

```java
int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
int addr = Integer.parseInt(
        System.getenv().getOrDefault("I2C_ADDR", "0x40").replaceFirst("^0[xX]", ""), 16);
```

The test file name is `<Chip>Test.java` (or `.kt` / `.groovy`). Run with `jbang <Chip>Test.java`. No runner script — tests are executed directly on Raspberry Pi hardware.

---

## Go conventions

Two supported targets: **Linux host** (standard `go build`, raw syscalls via `golang.org/x/sys/unix` — no cgo) and **TinyGo embedded** (`tinygo build`, via the `machine` package; hardware-in-loop tests are pinned to a Raspberry Pi Pico W, `-target=pico-w`). The chip driver (`go/periph/chips/<category>/<chip>.go`) is a single file shared by both targets — it only calls the `Connection` interface, never a concrete connection type.

Module path: `github.com/tuhde/Periph/go`.

### Chip drivers

- Every fallible method returns `(T, error)` — Go has no exceptions. Constructors return `(*Chip, error)`.
- `Full` cannot inherit from `Minimal` — Go has no classes. Use **struct embedding**: `type <Chip>Full struct { <Chip>Minimal }`. Embedding promotes every one of Minimal's methods onto Full automatically — no delegate methods to write by hand, unlike Rust's composition-plus-forwarding (see the Class structure section above for a full example).
- Struct names use Go title-case matching the chip name, with initialisms kept upper-case per Go convention: `INA226Minimal`, `INA226Full` (not `Ina226Minimal`).
- Register addresses are unexported package-level `const` (`regConfig = 0x00`); public bit/flag constants are exported `const` at package scope, grouped in a `const ( ... )` block — never inside a method.
- Helper functions (`readReg`, `writeReg`, `readRegSigned`) are unexported methods on the Minimal struct.
- Go has no constructor overloading and no default arguments — exactly one constructor per stage, `New<Chip>Minimal(conn connection.Connection, ...) (*<Chip>Minimal, error)` and `New<Chip>Full(conn connection.Connection, ...) (*<Chip>Full, error)`, with a fixed argument list. Document the spec's default values and have callers pass them explicitly; do not simulate optional arguments with a variadic-options struct unless the chip spec already calls for a config struct.

### Connection interface

```go
// go/periph/connection/connection.go — no build tag; implemented identically by
// every *_linux.go / *_tinygo.go pair
type Connection interface {
    Write(data []byte) error
    Read(n int) ([]byte, error)
    WriteRead(data []byte, n int) ([]byte, error)
    Close() error
    Enable()
    Disable()
    IsEnabled() bool
}
```

Both the Linux and TinyGo implementation of a given connection export the **same type name** (e.g. `I2CConnection`), gated by a `//go:build` tag on the file — `linux && !tinygo` vs `tinygo`. Unlike every other language here, there is no separate import path or generic type parameter to pick the platform: the build itself resolves which `I2CConnection` gets compiled in. Chip drivers and examples import `"github.com/tuhde/Periph/go/periph/connection"` and reference `connection.Connection` only; only an example's `main()` ever names a concrete connection type.

Register-based chips accept `connection.RegisterConnection` instead — `Connection` plus `ReadReg(reg uint32, length int) ([]byte, error)` / `WriteReg(reg uint32, data []byte) error`, implemented by `I2CConnection`, `SMBusConnection`, and `SPIConnection` on both Linux and TinyGo. `reg` is `uint32` rather than `byte` so a wide, multi-byte register address can flow through the shared interface; `SPIConnection` still truncates it to a single byte when building its command byte. `SPIConnection` builds that command byte from a register-addressing convention set at construction via `NewSPIConnectionWithConvention(..., readBit, multiByteBit byte, ...)`; the plain `NewSPIConnection(...)` constructor is unchanged and defaults to `readBit=0x80, multiByteBit=0`. `I2CConnection`/`SMBusConnection` similarly take an optional register address width via `NewI2CConnectionWithWidth`/`NewSMBusConnectionWithWidth` (1–4 bytes, big-endian, default 1). See `specs/feature_register_access_design.md` for the full design.

### Connection implementations

| File | Build tag | Underlying API |
|------|-----------|-----------------|
| `<protocol>_linux.go` | `linux && !tinygo` | Raw `ioctl()`/`syscall` via `golang.org/x/sys/unix` against the relevant `/dev` node — no cgo |
| `<protocol>_tinygo.go` | `tinygo` | TinyGo's `machine` package |

See each `specs/transport_<name>.md` → "Go — Linux" / "Go — TinyGo" for the exact calls per protocol. `SMBusConnection` is the one exception: since it wraps the `Connection` interface rather than a concrete bus type, it needs no build tag at all (see `specs/transport_smbus.md`).

### Workspace layout

Single Go module at `go/go.mod`. Both build targets live in the same module — TinyGo consumes ordinary Go modules directly, unlike Rust, which excludes its ESP32-S3 test crate from the Cargo workspace entirely.

Package names drop underscores even where the category directory keeps them: directory `chips/adc_dac/` declares `package adcdac`. Directory and package name are allowed to differ in Go, and `go vet`/`staticcheck` flag underscored package names.

### Examples

Every chip gets **both** a Linux host and a TinyGo example per tier. Platform lives at the top of the tree; each tier is its own directory (Go requires one `main` package per directory), and the file is named after the tier rather than the generic `main.go`:

```
go/examples/
  linux/<category>/<chip>/
    minimal/minimal.go     # go build ./go/examples/linux/.../<chip>/minimal/
    complete/complete.go
    demo/demo.go
  tinygo/<category>/<chip>/
    minimal/minimal.go     # tinygo build -target=pico-w ./go/examples/tinygo/.../<chip>/minimal/
    complete/complete.go
    demo/demo.go
```

Every example is `package main` with a `func main()`. Every fallible call is checked and `panic()`s on error — idiomatic for example/demo code and consistent with the fail-loudly style already used in every other language's demos:

```go
v, err := chip.Voltage()   // Read bus voltage, () → (float64 V, error)
if err != nil {
    panic(err)
}
```

The Tier-1 trailing signature comment format extends to `# <verb phrase>, (<params>) → (<type>, error)` to reflect the `(value, error)` return shape.

Host examples open the connection directly (e.g. `/dev/i2c-1` via a bus-number flag or environment variable, matching every other Linux example in this repo); TinyGo examples construct straight off the `machine` package (e.g. `machine.I2C0.Configure(...)`) since there is no OS-level device path to open.

### Tests

Hardware-in-loop tests follow the same host/TinyGo split as examples: `go/tests/<category>/<chip>_test/` and `go/tests/<category>/<chip>_test_tinygo/`. See [TESTING.md](TESTING.md) for the runner contract (`PASS`/`FAIL`/`===DONE===`) both must produce; the TinyGo variant is flashed to the pinned Pico W the same way `test_zephyr.sh`/`test_esp32s3.sh` flash their respective boards.

### Inline documentation

Standard Go doc comments — a sentence starting with the identifier name, directly above the declaration, no special tags:

```go
// Voltage reads the bus voltage. Converts the raw bus register to volts (1.25 mV LSB).
func (c *INA226Minimal) Voltage() (float64, error) { ... }
```

---

## Sigrok decoders

A sigrok protocol decoder sits on top of the `i2c` (or `spi`) sigrok decoder and annotates bus transactions with chip-specific register names and decoded field values. Decoders are Python 3, constrained to the `sigrokdecode` API; no external packages.

### File layout

```
sigrok/<chip>/
    pd.py          # decoder implementation
    __init__.py    # re-exports Decoder
sigrok/tests/<chip>/
    <Chip>-Test.sr # captured sigrok session used for manual verification
```

No Minimal/Full stages — one decoder per chip. The decoder covers all registers defined in the chip spec.

### Decoder skeleton

```python
import sigrokdecode as srd

ADDRS = set(range(0x40, 0x50))   # chip's valid I²C addresses

REGS = {
    0x00: 'Config',
    0x01: 'Value',
    # ...
}

ANN_WRITE   = 0
ANN_READ    = 1
ANN_WARNING = 2


class Decoder(srd.Decoder):
    api_version = 3
    id = 'chipname'            # lowercase, matches directory name
    name = 'ChipName'
    longname = 'ChipName full description'
    desc = 'Decode ChipName I2C register transactions.'
    license = 'gplv2+'
    inputs = ['i2c']
    outputs = ['chipname']
    tags = ['IC', 'Category']  # e.g. 'Sensor', 'Power', 'DAC', 'IO'

    annotations = (
        ('reg-write', 'Register write'),
        ('reg-read',  'Register read'),
        ('warning',   'Warning'),
    )
    annotation_rows = (
        ('data',     'Data',     (ANN_WRITE, ANN_READ)),
        ('warnings', 'Warnings', (ANN_WARNING,)),
    )

    def __init__(self):
        self.reset()

    def reset(self):
        self.state    = 'IDLE'
        self.addr     = None
        self.is_read  = False
        self.reg_ptr  = None
        self.databuf  = []
        self.ss_block = None

    def start(self):
        self.out_ann = self.register(srd.OUTPUT_ANN)

    def decode(self, ss, es, data):
        ptype, pdata = data
        self.ss, self.es = ss, es

        if ptype in ('START', 'START REPEAT'):
            self._finish_transaction()
            self.databuf  = []
            self.is_read  = False
            self.ss_block = ss
            self.state    = 'GET_ADDR'

        elif ptype in ('ADDRESS READ', 'ADDRESS WRITE'):
            if pdata not in ADDRS:
                self.state = 'IDLE'
                return
            self.addr    = pdata
            self.is_read = (ptype == 'ADDRESS READ')
            self.state   = 'GET_DATA_READ' if self.is_read else 'GET_REG_PTR'

        elif ptype == 'DATA WRITE':
            if self.state == 'GET_REG_PTR':
                self.reg_ptr = pdata
                self.databuf = []
                self.state   = 'GET_DATA_WRITE'
            elif self.state == 'GET_DATA_WRITE':
                self.databuf.append(pdata)

        elif ptype == 'DATA READ':
            if self.state == 'GET_DATA_READ':
                self.databuf.append(pdata)

        elif ptype == 'STOP':
            self._finish_transaction()
            self.state   = 'IDLE'
            self.databuf = []
```

### `__init__.py`

Always just re-exports `Decoder`:

```python
"""
<ChipName> sigrok protocol decoder.

<One-line description of what it decodes.>
"""

from .pd import Decoder
```

### Annotation conventions

See `specs/sigrok_annotations.md` for the full row taxonomy and variable-length rules. Summary:

- Four annotation-row tiers, always in this order, using these exact row ids: `data` (register/protocol content — may split into natural sub-rows like `bits`/`bytes`/`frames` where the protocol has substructure), `status` (discrete state/flag content split out of `data`, only where a chip has state worth its own timeline), `timing` (every conformance/HIL start/end or single-span marker — never call this row `conformance` or `power`), `warnings` (malformed transactions — every decoder has one, even if rarely triggered).
- Data/status annotations: at least 3 `put()` strings (long, medium, short 2–8 char abbreviation).
- Warning annotations: at least 2 `put()` strings (full message, short tag/code) — never just one.
- Timing-marker annotations: exactly 3 strings, `['<check_name>: <description>', '<check_name>', '<short glyph>']` — tier 0 must contain the literal `<check_name>` token verbatim, because `sigrok-cli`'s non-interactive decode (used by `conformance/_sigrok_conformance.py`) always reads tier 0, never a shorter tier. Never `put()` the same string twice as a substitute for real tiers.
- Use `0x%02X` for single-byte values, `0x%04X` for 16-bit values.
- Emit a `WARNING` annotation for unexpected read/write lengths, unknown addresses, or protocol violations — never raise exceptions.
- All numeric values in annotations use SI units (µV, mV, V, µA, mA, A, etc.).
- Register `srd.OUTPUT_PYTHON` alongside `srd.OUTPUT_ANN` and emit `(kind, value)` tuples mirroring the `data`/`status` annotations, so downstream scripts and stacked decoders don't have to scrape annotation text.

### `START REPEAT` handling

For chips that use a repeated-start read (write register pointer, repeated start, read data), preserve `reg_ptr` across the repeated start instead of resetting it:

```python
if ptype in ('START', 'START REPEAT'):
    if ptype == 'START REPEAT' and self.state == 'GET_REG_PTR':
        pass  # pointer already set; keep databuf and state
    else:
        self._finish_transaction()
        self.databuf  = []
        self.is_read  = False
    self.ss_block = ss
    self.state    = 'GET_ADDR'
```

### Tests

The `sigrok/tests/<chip>/` directory holds one `.sr` session file captured from real hardware. There is no automated runner — open the `.sr` file in PulseView with the decoder loaded and verify that annotations match the expected register values. The `.sr` file is committed alongside the decoder.

---

## Examples

Each chip has three examples per language (same branch as the driver):

| File | Class | Content | Comments |
|------|-------|---------|---------|
| `minimal` | `*Minimal` | Construct with connection, read primary values in a loop, print to serial/stdout. | Tier-1 signature comment on every call. |
| `complete` | `*Full` | Every method in the API called once — configuration, alerts, shutdown/wake, IDs. | Tier-1 + Tier-2 (what-it-does line below each call). |
| `demo` | `*Full` | The scenario from the spec's Demo section. | Tier-1 + Tier-3 (context block at each logical section boundary). |

See `## Documentation → Example tiers` below for the exact comment format.

The demo scenario is defined in the chip spec. The minimal and complete examples are fully implied by the API tables — implement them mechanically.

For C++ Arduino, the directory name must exactly match the `.ino` filename: `cpp/examples/arduino/<category>/<Chip>/minimal/minimal.ino`.

C++ Arduino sketches (examples and `cpp/tests/**/*.ino`) include the library with `#include <Periph.h>` only — never individual `"I2CConnection.h"` / `"<Chip>.h"` headers, which don't resolve once the library is installed from the Library Manager. `cpp/src/Periph.h` is generated: run `node cpp/scripts/generate-periph-header.js` after adding or removing a header under `cpp/src/` (CI runs it with `--check`). The Arduino IDE compiles **every** `.cpp` in the library for every sketch, so each driver must build on every Arduino core, including AVR (C++11, no `<cmath>`/`<cstring>`/STL):
- use the C headers (`<math.h>`, `<string.h>`, `<stdlib.h>`), not their `<c…>` wrappers
- no C++14/17 features: no `auto` return type without a trailing `-> decltype(...)`, no class template argument deduction in examples (`DHT11Minimal<DHTxxConnection>`, not `DHT11Minimal`)
- every `static constexpr` array member, and any scalar one whose address or reference is taken, needs an out-of-class definition in the `.cpp` (`constexpr uint8_t <Chip>Minimal::CMD[3];`)
- the `#else` / `ARDUINO` platform branch includes `<Arduino.h>` itself when it calls `delay()`/`millis()`; name local delay helpers something other than `_delay_ms` (AVR's `<util/delay.h>` owns it)
- examples use `Serial.print`, not `Serial.printf` (ESP32-only), and guard ESP32-only pin arguments: `#if defined(ARDUINO_ARCH_ESP32)` `Wire.begin(TEST_SDA, TEST_SCL, 400000);` `#else` `Wire.begin(); Wire.setClock(400000);` `#endif`

Verify with `cpp/test_arduino_examples.sh --fqbn esp32:esp32:esp32s3` and `--fqbn arduino:avr:mega` (CI runs the AVR one only; run the ESP32-S3 build locally).

For C++ Zephyr, each example is a standalone Zephyr app at `cpp/examples/zephyr/<category>/<Chip>/<tier>/` (see Zephyr examples above).

For Rust, each example is its own crate at `rust/examples/<chip>_<tier>/` with a `Cargo.toml` and `src/main.rs`.

Node-RED gets one example per chip: `examples/<chip>/demo.json` — an importable flow showing the node wired in a realistic scenario. No minimal or complete flows.

## Tests

Every chip needs hardware tests for **every** supported platform:

| Platform | Path |
|----------|------|
| Arduino | `cpp/tests/<category>/<chip>_test/<chip>_test.ino` |
| Linux GCC | `cpp/tests/<category>/<chip>_test_linux/<chip>_test_linux.cpp` |
| Zephyr | `cpp/tests/<category>/<chip>_test_zephyr/{src/main.cpp,CMakeLists.txt,prj.conf}` |
| ESP-IDF | `cpp/tests/<category>/<chip>_test_espidf/{CMakeLists.txt,sdkconfig.defaults,main/CMakeLists.txt,main/main.cpp}` |
| Pico SDK | `cpp/tests/<category>/<chip>_test_picosdk/{src/main.cpp,CMakeLists.txt}` |
| STM32Cube | `cpp/tests/<category>/<chip>_test_stm32cube/{Core/Src/main.cpp,CMakeLists.txt}` |
| MicroPython | `python/tests/<category>/<chip>_test.py` |
| CircuitPython | `python/tests/<category>/<chip>_test_cp.py` |
| Linux kernel (Python) | `python/tests/<category>/<chip>_test_linux.py` |
| Node.js | `nodejs/tests/<category>/<chip>_test.js` |
| Rust Linux | `rust/tests/<category>/<chip>_test/{Cargo.toml,src/main.rs}` |
| Rust ESP32-S3 | `rust/tests/<category>/<chip>_test_esp32s3/{Cargo.toml,src/main.rs,.cargo/config.toml,rust-toolchain.toml}` |
| JVM | `jvm/tests/<category>/<chip>/<Chip>Test.java` |

All tests print `PASS <label>` / `FAIL <label>` lines and end with `===DONE: N passed, N failed===`. See [TESTING.md](TESTING.md) for the full templates and runner scripts.

## Documentation

### Source files — inline API documentation

Every public class, constructor, and method must be documented inline using the platform-native format. Tool-generated docs (Sphinx, Doxygen, JSDoc, `cargo doc`) must work without extra configuration.

**Python** — Google-style docstrings on every class and public method:
```python
class INA219Minimal:
    """Power monitor: measures bus voltage, shunt current, and power.

    Configured at construction for continuous shunt+bus conversion with
    sensible defaults. Primary use case: read V, I, P in a loop.
    """

    def voltage(self):
        """Read bus voltage.

        Returns:
            float: Bus voltage in volts.
        """
```

**C++** — Doxygen `/** */` in headers, one `@brief` per class and per method:
```cpp
/** @brief Power monitor: measures bus voltage, shunt current, and power. */
class INA219Minimal {
public:
    /**
     * @brief Construct and initialise the INA219.
     * @param connection  I²C connection bound to the chip's address.
     * @param r_shunt    Shunt resistor value in ohms (default 0.1).
     * @param max_current Maximum expected current in amps (default 2.0).
     */
    INA219Minimal(Connection& connection, float r_shunt = 0.1f, float max_current = 2.0f);

    /**
     * @brief Read bus voltage.
     * @return Bus voltage in volts.
     */
    float voltage();
};
```

**Node.js** — JSDoc `/** */` on every class and exported method:
```js
/**
 * Power monitor: measures bus voltage, shunt current, and power.
 */
class INA219Minimal {
    /**
     * @param {object} connection - I²C connection bound to the chip's address.
     * @param {number} [rShunt=0.1] - Shunt resistor in ohms.
     * @param {number} [maxCurrent=2.0] - Maximum expected current in amps.
     */
    constructor(connection, rShunt = 0.1, maxCurrent = 2.0) { ... }

    /**
     * Read bus voltage.
     * @returns {number} Bus voltage in volts.
     */
    voltage() { ... }
}
```

**Rust** — `///` rustdoc on every `pub` item; `//!` module doc at the top of each file:
```rust
//! INA219 power monitor driver.

/// Power monitor: measures bus voltage, shunt current, and power.
pub struct Ina219Minimal<I2C> { ... }

impl<I2C: I2c> Ina219Minimal<I2C> {
    /// Construct and initialise the INA219.
    ///
    /// # Arguments
    /// * `i2c` — I²C bus (driver takes ownership).
    /// * `addr` — 7-bit I²C address (typically `0x40`).
    /// * `r_shunt` — Shunt resistor in ohms.
    /// * `max_current` — Maximum expected current in amps.
    pub fn new(i2c: I2C, addr: u8, r_shunt: f32, max_current: f32) -> Result<Self, I2C::Error> { ... }

    /// Read bus voltage.
    ///
    /// Returns bus voltage in volts.
    pub fn voltage(&mut self) -> Result<f32, I2C::Error> { ... }
}
```

**Node-RED** — `<script type="text/html" data-help-name="…">` section in the `.html` file, following the [Node-RED help style guide](https://nodered.org/docs/creating-nodes/help-style-guide):
```html
<script type="text/html" data-help-name="ina219">
    <p>Reads bus voltage, load current, and power from an INA219 power monitor.</p>
    <h3>Inputs</h3>
    <dl class="message-properties">
        <dt>payload <span class="property-type">any</span></dt>
        <dd>Any incoming message triggers a measurement.</dd>
    </dl>
    <h3>Outputs</h3>
    <dl class="message-properties">
        <dt>payload.voltage <span class="property-type">number</span></dt>
        <dd>Bus voltage in V.</dd>
        <dt>payload.current <span class="property-type">number</span></dt>
        <dd>Load current in A.</dd>
        <dt>payload.power <span class="property-type">number</span></dt>
        <dd>Power in W.</dd>
    </dl>
    <h3>Configuration</h3>
    <p>The I²C bus number, the chip's 7-bit address (default <code>0x40</code>),
    the shunt resistor value, and the maximum expected current are set in the
    <b>ina219-device</b> config node.</p>
</script>
```

### Example tiers — comment format

The three example tiers use an **additive** comment system.

**Tier-1 signature comment** — present on every call in all three tiers. Trailing, on the same line as the call:

```
# <short verb phrase>, (<params>) → <type> <unit>   ← return-value calls
# <short verb phrase>, (<param>=<default> <unit>, …)  ← void calls and constructors
```

Parameter list follows the method signature (names, defaults, units) — not the call-site values.

**Minimal — Tier-1 only:**
```python
ina = INA219Full(connection)                         # Create INA219 driver, (connection, r_shunt=0.1 Ω, max_current=2.0 A)
v   = ina.voltage()                                  # Read bus voltage, () → float V
i   = ina.current()                                  # Read load current, () → float A
ok  = ina.conversion_ready()                         # Check conversion done, () → bool
ina.shutdown()                                       # Put chip into power-down mode, () → None
```

**Complete — Tier-1 + Tier-2** (one additional line immediately below each call, explaining what it does):
```python
v = ina.voltage()                                    # Read bus voltage, () → float V
                                                     # converts raw bus register to volts (1.25 mV LSB)
ina.configure(avg=4, vbus_ct=4, vsh_ct=4, mode=7)   # Configure ADC, (avg 0–7, vbus_ct 0–7, vsh_ct 0–7, mode 0–7) → None
                                                     # sets averaging count, conversion time, and operating mode
ina.set_alert(INA219Full.POL, limit=1.5)             # Set alert threshold, (function, limit, polarity=False, latch=False) → None
                                                     # arms the ALERT pin when the computed power exceeds limit W
```

**Demo — Tier-1 on each call + Tier-3 block at each logical section boundary** (Tier-2 per-call lines are omitted):
```python
# --- Configure for noise-sensitive power rail monitoring ---
# 128-sample averaging suppresses switching noise on a noisy 5 V rail;
# continuous mode avoids re-triggering overhead between measurements.
ina.configure(avg=7, vbus_ct=4, vsh_ct=4, mode=7)   # Configure ADC, (avg 0–7, vbus_ct 0–7, vsh_ct 0–7, mode 0–7) → None

# --- Sample 10 times and characterise idle vs loaded power ---
# User is prompted to connect a load at n=5 so both states appear in one run.
for n in range(10):
    while not ina.conversion_ready():                # Check conversion done, () → bool
        pass
    v = ina.voltage()                                # Read bus voltage, () → float V
    i = ina.current()                                # Read load current, () → float A
```

The Tier-1 comment format is the same across all languages; adjust the comment character (`//` for C++/JS/Rust) and the type name to match the language.

For **C++**, the return type is usually already visible in the declaration, so the comment may use just the unit: `// Read bus voltage, () → V`.

For **Rust**, include the `Result` unwrapping in the format: `// Read bus voltage, () → f32 V`.

For **Node-RED** `demo.json`, there are no inline comments. The tab node's `info` field is the Tier-3 equivalent — a paragraph explaining the scenario, what to observe, and what to adjust.

## Commit convention

One commit per stage per platform. Message format:

```
Add INA226Minimal for Python/MicroPython

Co-Authored-By: OpenCode <noreply@opencode.ai>
```

Use these platform labels consistently:

| Platform | Label |
|----------|-------|
| Python MicroPython | `Python/MicroPython` |
| Python CircuitPython | `Python/CircuitPython` |
| Python Linux | `Python/Linux` |
| C++ Arduino | `C++/Arduino` |
| C++ Linux GCC | `C++/Linux` |
| C++ Zephyr | `C++/Zephyr` |
| C++ ESP-IDF | `C++/ESP-IDF` |
| C++ Pico SDK | `C++/PicoSDK` |
| C++ STM32Cube | `C++/STM32Cube` |
| Node.js | `Node.js` |
| Node-RED | `Node-RED` |
| Rust Linux | `Rust/Linux` |
| Rust ESP32-S3 | `Rust/ESP32-S3` |
| JVM Java | `JVM/Java` |
| JVM Kotlin | `JVM/Kotlin` |
| JVM Groovy | `JVM/Groovy` |
| Sigrok decoder | `Sigrok` |
