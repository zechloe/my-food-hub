cmake_minimum_required(VERSION 3.18)
project(mp3 C)
set(L ${CMAKE_CURRENT_SOURCE_DIR}/lame) # tools/mp3.sh fetches it
set(P ${L}/libmp3lame)
add_library(mp3 SHARED mp3.c
        ${P}/VbrTag.c ${P}/bitstream.c ${P}/encoder.c ${P}/fft.c ${P}/gain_analysis.c ${P}/id3tag.c ${P}/lame.c
        ${P}/newmdct.c ${P}/presets.c ${P}/psymodel.c ${P}/quantize.c ${P}/quantize_pvt.c ${P}/reservoir.c ${P}/set_get.c
        ${P}/tables.c ${P}/takehiro.c ${P}/util.c ${P}/vbrquantize.c ${P}/version.c)
target_compile_definitions(mp3 PRIVATE HAVE_CONFIG_H)
target_compile_options(mp3 PRIVATE -O3 -w)
target_include_directories(mp3 PRIVATE ${CMAKE_CURRENT_SOURCE_DIR} ${L}/include ${P})
target_link_options(mp3 PRIVATE -Wl,-z,max-page-size=16384)
target_link_libraries(mp3 m)
