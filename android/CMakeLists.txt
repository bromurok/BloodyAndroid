cmake_minimum_required(VERSION 3.22.1)
project(BloodyRoarAndroid LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

get_filename_component(ROOT_DIR "${CMAKE_CURRENT_SOURCE_DIR}/.." ABSOLUTE)
set(SDK_DIR "${ROOT_DIR}/sdk")
set(DEPS_CACHE "${ROOT_DIR}/out/build/release/_deps")

include(FetchContent)

if(EXISTS "${DEPS_CACHE}/tomlplusplus-src/include/toml++/toml.hpp")
    set(TOML_INC "${DEPS_CACHE}/tomlplusplus-src/include")
else()
    FetchContent_Declare(tomlplusplus GIT_REPOSITORY https://github.com/marzer/tomlplusplus.git GIT_TAG v3.4.0 GIT_SHALLOW TRUE)
    FetchContent_MakeAvailable(tomlplusplus)
    set(TOML_INC "${tomlplusplus_SOURCE_DIR}/include")
endif()

if(EXISTS "${DEPS_CACHE}/imgui-src/imgui.h")
    set(IMGUI_DIR "${DEPS_CACHE}/imgui-src")
else()
    FetchContent_Declare(imgui GIT_REPOSITORY https://github.com/ocornut/imgui.git GIT_TAG v1.91.0 GIT_SHALLOW TRUE)
    FetchContent_MakeAvailable(imgui)
    set(IMGUI_DIR "${imgui_SOURCE_DIR}")
endif()

if(EXISTS "${DEPS_CACHE}/vulkan_headers-src/include/vulkan/vulkan.h")
    set(VULKAN_INC "${DEPS_CACHE}/vulkan_headers-src/include")
else()
    FetchContent_Declare(vulkan_headers GIT_REPOSITORY https://github.com/KhronosGroup/Vulkan-Headers.git GIT_TAG main GIT_SHALLOW TRUE)
    FetchContent_MakeAvailable(vulkan_headers)
    set(VULKAN_INC "${vulkan_headers_SOURCE_DIR}/include")
endif()

set(NDK_SHADERC_INC "${ANDROID_NDK}/sources/third_party/shaderc/libshaderc/include")
set(SHADERC_LIB "${CMAKE_CURRENT_SOURCE_DIR}/third_party/shaderc_build/obj/local/${ANDROID_ABI}/libshaderc_combined.a")

# Compute SHA-1 for USA, EUR, JPN
file(SHA1 "${ROOT_DIR}/assets/default.xbe" SHA1_USA)
if(EXISTS "${ROOT_DIR}/assets/default_eur.xbe")
    file(SHA1 "${ROOT_DIR}/assets/default_eur.xbe" SHA1_EUR)
else()
    set(SHA1_EUR "")
endif()
if(EXISTS "${ROOT_DIR}/assets/default_jpn.xbe")
    file(SHA1 "${ROOT_DIR}/assets/default_jpn.xbe" SHA1_JPN)
else()
    set(SHA1_JPN "")
endif()

# Tiny probe library to auto-detect USA / EUR / JPN from folder or .iso
add_library(bloodyroar_probe SHARED
    "${CMAKE_CURRENT_SOURCE_DIR}/app/src/main/cpp/probe/android_probe.cpp"
    "${SDK_DIR}/runtime/kernel/disc.cpp"
    "${SDK_DIR}/runtime/kernel/crypto.cpp"
    "${SDK_DIR}/runtime/core/log.cpp"
)
target_include_directories(bloodyroar_probe PRIVATE "${SDK_DIR}/runtime")
target_compile_definitions(bloodyroar_probe PRIVATE
    SHA1_USA="${SHA1_USA}"
    SHA1_EUR="${SHA1_EUR}"
    SHA1_JPN="${SHA1_JPN}"
)
target_link_libraries(bloodyroar_probe PRIVATE log)

# Region-independent host/GPU/ImGui sources (no image_symbols.h dependency)
set(COMMON_HOST_SOURCES
    "${ROOT_DIR}/src/gpu/vulkan.cpp"
    "${ROOT_DIR}/src/gpu/backend.cpp"
    "${ROOT_DIR}/src/gpu/enhancements.cpp"
    "${ROOT_DIR}/src/audio/xaudio2.cpp"
    "${ROOT_DIR}/src/app/settings.cpp"
    "${ROOT_DIR}/src/common/config_menu.cpp"
    "${ROOT_DIR}/src/common/netplay.cpp"
    "${SDK_DIR}/runtime/core/log.cpp"
    "${SDK_DIR}/runtime/gpu/render_thread.cpp"
    "${SDK_DIR}/runtime/gpu/shaders.cpp"
    "${SDK_DIR}/runtime/gpu/texture.cpp"
    "${SDK_DIR}/runtime/gpu/vertex.cpp"
    "${SDK_DIR}/runtime/kernel/crypto.cpp"
    "${SDK_DIR}/runtime/kernel/disc.cpp"
    "${SDK_DIR}/runtime/kernel/memory.cpp"
    "${SDK_DIR}/runtime/kernel/objects.cpp"
    "${SDK_DIR}/runtime/kernel/rtl.cpp"
    "${IMGUI_DIR}/imgui.cpp"
    "${IMGUI_DIR}/imgui_draw.cpp"
    "${IMGUI_DIR}/imgui_tables.cpp"
    "${IMGUI_DIR}/imgui_widgets.cpp"
    "${IMGUI_DIR}/backends/imgui_impl_vulkan.cpp"
    "${CMAKE_CURRENT_SOURCE_DIR}/app/src/main/cpp/android_input.cpp"
)

add_library(bloodyroar_common OBJECT ${COMMON_HOST_SOURCES})
target_include_directories(bloodyroar_common PRIVATE
    "${ROOT_DIR}/src"
    "${SDK_DIR}/runtime"
    "${CMAKE_CURRENT_SOURCE_DIR}/app/src/main/cpp"
)
target_include_directories(bloodyroar_common SYSTEM PRIVATE
    "${IMGUI_DIR}"
    "${TOML_INC}"
    "${VULKAN_INC}"
    "${NDK_SHADERC_INC}"
)
target_compile_definitions(bloodyroar_common PRIVATE
    VK_NO_PROTOTYPES
    VK_USE_PLATFORM_ANDROID_KHR
    IMGUI_IMPL_VULKAN_NO_PROTOTYPES
    TOML_EXCEPTIONS=0
)
target_compile_options(bloodyroar_common PRIVATE
    -O3 -fno-strict-aliasing -fno-math-errno -fno-trapping-math -Wno-unused-function -Wno-unused-variable
)

# Region-dependent runtime sources (depend on image_symbols.h per region)
set(REGION_RUNTIME_SOURCES
    "${SDK_DIR}/runtime/cpu/dispatch.cpp"
    "${SDK_DIR}/runtime/kernel/boot.cpp"
    "${SDK_DIR}/runtime/kernel/ordinals.cpp"
    "${SDK_DIR}/runtime/kernel/threads.cpp"
    "${SDK_DIR}/runtime/xdk/bink.cpp"
    "${SDK_DIR}/runtime/xdk/crt_math.cpp"
    "${SDK_DIR}/runtime/xdk/d3d8.cpp"
    "${SDK_DIR}/runtime/xdk/xapi.cpp"
    "${SDK_DIR}/runtime/xdk/xnet.cpp"
    "${ROOT_DIR}/src/xdk/dsound.cpp"
    "${ROOT_DIR}/src/kernel/files.cpp"
    "${ROOT_DIR}/src/kernel/xboxkrnl.cpp"
    "${ROOT_DIR}/src/app/game_files.cpp"
    "${ROOT_DIR}/src/common/game_info.cpp"
    "${CMAKE_CURRENT_SOURCE_DIR}/app/src/main/cpp/android_main.cpp"
)

function(add_region_lib target game_dir xbe_sha1)
    set(GEN_DIR "${ROOT_DIR}/generated/${game_dir}")
    file(GLOB GAME_SOURCES CONFIGURE_DEPENDS "${ROOT_DIR}/src/${game_dir}/*.cpp")
    file(GLOB GEN_SOURCES CONFIGURE_DEPENDS "${GEN_DIR}/x86_recomp.*.cpp" "${GEN_DIR}/x86_func_mapping.cpp")
    set_source_files_properties(${GEN_SOURCES} PROPERTIES
        COMPILE_OPTIONS "-O3;-fno-strict-aliasing;-fno-math-errno;-fno-trapping-math;-Wno-unused-label;-Wno-parentheses-equality;-Wno-unused-variable"
    )
    set(XBE_HASH "${CMAKE_CURRENT_BINARY_DIR}/${target}_xbe.cpp")
    file(CONFIGURE OUTPUT "${XBE_HASH}" CONTENT "extern const char kImageSha1[] = \"${xbe_sha1}\";\n")

    add_library(${target} SHARED
        $<TARGET_OBJECTS:bloodyroar_common>
        ${REGION_RUNTIME_SOURCES}
        ${GAME_SOURCES}
        ${GEN_SOURCES}
        ${XBE_HASH}
    )
    target_include_directories(${target} PRIVATE
        "${ROOT_DIR}/src"
        "${SDK_DIR}/runtime"
        "${GEN_DIR}"
        "${CMAKE_CURRENT_SOURCE_DIR}/app/src/main/cpp"
    )
    target_include_directories(${target} SYSTEM PRIVATE
        "${IMGUI_DIR}"
        "${TOML_INC}"
        "${VULKAN_INC}"
    )
    target_compile_definitions(${target} PRIVATE
        VK_NO_PROTOTYPES
        VK_USE_PLATFORM_ANDROID_KHR
        IMGUI_IMPL_VULKAN_NO_PROTOTYPES
        TOML_EXCEPTIONS=0
    )
    target_compile_options(${target} PRIVATE
        -O3 -fno-strict-aliasing -fno-math-errno -fno-trapping-math -Wno-unused-function -Wno-unused-variable
    )
    target_link_libraries(${target} PRIVATE
        android
        log
        aaudio
        vulkan
        "${SHADERC_LIB}"
    )
endfunction()

add_region_lib(bloodyroar_usa game "${SHA1_USA}")
if(EXISTS "${ROOT_DIR}/generated/game_eur/x86_func_mapping.cpp" AND SHA1_EUR)
    add_region_lib(bloodyroar_eur game_eur "${SHA1_EUR}")
endif()
if(EXISTS "${ROOT_DIR}/generated/game_jpn/x86_func_mapping.cpp" AND SHA1_JPN)
    add_region_lib(bloodyroar_jpn game_jpn "${SHA1_JPN}")
endif()
