cmake_minimum_required(VERSION 3.22.1)
project("tucana_native_suite" LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

find_library(log-lib log)
find_library(jnigraphics-lib jnigraphics)

set(TUCANA_COMMON_FLAGS
    -O3
    -ffast-math
    -fno-exceptions
    -fno-rtti
    -Wall
    -Wextra
)

function(add_tucana_engine TARGET_NAME SOURCE_FILE LINK_JNIGRAPHICS)
    add_library(${TARGET_NAME} SHARED ${SOURCE_FILE})
    target_compile_options(${TARGET_NAME} PRIVATE ${TUCANA_COMMON_FLAGS})
    if(LINK_JNIGRAPHICS)
        target_link_libraries(${TARGET_NAME} ${log-lib} ${jnigraphics-lib})
    else()
        target_link_libraries(${TARGET_NAME} ${log-lib})
    endif()
endfunction()

add_tucana_engine(tucana_core     tucana_core.cpp     FALSE)
add_tucana_engine(tucana_yuv      tucana_yuv.cpp      FALSE)
add_tucana_engine(tucana_align    tucana_align.cpp    FALSE)
add_tucana_engine(tucana_remosaic tucana_remosaic.cpp FALSE)
add_tucana_engine(tucana_bokeh    tucana_bokeh.cpp    TRUE)
add_tucana_engine(tucana_tele     tucana_tele.cpp     FALSE)
add_tucana_engine(tucana_night    tucana_night.cpp    FALSE)
add_tucana_engine(tucana_hdr      tucana_hdr.cpp      FALSE)
add_tucana_engine(tucana_luma     tucana_luma.cpp     FALSE)
add_tucana_engine(tucana_sat      tucana_sat.cpp      FALSE)
