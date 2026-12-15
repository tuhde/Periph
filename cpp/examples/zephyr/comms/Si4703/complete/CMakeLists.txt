cmake_minimum_required(VERSION 3.20)
find_package(Zephyr REQUIRED HINTS $ENV{ZEPHYR_BASE})
project(si4703_complete_zephyr)

set(CPP_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../../../../../)

target_sources(app PRIVATE
    main.cpp
    ${CPP_DIR}/src/chips/comms/Si4703.cpp
)
target_include_directories(app PRIVATE
    ${CPP_DIR}/src/connection
    ${CPP_DIR}/src/chips/comms
)
