"""
file     Max31341
time     2026-11-30
author
email
license  Apache License 2.0
"""

from periph.connection.i2c_auto import I2CConnection
from periph.chips.rtc.max31341 import MAX31341Full


class Max31341:
    """
    note:
        en: ''
    details:
        color: '#C084FC'
        link: https://github.com/tuhde/Periph
        image: ''
        category: Custom
    example: ''
    """

    def __init__(self, bus: int = 0, address: int = 105):
        """
        label:
            en: '%1 init bus %2 address %3'
        params:
            bus:
                name: bus
                type: int
                default: '0'
                field: number
            address:
                name: address
                type: int
                default: '105'
                field: number
        """
        connection = I2CConnection(address, bus=bus)
        self._driver = MAX31341Full(connection)

    def get_year(self) -> int:
        """
        label:
            en: '%1 year'
        """
        return self._driver.get_datetime()[0]

    def get_month(self) -> int:
        """
        label:
            en: '%1 month'
        """
        return self._driver.get_datetime()[1]

    def get_day(self) -> int:
        """
        label:
            en: '%1 day'
        """
        return self._driver.get_datetime()[2]

    def get_weekday(self) -> int:
        """
        label:
            en: '%1 weekday (1=Mon..7=Sun)'
        """
        return self._driver.get_datetime()[3]

    def get_hour(self) -> int:
        """
        label:
            en: '%1 hour'
        """
        return self._driver.get_datetime()[4]

    def get_minute(self) -> int:
        """
        label:
            en: '%1 minute'
        """
        return self._driver.get_datetime()[5]

    def get_second(self) -> int:
        """
        label:
            en: '%1 second'
        """
        return self._driver.get_datetime()[6]

    def set_datetime(self, year: int, month: int, day: int, weekday: int, hour: int, minute: int, second: int):
        """
        label:
            en: '%1 set date/time year %2 month %3 day %4 weekday %5 hour %6 minute %7 second %8'
        params:
            year:
                name: year
                type: int
                default: '2027'
                field: number
                max: '2199'
                min: '2000'
            month:
                name: month
                type: int
                default: '1'
                field: number
                max: '12'
                min: '1'
            day:
                name: day
                type: int
                default: '1'
                field: number
                max: '31'
                min: '1'
            weekday:
                name: weekday
                type: int
                default: '5'
                field: number
                max: '7'
                min: '1'
            hour:
                name: hour
                type: int
                default: '0'
                field: number
                max: '23'
                min: '0'
            minute:
                name: minute
                type: int
                default: '0'
                field: number
                max: '59'
                min: '0'
            second:
                name: second
                type: int
                default: '0'
                field: number
                max: '59'
                min: '0'
        """
        self._driver.set_datetime(year, month, day, weekday, hour, minute, second)

    def revision(self) -> int:
        """
        label:
            en: '%1 revision'
        """
        return self._driver.revision()

    def oscillator_stopped(self) -> bool:
        """
        label:
            en: '%1 oscillator stopped (OSF)'
        """
        return self._driver.oscillator_stopped()

    def start_oscillator(self):
        """
        label:
            en: '%1 start oscillator'
        """
        self._driver.start_oscillator()

    def stop_oscillator(self):
        """
        label:
            en: '%1 stop oscillator'
        """
        self._driver.stop_oscillator()

    def soft_reset(self):
        """
        label:
            en: '%1 software reset'
        """
        self._driver.soft_reset()

    def set_alarm(self, index: int, second: int, minute: int, hour: int, day: int, date: int):
        """
        label:
            en: '%1 set alarm (1/2) %2 second (-1 any) %3 minute (-1 any) %4 hour (-1 any) %5 weekday (-1 any) %6 date (-1 any) %7'
        params:
            index:
                name: index
                type: int
                default: '1'
                field: number
                max: '2'
                min: '1'
            second:
                name: second
                type: int
                default: '-1'
                field: number
                max: '59'
                min: '-1'
            minute:
                name: minute
                type: int
                default: '-1'
                field: number
                max: '59'
                min: '-1'
            hour:
                name: hour
                type: int
                default: '-1'
                field: number
                max: '23'
                min: '-1'
            day:
                name: day
                type: int
                default: '-1'
                field: number
                max: '7'
                min: '-1'
            date:
                name: date
                type: int
                default: '-1'
                field: number
                max: '31'
                min: '-1'
        """
        self._driver.set_alarm(index, second=None if second < 0 else second,
                               minute=None if minute < 0 else minute, hour=None if hour < 0 else hour,
                               day=None if day < 0 else day, date=None if date < 0 else date)

    def get_alarm(self, index: int) -> dict:
        """
        label:
            en: '%1 alarm settings (dict) of alarm %2'
        params:
            index:
                name: index
                type: int
                default: '1'
                field: number
                max: '2'
                min: '1'
        """
        return self._driver.get_alarm(index)

    def disable_alarm(self, index: int):
        """
        label:
            en: '%1 disable alarm %2'
        params:
            index:
                name: index
                type: int
                default: '1'
                field: number
                max: '2'
                min: '1'
        """
        self._driver.disable_alarm(index)

    def alarm_flag(self, index: int) -> bool:
        """
        label:
            en: '%1 alarm flag of alarm %2'
        params:
            index:
                name: index
                type: int
                default: '1'
                field: number
                max: '2'
                min: '1'
        """
        return self._driver.alarm_flag(index)

    def clear_flags(self) -> int:
        """
        label:
            en: '%1 read and clear all flags'
        """
        return self._driver.clear_flags()

    def set_square_wave(self, frequency_hz: int):
        """
        label:
            en: '%1 square wave (1, 4096, 8192, 32768 Hz; 0 interrupt output) %2'
        params:
            frequency_hz:
                name: frequency_hz
                type: int
                default: '1'
                field: number
                max: '32768'
                min: '0'
        """
        self._driver.set_square_wave(frequency_hz or None)

    def set_timer(self, count: int, frequency_hz: int, repeat: int):
        """
        label:
            en: '%1 countdown count (1-255) %2 at Hz (1024, 256, 64, 16) %3 repeat (0/1) %4'
        params:
            count:
                name: count
                type: int
                default: '32'
                field: number
                max: '255'
                min: '1'
            frequency_hz:
                name: frequency_hz
                type: int
                default: '16'
                field: number
                max: '1024'
                min: '16'
            repeat:
                name: repeat
                type: int
                default: '0'
                field: number
                max: '1'
                min: '0'
        """
        self._driver.set_timer(count, frequency_hz, bool(repeat))

    def pause_timer(self):
        """
        label:
            en: '%1 pause timer'
        """
        self._driver.pause_timer()

    def resume_timer(self):
        """
        label:
            en: '%1 resume timer'
        """
        self._driver.resume_timer()

    def stop_timer(self):
        """
        label:
            en: '%1 stop timer'
        """
        self._driver.stop_timer()

    def read_timer(self) -> int:
        """
        label:
            en: '%1 timer count'
        """
        return self._driver.read_timer()

    def set_external_clock(self, frequency: int):
        """
        label:
            en: '%1 external clock (1, 50, 60, 32768 Hz; 0 internal) %2'
        params:
            frequency:
                name: frequency
                type: int
                default: '0'
                field: number
                max: '32768'
                min: '0'
        """
        self._driver.set_external_clock(frequency or None)

    def set_comparator(self, threshold_v: float, rising: int):
        """
        label:
            en: '%1 comparator threshold V (1.3, 1.7, 2.0, 2.2) %2 rising (0/1) %3'
        params:
            threshold_v:
                name: threshold_v
                type: float
                default: '1.7'
                field: number
                max: '2.2'
                min: '1.3'
            rising:
                name: rising
                type: int
                default: '0'
                field: number
                max: '1'
                min: '0'
        """
        self._driver.set_comparator(threshold_v, bool(rising))

    def set_power_management(self, mode: int):
        """
        label:
            en: '%1 power management (-1 auto, 0 VCC, 1 AIN) %2'
        params:
            mode:
                name: mode
                type: int
                default: '-1'
                field: number
                max: '1'
                min: '-1'
        """
        self._driver.set_power_management(None if mode < 0 else bool(mode))

    def set_trickle_charger(self, resistor_kohm: int, diode: int):
        """
        label:
            en: '%1 trickle charger kOhm (3, 6, 11; 0 off) %2 extra diode (0/1) %3'
        params:
            resistor_kohm:
                name: resistor_kohm
                type: int
                default: '0'
                field: number
                max: '11'
                min: '0'
            diode:
                name: diode
                type: int
                default: '0'
                field: number
                max: '1'
                min: '0'
        """
        self._driver.set_trickle_charger(resistor_kohm or None, bool(diode))

    def set_digital_interrupt_polarity(self, rising: int):
        """
        label:
            en: '%1 D1 rising edge (0/1) %2'
        params:
            rising:
                name: rising
                type: int
                default: '0'
                field: number
                max: '1'
                min: '0'
        """
        self._driver.set_digital_interrupt_polarity(bool(rising))

    def set_timeout(self, enabled: int):
        """
        label:
            en: '%1 I2C timeout (0/1) %2'
        params:
            enabled:
                name: enabled
                type: int
                default: '1'
                field: number
                max: '1'
                min: '0'
        """
        self._driver.set_timeout(bool(enabled))

    def enter_data_retention(self):
        """
        label:
            en: '%1 enter data retention'
        """
        self._driver.enter_data_retention()

    def exit_data_retention(self):
        """
        label:
            en: '%1 exit data retention'
        """
        self._driver.exit_data_retention()

    def read_ram(self, address: int, length: int) -> list:
        """
        label:
            en: '%1 RAM (list) from address %2 length %3'
        params:
            address:
                name: address
                type: int
                default: '0'
                field: number
                max: '63'
                min: '0'
            length:
                name: length
                type: int
                default: '1'
                field: number
                max: '64'
                min: '1'
        """
        return list(self._driver.read_ram(address, length))

    def write_ram(self, address: int, value: int):
        """
        label:
            en: '%1 write RAM address %2 byte %3'
        params:
            address:
                name: address
                type: int
                default: '0'
                field: number
                max: '63'
                min: '0'
            value:
                name: value
                type: int
                default: '0'
                field: number
                max: '255'
                min: '0'
        """
        self._driver.write_ram(address, bytes([value]))

    def poll_interrupt(self) -> int:
        """
        label:
            en: '%1 read and clear interrupt flags'
        """
        return self._driver.poll_interrupt()

    def enable_interrupt(self, source: int):
        """
        label:
            en: '%1 enable interrupt (1 alarm1, 2 alarm2, 4 timer, 16 D1, 32 AIN) %2'
        params:
            source:
                name: source
                type: int
                default: '1'
                field: number
                max: '55'
                min: '1'
        """
        self._driver.enable_interrupt(source)

    def disable_interrupt(self, source: int):
        """
        label:
            en: '%1 disable interrupt (1 alarm1, 2 alarm2, 4 timer, 16 D1, 32 AIN) %2'
        params:
            source:
                name: source
                type: int
                default: '1'
                field: number
                max: '55'
                min: '1'
        """
        self._driver.disable_interrupt(source)
