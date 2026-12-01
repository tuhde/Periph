from periph.connection.i2c_auto import I2CConnection as _periph_i2c_conn
from periph.chips.rtc.mcp7940n import MCP7940NFull as _MCP7940NFull, I2C_ADDRESS as _MCP7940N_ADDR

_periph_mcp7940n = _MCP7940NFull(_periph_i2c_conn(_MCP7940N_ADDR, bus=${_bus}))
