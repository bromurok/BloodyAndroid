#include "core/input.h"
#include "app/app.h"
#include "android_platform.h"

#include <algorithm>
#include <cstring>
#include <mutex>

namespace {

std::mutex g_input_lock;
input::Pad g_touch_pad{};
bool g_touch_active = false;
input::Pad g_gamepads[4]{};

inline int16_t ClampAxis(int32_t v) {
    return static_cast<int16_t>(std::clamp<int32_t>(v, -32768, 32767));
}

}  // namespace

namespace android_platform {

void SetTouchPadState(uint16_t buttons, const uint8_t analog[8], int16_t lx, int16_t ly, int16_t rx, int16_t ry) {
    std::lock_guard<std::mutex> lk(g_input_lock);
    g_touch_active = true;
    g_touch_pad.connected = true;
    g_touch_pad.buttons = buttons;
    if (analog) std::memcpy(g_touch_pad.analog, analog, 8);
    g_touch_pad.lx = lx;
    g_touch_pad.ly = ly;
    g_touch_pad.rx = rx;
    g_touch_pad.ry = ry;
}

void SetGamepadState(int port, bool connected, uint16_t buttons, const uint8_t analog[8], int16_t lx, int16_t ly, int16_t rx, int16_t ry) {
    if (port < 0 || port >= 4) return;
    std::lock_guard<std::mutex> lk(g_input_lock);
    auto& p = g_gamepads[port];
    p.connected = connected;
    p.buttons = buttons;
    if (analog) std::memcpy(p.analog, analog, 8);
    p.lx = lx;
    p.ly = ly;
    p.rx = rx;
    p.ry = ry;
}

}  // namespace android_platform

namespace input {

void Init() {}

Pad Poll(int port) {
    Pad out{};
    if (port < 0 || port >= 4) return out;
    {
        std::lock_guard<std::mutex> lk(g_input_lock);
        const Pad& gp = g_gamepads[port];
        if (gp.connected) {
            out = gp;
        }
        // Merge on-screen touch controls into Port 0
        if (port == 0 && g_touch_active) {
            out.connected = true;
            out.buttons |= g_touch_pad.buttons;
            for (int i = 0; i < 8; ++i) {
                out.analog[i] = std::max(out.analog[i], g_touch_pad.analog[i]);
            }
            if (std::abs(g_touch_pad.lx) > std::abs(out.lx)) out.lx = g_touch_pad.lx;
            if (std::abs(g_touch_pad.ly) > std::abs(out.ly)) out.ly = g_touch_pad.ly;
            if (std::abs(g_touch_pad.rx) > std::abs(out.rx)) out.rx = g_touch_pad.rx;
            if (std::abs(g_touch_pad.ry) > std::abs(out.ry)) out.ry = g_touch_pad.ry;
        }
        // Keep port 0 always connected on Android so the game never complains about missing controller
        if (port == 0) out.connected = true;
    }
    if (app::kGame.pad) app::kGame.pad(port, out);
    return out;
}

void Rumble(int port, uint16_t left, uint16_t right) {
    if (app::kGame.rumble) app::kGame.rumble(port, left, right);
}

}  // namespace input
