cmake_minimum_required(VERSION 3.22.1)
project("tucana_turbo" LANGUAGES CXX)

add_library(
    tucana_turbo
    SHARED
    tucana_turbo.cpp
)

target_compile_options(
    tucana_turbo
    PRIVATE
    -O3
    -ffast-math
    -fno-exceptions
    -fno-rtti
)

find_library(log-lib log)
find_library(jnigraphics-lib jnigraphics)

target_link_libraries(
    tucana_turbo
    ${log-lib}
    ${jnigraphics-lib}
)
