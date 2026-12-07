set(CPP_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../../../..)

idf_component_register(
    SRCS "main.cpp"
        ${CPP_DIR}/src/connection/HUB75Connection.cpp
    INCLUDE_DIRS "."
        ${CPP_DIR}/src/connection
        ${CPP_DIR}/tests/connection
    REQUIRES esp_driver_gpio esp_driver_dma esp_hw_support esp_rom esp_timer soc
)
