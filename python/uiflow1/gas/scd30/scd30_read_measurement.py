_periph_scd30_t = _periph_scd30.read_measurement()
_periph_scd30.m = {'co2_ppm': _periph_scd30_t[0], 'temperature_c': _periph_scd30_t[1], 'humidity_rh': _periph_scd30_t[2]}