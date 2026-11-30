cmake_minimum_required(VERSION 3.24)
project(sa_cesium LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(CMAKE_CXX_VISIBILITY_PRESET hidden)
set(CMAKE_VISIBILITY_INLINES_HIDDEN ON)

# Cesium Native and its vcpkg dependencies are built by the build script.
find_package(cesium-native CONFIG REQUIRED)

add_library(sa_cesium SHARED src/sa_cesium.cpp)
target_include_directories(sa_cesium PUBLIC include)
target_link_libraries(sa_cesium PRIVATE
    Cesium3DTilesSelection
    Cesium3DTilesContent
    CesiumRasterOverlays
    CesiumGltfContent
    CesiumCurl
    CesiumAsync
    CesiumGeospatial
    CesiumGeometry
    CesiumGltf
    CesiumImage
    CesiumUtility)

if(MSVC)
    target_compile_options(sa_cesium PRIVATE /W4 /permissive-)
else()
    target_compile_options(sa_cesium PRIVATE -Wall -Wextra -Wno-unused-parameter)
    # Keep static dependency symbols out of the export table.
    if(NOT APPLE)
        target_link_options(sa_cesium PRIVATE -Wl,--exclude-libs,ALL -Wl,--no-undefined)
        # Full RELRO makes the relocation tables read only after loading.
        target_link_options(sa_cesium PRIVATE -Wl,-z,relro -Wl,-z,now)
    endif()
endif()

install(TARGETS sa_cesium LIBRARY DESTINATION . RUNTIME DESTINATION .)
