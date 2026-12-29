#pragma once
#include <cstdint>
#include <string>
#include <vector>

struct AAssetManager;
struct ANativeWindow;

namespace android_platform {

void SetPathsAndAssets(AAssetManager* mgr, const std::string& files_dir, const std::string& external_dir, const std::string& game_path);
AAssetManager* AssetManager();
const std::string& FilesDir();
const std::string& ExternalDir();
const std::string& GamePath();

// Read a file from APK assets (relative path like "default.xbe" or "chr/foo.bin")
bool ReadAsset(const std::string& rel_path, std::vector<uint8_t>& out);
bool AssetExists(const std::string& rel_path);

// Surface / window lifecycle
ANativeWindow* NativeWindow();
uint32_t SurfaceWidth();
uint32_t SurfaceHeight();
uint64_t SurfaceGeneration();
bool IsPaused();
void WaitUntilResumed();

// Touch / gamepad input state
void SetTouchPadState(uint16_t buttons, const uint8_t analog[8], int16_t lx, int16_t ly, int16_t rx, int16_t ry);
void SetGamepadState(int port, bool connected, uint16_t buttons, const uint8_t analog[8], int16_t lx, int16_t ly, int16_t rx, int16_t ry);
void ToggleConfigMenu();

// Runtime settings controlled by Android Menu
int RenderPercent();
void SetRenderPercent(int pct);
int AspectMode();  // 0 = Fill, 1 = 16:9, 2 = 4:3
void SetAspectMode(int mode);
float AudioVolume();
void SetAudioVolume(float vol);
float CurrentFps();
void SetCurrentFps(float fps);

int FpsOverlayPos();
void SetFpsOverlayPos(int pos);
int TouchOpacityPct();
void SetTouchOpacityPct(int pct);
int TouchScalePct();
void SetTouchScalePct(int pct);
uint32_t OverlayEpoch();

}  // namespace android_platform
