from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.comms.si4703 import Si4703Full as _Si4703Full
from periph.connection.output_pin import MicroPythonOutputPin as _periph_out_pin

if ${_rst_pin} >= 0:
    _Si4703Full.reset_2wire(_periph_out_pin(${_rst_pin}))
_periph_si4703 = _Si4703Full(_periph_i2c_conn(${_address}, bus=${_bus}),
                             frequency_mhz=${_frequency_mhz}, volume=${_volume})
