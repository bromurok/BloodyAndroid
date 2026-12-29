# Bloody Roar Extreme - Android Port

[![AI Assisted](https://img.shields.io/badge/Assisted_by-Google_Gemini-4285F4?style=for-the-badge&logo=google&logoColor=white)](https://deepmind.google/technologies/gemini/)
[![Platform](https://img.shields.io/badge/Platform-Android_arm64--v8a-3DDC84?style=for-the-badge&logo=android&logoColor=white)](https://github.com/bromurok/BloodyAndroid)
[![Backend](https://img.shields.io/badge/Backend-Vulkan-red?style=for-the-badge&logo=vulkan)](https://www.vulkan.org/)

An unofficial native **Android** port of the original Xbox version of **Bloody Roar Extreme** (*Bloody Roar: Primal Fury*), featuring a native Vulkan + `shaderc` renderer, `AAudio` low-latency sound, customizable on-screen touch controls, and an in-game Extra Settings menu — **by Bromurok**.

This port is based on static recompilation using the [Xbox XBE Recomp](https://github.com/TGP482/XboxXBE-Recomp) toolchain.

> [!NOTE]
> This repository does not contain any copyrighted game assets, ISOs, or proprietary code. You must provide the disc image (`.iso` / `.xiso`) or extracted game folder (`default.xbe`) from your own legally acquired copy of the game.

---

## Supported Game Regions

All three regional Xbox releases are supported and auto-detected when you select your game file or folder in the Android launcher:

| Region | Supported Formats | `default.xbe` SHA-1 | Notes |
| :--- | :--- | :--- | :--- |
| **USA (NTSC-U)** | `.iso`, `.xiso`, or extracted folder | `e58541178170e32ba71babce2c9ccf905bdb4db4` | English |
| **Europe (PAL)** | `.iso`, `.xiso`, or extracted folder | `60380ebc7bc976aefd7e75d72609a02fae74a507` | Multi-5 (Spanish, English, French, German, Italian) |
| **Japan (NTSC-J)** | `.iso`, `.xiso`, or extracted folder | `85d897dc5ae88f8914eda42d31be81b6386045fa` | Japanese |

> [!TIP]
> **Language Selection (European PAL version):**  
> When playing the **Europe (PAL)** release, a **Game Language** option appears inside the in-game `MENU` overlay (restart required to apply).

---

## Installation & Setup (Android)

1. Install the APK (`app-debug.apk` or release APK) on your Android device (`arm64-v8a`).
2. Open **Bloody Roar Extreme** and select your legally owned game `.iso` / `.xiso` file or extracted folder containing `default.xbe`.
3. The selected path is saved automatically (you can change it anytime from the launcher or via the **`GAME`** button at the top).

---

## Features

### Display & Graphics
- **Native Vulkan Backend**: Hardware-accelerated Vulkan renderer with runtime `shaderc` HLSL-to-SPIR-V compilation, pipeline cache, and automatic swapchain recovery on minimize/resume.
- **Internal Resolution Scale**: Adjustable from `20%` to `200%` in real time.
- **Aspect Ratio**: Switch between `FULL`, `16:9`, and `4:3`.
- **Graphics Enhancements**: Anti-Aliasing (`OFF` / `FXAA` / `SSAA`), Screen Filters (`OFF` / `SHARPEN` / `VIVID` / `SCANLINES` / `CRT` / `HDR`), and Anisotropic Filtering (`OFF` / `2X` / `4X` / `8X` / `16X`).
- **FPS & Memory Overlay**: Optional real-time FPS and memory counter (`TOP LEFT`, `TOP RIGHT`, `BOT LEFT`, `BOT RIGHT`).

### Audio
- **AAudio Backend**: Low-latency native Android `AAudio` output (48 kHz) with automatic silence when the app is minimized.
- **Enhanced Xbox ADPCM Streaming**: Hermite cubic resampling and dynamic AGC peak limiter.

### Controls & In-Game Menu
- **On-Screen Touch Controls**: D-Pad, `X` (**PUNCH**), `Y` (**GUARD**), `B` (**BEAST**), `A` (**KICK**), `LB / LT / RB / RT`, plus top bar buttons (`MENU`, `HIDE/PAD`, `GAME`, `START`).
- **In-Game `MENU` Overlay**: Bilingual (`ESPAÑOL` / `ENGLISH`) Bloody Roar-styled settings page accessible anytime. Touch controls hide automatically while the menu is open (with a live 1.5s preview when adjusting Touch Opacity or Touch Size).
- **Custom Touch Layout**: Drag and reposition buttons anywhere on screen, or reset to default positions.

---

## System Requirements (Android)

- **OS**: Android 8.0 (API 26) or newer (targetSdk 35)
- **Architecture**: `arm64-v8a` (64-bit ARM)
- **GPU**: Vulkan 1.1+ capable GPU
- **RAM**: 4 GB+ recommended
- **Storage**: ~2 GB for game files and saves

---

## Building from Source (Android)

1. Clone this repository:
   ```sh
   git clone https://github.com/bromurok/BloodyAndroid.git
   cd BloodyAndroid
   ```
2. Install **Android SDK** (API 35), **Android NDK**, **CMake**, and **JDK 21**.
3. Build the APK from the `android/` directory:
   ```sh
   cd android
   gradle assembleDebug --console=plain
   ```
   Output APK: `android/app/build/outputs/apk/debug/app-debug.apk`.

---

## Credits & Third Party
- **Android Port**: Bromurok
- [Xbox XBE Recomp](https://github.com/TGP482/XboxXBE-Recomp) by TGP482 (MIT License)
- [shaderc](https://github.com/google/shaderc) (Apache 2.0 License)
- [toml++](https://github.com/marzer/tomlplusplus) by Mark Gillard (MIT License)
- [Zydis](https://github.com/zyantific/zydis) (MIT License)
- [XenonRecomp](https://github.com/hedge-dev/XenonRecomp) by hedge-dev
