# UIFlow 2 native custom blocks

Blockly custom-block definitions in the `.m5b2` format used by **M5Stack UIFlow 2**
(uiflow2.m5stack.com), wrapping [Periph](https://github.com/tuhde/Periph) MicroPython chip
drivers. See [`UIFLOW2_BLOCKS.md`](UIFLOW2_BLOCKS.md) for the full format reference and
authoring workflow — the short version: each chip gets one annotated Python wrapper class
(`<Chip>.py`) and one exported `<Chip>.m5b2`, hand-built in the UiFlow 2 web IDE's Block
Designer. There is no generator for this format, unlike [`python/uiflow1/`](../uiflow1/)'s
`.m5b` (UiFlow 1), which is a separate, non-interoperable deliverable — see
`UIFLOW2_BLOCKS.md` §0.

> **Verification status — read before trusting any chip but AHT21.** `AHT21.m5b2` is a
> **real export** from the UiFlow 2 Block Designer — `AHT21.py` was pasted in and the
> resulting `.m5b2` was downloaded and committed as-is. Every other chip below was produced
> by mechanically extending that verified template (same LANGUAGES/BlockRegExpList/dropdown
> machinery, same `_init()` block-definition shape) to new combinations AHT21 itself never
> exercised: **methods with parameters** (AHT21 only had no-arg getters plus an init with
> params) and **execute-type blocks with parameters** (AHT21's only execute block was
> `__init__`). Extending the args0/`valueToCode` machinery from "no params" to "N params" is
> low-risk — it's the same mechanism at a different array length — but none of the other
> `.m5b2` files have been imported into the real Block Designer and checked. Treat every
> chip except AHT21 as **unverified** until you've done that; if the Designer produces
> something different for one, fix that file and note the correction (mirroring how AHT21's
> first, wrong hand-guess was corrected — see `UIFLOW2_BLOCKS.md` §7's "Resolved" list).
>
> A few deliberate, lower-risk choices worth knowing about while checking:
> - **Boolean-ish parameters are `type: int` (0/1), not a boolean field** — e.g. `RDA5807M.mute(enable: int)`, `APDS9960.enable_proximity(enabled: int)`, IO-expander `write_pin`/`set_pin_mode`. This mirrors how `python/uiflow1/`'s own manifests already represent the same booleans (plain `number`, not a Blockly boolean field) — no unverified field type was needed. The wrapper converts to a real Python `bool` before calling the driver.
> - **`str`/`bool` return annotations** (`read_uid() -> str`, `data_ready() -> bool`, etc.) are only confirmed by extension of rule 3.1 (§3.1) — AHT21 only exercised `-> float`. The rule itself ("any annotation → value block") is stated generally in the format, so this is a low-risk extension, not a new mechanism.
> - **I²C default addresses** are the chip's real default where confirmed from its driver docstring (e.g. `MPU6050` → 104/`0x68`, `AS5600` → 54/`0x36`); a handful with no clearly documented default (`RDA5807M`, `PCF8576`, `ENS160`) default to `0`, matching `python/uiflow1/`'s own convention of always defaulting to 0 — just a UI convenience value either way, not a correctness concern.

## Layout

```
uiflow2/
  <category>/
    <chip>/
      <Chip>.py      # annotated wrapper class — the source of truth (pyCode)
      <Chip>.m5b2     # exported block package
```

## Chips

| Chip | Category | Blocks |
|------|----------|--------|
| [HT16K33](led/ht16k33/) | led | init, `clear`, `set_pixel`, `show`, `set_brightness`, `display_on`, `display_off`, `set_blink`, `standby`, `wake`, `set_int_output`, `read_keys`, `key_pressed`, `get_pixel` |
| [HX711](adc_dac/hx711/) | adc_dac | init, `tare`, `set_scale`, `read_weight`, `read_raw` |
| [IS31FL3731](led/is31fl3731/) | led | init, `set_pixel`, `clear`, `fill`, `get_pixel`, `set_led_enabled`, `set_blink`, `set_blink_all`, `enable_blink`, `select_frame`, `show_frame`, `clear_frame`, `clear_all_frames`, `copy_frame`, `set_picture_mode`, `start_auto_play`, `stop_auto_play`, `set_audio_mode`, `set_audio_sync`, `set_audio_gain`, `set_audio_rate`, `set_breath`, `set_intensity_control`, `shutdown`, `frame_state`, `current_frame`, `movie_finished`, `read_function_register`, `write_function_register`, `poll_interrupt` |
| [MCP4725](adc_dac/mcp4725/) | adc_dac | init, `set_voltage`, `set_raw` |
| [AD5248](adc_dac/ad5248/) | adc_dac | init, `set_wiper`, `get_wiper`, `set_resistance`, `get_resistance`, `set_both`, `set_ratio`, `get_ratio`, `increment`, `shutdown`, `resume`, `is_shutdown`, `reset` |
| [MCP3422](adc_dac/mcp3422/) | adc_dac | init, `read_raw`, `read_voltage`, `set_resolution`, `set_gain`, `start_continuous`, `read_continuous`, `general_call_reset` |
| [MCP4728](adc_dac/mcp4728/) | adc_dac | init, `set_voltage`, `set_raw`, `set_all` |
| [PCF8591](adc_dac/pcf8591/) | adc_dac | init, `read_channel`, `read_channel_voltage`, `set_dac_voltage` |
| [RDA5807M](comms/rda5807m/) | comms | init, `set_frequency`, `frequency`, `set_volume`, `mute`, `seek` |
| [BU9796](display/bu9796/) | display | init, `clear`, `write_raw`, `set_segment`, `update`, `display_on`, `display_off`, `set_contrast`, `set_duty`, `set_frame_rate`, `set_inversion`, `all_pixels`, `software_reset`, `read_register`, `get_pixel` |
| [PCF8576](display/pcf8576/) | display | init, `clear`, `set_digit` |
| [PCF8578](display/pcf8578/) | display | init, `clear`, `set_pixel`, `get_pixel`, `write_column`, `fill`, `draw_line`, `draw_rect`, `set_display`, `set_mode`, `set_start_bank`, `scroll`, `device_select`, `reset` |
| [PCF8579](display/pcf8579/) | display | init, `clear`, `set_pixel`, `get_pixel`, `write_column`, `fill`, `draw_line`, `draw_rect`, `set_display`, `set_mode`, `set_start_bank`, `scroll`, `reset` |
| [AHT10](environmental/aht10/) | environmental | init, `read_temperature`, `read_humidity` (wrapper only — `.m5b2` not yet built) |
| [AHT20](environmental/aht20/) | environmental | init, `read_temperature`, `read_humidity` |
| [AHT21](environmental/aht21/) | environmental | init, `read_temperature`, `read_humidity` |
| [BME280](environmental/bme280/) | environmental | init, `temperature`, `pressure`, `humidity` |
| [BME680](environmental/bme680/) | environmental | init, `temperature`, `pressure`, `humidity`, `gas_resistance` |
| [ENS160](gas/ens160/) | gas | init, `read_aqi`, `read_tvoc`, `read_eco2` |
| [Rrh62000](gas/rrh62000/) | gas | init, `read`, `pm1`, `pm2_5`, `pm10`, `temperature`, `humidity`, `tvoc`, `eco2`, `iaq`, smoke-referenced PM, particle counts, status flags, `data_ready`, `sleep`, `wake`, `start_cleaning`, `cleaning_done`, `soft_reset`, moving average, fan speed, cleaning interval/time, `mox_resistance`, `unique_id`, versions |
| [Scd30](gas/scd30/) | gas | init, `read`, `co2`, `temperature`, `humidity`, `read_co2`, `read_temperature`, `read_humidity`, `data_ready`, `read_measurement`, `start`, `stop`, interval, auto calibration, forced recalibration, temperature offset, altitude, `firmware_version`, `soft_reset`, `read_word`, `write_word` |
| [Scd40](gas/scd40/) | gas | init, `read`, `co2`, `temperature`, `humidity`, `read_co2`, `read_temperature`, `read_humidity`, `data_ready`, `read_measurement`, `start_periodic`, `start_low_power_periodic`, `stop_periodic`, temperature offset, altitude, `set_ambient_pressure`, auto calibration, `force_recalibration`, `persist_settings`, `serial_number`, `self_test`, `factory_reset`, `reinit`, `read_word`, `write_word` |
| [Scd41](gas/scd41/) | gas | init, `read`, `co2`, `temperature`, `humidity`, `read_co2`, `read_temperature`, `read_humidity`, `data_ready`, `read_measurement`, `start_periodic`, `start_low_power_periodic`, `stop_periodic`, `measure_single_shot`, `measure_single_shot_rht_only`, temperature offset, altitude, `set_ambient_pressure`, auto calibration, `force_recalibration`, `persist_settings`, `serial_number`, `self_test`, `factory_reset`, `reinit`, `read_word`, `write_word` |
| [NEO6](gnss/neo6/) | gnss | init, `update`, `latitude`, `longitude`, `altitude` |
| [DHT11](humidity/dht11/) | humidity | init, `read_temperature`, `read_humidity` |
| [MPU6050](imu/mpu6050/) | imu | init, `accel_x`, `accel_y`, `accel_z`, `gyro_x`, `gyro_y`, `gyro_z`, `temperature`, `data_ready` |
| [MCP23008](io_expander/mcp23008/) | io_expander | init, `set_pin_mode`, `write_pin`, `read_pin`, `read_port`, `write_port`, `configure_pullup`, `configure_polarity`, `set_default_value`, `enable_pin_interrupt`, `poll_interrupt`, `read_capture`, `reset` |
| [PCA6408A](io_expander/pca6408a/) | io_expander | init, `set_pin_mode`, `write_pin`, `read_pin`, `read_port`, `write_port`, `configure_polarity`, `set_direction`, `get_direction`, `poll_interrupt`, `reset` |
| [PCA6416A](io_expander/pca6416a/) | io_expander | init, `set_pin_mode`, `write_pin`, `read_pin`, `read_port`, `write_port`, `read_all`, `write_all`, `configure_polarity`, `set_direction`, `get_direction`, `poll_interrupt`, `reset` |
| [PCA9539](io_expander/pca9539/) | io_expander | init, `set_pin_mode`, `write_pin`, `read_pin`, `read_port`, `write_port`, `read_all`, `write_all`, `configure_polarity`, `set_direction`, `get_direction`, `poll_interrupt`, `reset` |
| [MCP23017](io_expander/mcp23017/) | io_expander | init, `set_pin_mode`, `write_pin`, `read_pin` |
| [PCF8574](io_expander/pcf8574/) | io_expander | init, `set_pin_mode`, `write_pin`, `read_pin` |
| [PCF8575](io_expander/pcf8575/) | io_expander | init, `set_pin_mode`, `write_pin`, `read_pin` |
| [SK6812RGBW](led/sk6812rgbw/) | led | init, `fill`, `set_pixel`, `show`, `off` |
| [TCA9554](io_expander/tca9554/) | io_expander | init, `set_pin_mode`, `write_pin`, `read_pin`, `read_port`, `write_port`, `configure_polarity`, `set_direction`, `get_direction`, `poll_interrupt`, `reset` |
| [TEA5767](comms/tea5767/) | comms | init, `set_frequency`, `frequency`, `mute`, `seek`, `set_mono`, `standby`, `is_stereo`, `signal_level` |
| [WS2812B](led/ws2812b/) | led | init, `fill`, `set_pixel`, `show`, `off` |
| [APDS9960](light/apds9960/) | light | init, `color_clear`, `color_red`, `color_green`, `color_blue`, `enable_proximity`, `proximity` |
| [MAX44009](light/max44009/) | light | init, `lux`, `is_overrange`, `resolution`, `set_continuous`, `set_automatic`, `set_manual`, `set_thresholds`, `get_low_threshold`, `get_high_threshold`, `set_threshold_delay`, `get_threshold_delay`, `enable_interrupt`, `disable_interrupt`, `poll_interrupt` |
| [Si1145](light/si1145/) | light | init, `proximity`, `uv_index`, `visible`, `infrared`, `read_proximity`, `read_temperature_raw`, `read_vdd_raw`, `set_channels`, `set_led_current`, `set_ps_photodiode`, `set_gain`, `set_high_range`, `start_autonomous`, `pause`, `force`, `poll_interrupt`, `reset` |
| [TSL2561](light/tsl2561/) | light | init, `read_lux`, `auto_range`, `ch0`, `ch1`, `set_gain`, `get_gain`, `set_integration_time`, `get_integration_time`, `set_package`, `power_up`, `power_down`, `is_powered`, `start_manual`, `stop_manual`, `set_thresholds`, `get_low_threshold`, `get_high_threshold`, `configure_interrupt`, `poll_interrupt`, `clear_interrupt`, `read_id` |
| [TSL2591](light/tsl2591/) | light | init, `read`, `ch0`, `ch1`, `set_gain`, `get_gain`, `set_integration_time`, `get_integration_time`, `integration_time`, `auto_gain`, `enable`, `disable`, `data_valid`, `set_thresholds`, `set_no_persist_thresholds`, `set_persistence`, `set_sleep_after_interrupt`, `enable_interrupt`, `disable_interrupt`, `force_interrupt`, `clear_interrupt`, `poll_interrupt`, `aint`, `npintr`, `device_id`, `reset`, `lux_from_raw` |
| [VCNL4040](light/vcnl4040/) | light | init, `read_proximity`, `read_lux`, `read_als`, `read_white`, `set_als_integration_time`, `get_als_integration_time`, `set_als_persistence`, `als_enable`, `als_disable`, `set_als_thresholds`, `get_als_threshold_low`, `get_als_threshold_high`, `ps_enable`, `ps_disable`, `set_ps_resolution`, `set_ps_duty`, `set_ps_integration_time`, `set_ps_persistence`, `set_ps_multi_pulse`, `set_led_current`, `set_ps_thresholds`, `get_ps_threshold_low`, `get_ps_threshold_high`, `set_ps_cancellation`, `set_ps_sunlight_cancel`, `set_white_channel`, `set_ps_smart_persistence`, `set_ps_active_force`, `trigger_ps`, `set_ps_logic_output`, `device_id`, `status`, `enable_interrupt`, `disable_interrupt`, `poll_interrupt` |
| [VCNL4200](light/vcnl4200/) | light | init, `read_proximity`, `read_lux`, `read_als`, `read_white`, `set_als_integration_time`, `get_als_integration_time`, `set_als_persistence`, `set_als_interrupt_channel`, `als_enable`, `als_disable`, `set_als_thresholds`, `get_als_threshold_low`, `get_als_threshold_high`, `ps_enable`, `ps_disable`, `set_ps_resolution`, `set_ps_duty`, `set_ps_integration_time`, `set_ps_persistence`, `set_ps_multi_pulse`, `set_led_current`, `set_ps_thresholds`, `get_ps_threshold_low`, `get_ps_threshold_high`, `set_ps_cancellation`, `set_ps_sunlight`, `set_ps_smart_persistence`, `set_ps_active_force`, `trigger_ps`, `set_ps_logic_output`, `device_id`, `status`, `enable_interrupt`, `disable_interrupt`, `poll_interrupt` |
| [VEML6070](light/veml6070/) | light | init, `uva`, `irradiance`, `set_integration_time`, `integration_time`, `refresh_time`, `shutdown`, `wake`, `set_ack`, `command`, `poll_interrupt`, `enable_interrupt`, `disable_interrupt` |
| [VEML6075](light/veml6075/) | light | init, `read_uva`, `read_uvb`, `read_uvcomp1`, `read_uvcomp2`, `read_uv_index`, `read_uva_irradiance`, `read_uvb_irradiance`, `set_integration_time`, `get_integration_time`, `set_high_dynamic`, `power_on`, `shutdown`, `set_active_force`, `trigger`, `set_compensation_coefficients`, `device_id` |
| [VEML7700](light/veml7700/) | light | init, `read_lux`, `read_raw`, `read_white`, `resolution`, `set_gain`, `get_gain`, `set_integration_time`, `get_integration_time`, `set_persistence`, `set_thresholds`, `get_threshold_low`, `get_threshold_high`, `enable_threshold_flags`, `read_interrupt_flags`, `set_power_saving`, `shutdown`, `wake`, `read_id`, `auto_range` |
| [PCA9541](other/pca9541/) | other | init, `has_control`, `acquire`, `release`, `recover_bus`, `is_connected`, `connect`, `disconnect`, `get_control`, `set_interrupt_mask`, `get_interrupt_mask`, `test_interrupt`, `poll_interrupt` |
| [AS5600](magnetometer/as5600/) | magnetometer | init, `angle`, `angle_raw`, `is_magnet_detected`, `is_magnet_too_strong`, `is_magnet_too_weak` |
| [EEPROM24AA02UID](memory/24aa02uid/) | memory | init, `read_uid`, `read_byte`, `write_byte` |
| [EERAM47XXX](memory/47xxx/) | memory | init, `read_byte`, `write_byte`, `read`, `write`, `fill`, `size`, `read_status`, `array_modified`, `auto_store_enabled`, `set_auto_store`, `event`, `clear_event`, `block_protect`, `set_block_protect`, `store`, `recall` |
| [MB85RC](memory/mb85rc/) | memory | init, `read_byte`, `write_byte`, `read`, `write`, `fill`, `size`, `read_device_id` |
| [INA219](power/ina219/) | power | init, `voltage`, `shunt_voltage`, `current`, `power` |
| [INA226](power/ina226/) | power | init, `read_voltage`, `read_current`, `read_power` |
| [INA260](power/ina260/) | power | init, `read_voltage`, `read_current`, `read_power` |
| [INA3221](power/ina3221/) | power | init, `read_voltage`, `read_current`, `read_power` (each takes a `channel` param) |
| [BMP180](pressure/bmp180/) | pressure | init, `read_temperature`, `read_pressure`, `read_altitude` |
| [BMP280](pressure/bmp280/) | pressure | init, `read_temperature`, `read_pressure`, `read_altitude` |
| [MFRC522](rfid/mfrc522/) | rfid | init, `is_card_present`, `read_uid` |
| [St25dv](rfid/st25dv/) | rfid | init, `read`, `write`, `memory_size`, `ic_reference`, `uid`, `ic_revision`, `read_system`, `write_system`, `present_password`, `write_password`, `session_open`, `set_area_end`, `set_area_protection`, `get_area_rf_protection`, `get_area_i2c_protection`, `set_gpo`, `get_gpo`, `set_gpo_runtime`, `set_interrupt_pulse`, `field_present`, `set_energy_harvesting`, `set_rf_state`, `enable_mailbox`, `disable_mailbox`, `mailbox_has_rf_message`, `mailbox_has_host_message`, `mailbox_write`, `mailbox_read`, `set_mailbox_watchdog`, `lock_ccfile`, `write_ndef`, `read_ndef`, `wait_write_complete`, `poll_interrupt`, `enable_interrupt`, `disable_interrupt` |
| [BQ32000](rtc/bq32000/) | rtc | init, `set_datetime`, `year`, `month`, `day`, `weekday`, `hour`, `minute`, `second`, `oscillator_failed`, `clear_oscillator_fail`, `stop_oscillator`, `start_oscillator`, `set_century`, `century_enabled`, `century_bit`, `set_calibration`, `calibration`, `set_irq`, `set_calibration_output`, `enable_trickle_charge`, `disable_trickle_charge`, `read_register`, `write_register` |
| [Ds1307](rtc/ds1307/) | rtc | init, `set_datetime`, `year`, `month`, `day`, `weekday`, `hour`, `minute`, `second`, `is_running`, `halt`, `start`, `valid`, `set_time`, `set_date`, `time_text`, `date_text`, `set_hour_mode`, `set_square_wave`, `set_output`, `control`, `read_ram`, `write_ram` |
| [Ds1371](rtc/ds1371/) | rtc | init, `get_seconds`, `set_seconds`, `get_year`, `get_month`, `get_day`, `get_weekday`, `get_hour`, `get_minute`, `get_second`, `set_datetime`, `oscillator_stopped`, `clear_oscillator_flag`, `start_oscillator`, `stop_oscillator`, `set_square_wave`, `set_alarm`, `set_watchdog`, `feed_watchdog`, `get_watchdog`, `disable_alarm`, `alarm_flag`, `clear_alarm_flag`, `read_ram`, `write_ram`, `get_control`, `poll_interrupt`, `enable_interrupt`, `disable_interrupt` |
| [Max31341](rtc/max31341/) | rtc | init, `get_year`, `get_month`, `get_day`, `get_weekday`, `get_hour`, `get_minute`, `get_second`, `set_datetime`, `revision`, `oscillator_stopped`, `start_oscillator`, `stop_oscillator`, `soft_reset`, `set_alarm`, `get_alarm`, `disable_alarm`, `alarm_flag`, `clear_flags`, `set_square_wave`, `set_timer`, `pause_timer`, `resume_timer`, `stop_timer`, `read_timer`, `set_external_clock`, `set_comparator`, `set_power_management`, `set_trickle_charger`, `set_digital_interrupt_polarity`, `set_timeout`, `enter_data_retention`, `exit_data_retention`, `read_ram`, `write_ram`, `poll_interrupt`, `enable_interrupt`, `disable_interrupt` |
| [MCP7940N](rtc/mcp7940n/) | rtc | init, `get_year`, `get_month`, `get_day`, `get_weekday`, `get_hour`, `get_minute`, `get_second`, `set_datetime`, `oscillator_running`, `start_oscillator`, `stop_oscillator`, `enable_battery`, `power_failed`, `read_power_fail_times`, `clear_power_fail`, `is_leap_year`, `set_alarm`, `get_alarm`, `disable_alarm`, `alarm_flag`, `clear_alarm_flag`, `set_square_wave`, `set_output`, `set_trim`, `get_trim`, `use_external_clock`, `read_sram`, `write_sram`, `poll_interrupt`, `enable_interrupt`, `disable_interrupt` |
| [PCF8563](rtc/pcf8563/) | rtc | init, `set_datetime`, `year`, `month`, `day`, `weekday`, `hour`, `minute`, `second`, `clock_valid`, `clear_vl`, `stop`, `start`, `set_alarm`, `alarm_minute`, `alarm_hour`, `alarm_day`, `alarm_weekday`, `disable_alarm`, `configure_timer`, `disable_timer`, `read_timer`, `set_clock_output`, `set_century`, `alarm_flag`, `timer_flag`, `clear_alarm_flag`, `clear_timer_flag`, `enable_interrupt`, `disable_interrupt`, `poll_interrupt` |
| [PCF8573](rtc/pcf8573/) | rtc | init, `set_time`, `month`, `day`, `hour`, `minute`, `power_failed`, `clear_power_failed`, `noda`, `sec_level`, `min_level`, `set_alarm`, `alarm_month`, `alarm_day`, `alarm_hour`, `alarm_minute`, `set_compare_date`, `alarm_flag`, `clear_alarm_flag`, `adjust_time`, `reset_prescaler`, `set_day`, `poll_interrupt` |
| [ADS7828](adc_dac/ads7828/) | adc_dac | init, `read_raw`, `read_voltage`, `read_differential`, `read_signed_differential`, `set_reference`, `power_down` |
| [DS3502](adc_dac/ds3502/) | adc_dac | init, `set_wiper`, `get_wiper`, `set_voltage`, `get_voltage`, `set_ratio`, `get_ratio`, `get_resistance_low`, `get_resistance_high`, `increment`, `store_wiper`, `set_mode`, `get_mode`, `wait_ready`, `set_endpoints` |
| [PCA9536](io_expander/pca9536/) | io_expander | init, `set_pin_mode`, `write_pin`, `read_pin`, `read_port`, `write_port`, `configure_polarity`, `set_direction`, `get_direction`, `poll_changes`, `reset` |
| [Sgp30](gas/sgp30/) | gas | init, `read`, `co2eq`, `tvoc`, `read_co2eq`, `read_tvoc`, `read_raw`, `h2`, `ethanol`, `get_baseline`, `baseline_co2eq`, `baseline_tvoc`, `set_baseline`, `set_humidity`, `set_humidity_from_rh`, `init_air_quality`, `self_test`, `feature_set`, `serial_id`, `soft_reset`, `read_word`, `write_command` |
| [Sgp40](gas/sgp40/) | gas | init, `read`, `voc_raw`, `voc_index`, `read_raw`, `read_voc_index`, `set_compensation`, `default_compensation`, `reset_algorithm`, `self_test`, `heater_off`, `serial_number`, `soft_reset`, `read_word`, `write_command` |
| [Sps30](gas/sps30/) | gas | init, `read`, `pm1_0`, `pm2_5`, `pm4_0`, `pm10`, `nc0_5`, `nc1_0`, `nc2_5`, `nc4_0`, `nc10`, `typical_size_um`, `data_ready`, `start`, `stop`, `set_cleaning_interval`, `get_cleaning_interval`, `start_fan_cleaning`, `article_code`, `serial_number`, `reset`, `read_word`, `write_command` |

## Using these blocks

Import a chip's `<Chip>.m5b2` into UiFlow 2 via **Extension → Import**. The init block
constructs the driver over I²C (bus/address inputs) and names the instance; every other
block calls the matching method on that named instance, mirroring how UiFlow 2's own
device blocks work. Place the init block once, before any other block for that chip, in
your flow.

The `periph` package must be present on the device's filesystem (or frozen into the
firmware) for the wrapped driver to import at runtime.
