#include "app/app.h"
#include "config_menu.h"
#include "core/input.h"
#include "core/log.h"
#include "netplay.h"

#include <atomic>
#include <chrono>
#ifdef _WIN32
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#include <windows.h>
#endif

namespace {

std::atomic<bool> s_keys[256] = {};
std::atomic<bool> s_active = false;
thread_local bool s_raw_poll = false;

bool OnMessage(void* hwnd, uint32_t msg, uintptr_t wp, intptr_t lp, intptr_t* result) {
#ifdef _WIN32
    switch (msg) {
        case WM_KEYDOWN:
            if (wp == VK_F1 && !(lp & 0x40000000)) {
                cfgmenu::Toggle();
                for (auto& k : s_keys) k.store(false, std::memory_order_relaxed);
                return true;
            }
            if (cfgmenu::Open()) return true;
            if (wp < 256) {
                s_keys[wp].store(true, std::memory_order_relaxed);
                if (!s_active.load(std::memory_order_relaxed)) {
                    s_active.store(true, std::memory_order_relaxed);
                    LOGI("game: keyboard controller activated by key %u", (uint32_t)wp);
                }
            }
            break;
        case WM_KEYUP:
            if (wp < 256) s_keys[wp].store(false, std::memory_order_relaxed);
            break;
        case WM_KILLFOCUS:
            for (auto& k : s_keys) k.store(false, std::memory_order_relaxed);
            break;
    }
#else
    (void)hwnd; (void)msg; (void)wp; (void)lp; (void)result;
#endif
    return false;
}

void OnPad(int port, input::Pad& pad) {
    if (s_raw_poll) return;

    // Actualizar netplay SIEMPRE al inicio del sondeo de mando
    if (port == 0) {
        netplay::Update();
    }

    bool blocked = cfgmenu::Blocked();
    netplay::Role role = netplay::GetRole();

    // Event-driven keyboard polling
    auto is_down = [](int vk) -> bool {
        return vk >= 0 && vk < 256 && s_keys[vk].load(std::memory_order_relaxed);
    };

    static auto s_boot_time = std::chrono::steady_clock::now();
    static bool s_skipped_boot = false;
    auto elapsed_ms = std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - s_boot_time).count();
    const bool booting = !s_skipped_boot && elapsed_ms < 12000;

    // Helper para obtener el mando local físico (Mando SDL 0 + Teclado)
    auto get_local_pad = [&]() -> input::Pad {
        input::Pad p{};
        p.connected = true;

        if (blocked) {
            return p;  // Con ventana sin foco o menú F1 abierto, no inyectar teclado local
        }

        s_raw_poll = true;
        input::Pad p_raw = input::Poll(0);
        s_raw_poll = false;
        p = p_raw;
        p.connected = true;

        if (booting) {
#ifdef _WIN32
            bool start = (p.buttons & 0x0010) || is_down(VK_RETURN) || is_down(VK_SPACE);
#else
            bool start = (p.buttons & 0x0010) != 0;
#endif
            p.buttons = start ? 0x0010 : 0x0000;
            std::memset(p.analog, 0, sizeof(p.analog));
            p.lx = p.ly = p.rx = p.ry = 0;
            if (start) s_skipped_boot = true;
            return p;
        }

#ifdef _WIN32
        // D-Pad / Movement (Arrows and WASD)
        if (is_down(VK_UP) || is_down('W')) { p.buttons |= 0x0001; p.ly = 32767; }
        if (is_down(VK_DOWN) || is_down('S')) { p.buttons |= 0x0002; p.ly = -32767; }
        if (is_down(VK_LEFT) || is_down('A')) { p.buttons |= 0x0004; p.lx = -32767; }
        if (is_down(VK_RIGHT) || is_down('D')) { p.buttons |= 0x0008; p.lx = 32767; }

        // Start (Enter, Space) & Back (Escape, Backspace)
        if (is_down(VK_RETURN) || is_down(VK_SPACE)) p.buttons |= 0x0010;
        if (is_down(VK_ESCAPE) || is_down(VK_BACK)) p.buttons |= 0x0020;

        // Face Buttons: A, B, X, Y
        if (is_down('J') || is_down('Z')) p.analog[0] = 0xFF;
        if (is_down('K') || is_down('X')) p.analog[1] = 0xFF;
        if (is_down('U') || is_down('C')) p.analog[2] = 0xFF;
        if (is_down('I') || is_down('V')) p.analog[3] = 0xFF;

        // Shoulders: Black (RB) & White (LB)
        if (is_down('E') || is_down('2')) p.analog[4] = 0xFF;
        if (is_down('Q') || is_down('1')) p.analog[5] = 0xFF;

        // Triggers: LT & RT
        if (is_down(VK_SHIFT) || is_down(VK_LSHIFT)) p.analog[6] = 0xFF;
        if (is_down(VK_RSHIFT) || is_down(VK_CONTROL)) p.analog[7] = 0xFF;
#endif

        return p;
    };

    // --- MODO NETPLAY ACTIVO ---
    if (role != netplay::Role::None) {
        if (role == netplay::Role::Host) {
            // HOST: Puerto 0 es Local (P1), Puerto 1 es Remoto (P2)
            if (port == 0) {
                pad = get_local_pad();
                netplay::SendLocalPad(pad);
                return;
            } else if (port == 1) {
                input::Pad rem{};
                if (netplay::GetRemotePad(rem)) {
                    pad = rem;
                } else {
                    pad = {};
                }
                pad.connected = true;
                return;
            } else {
                pad = {};
                pad.connected = false;
                return;
            }
        } else if (role == netplay::Role::Client) {
            // CLIENTE: Puerto 0 es Remoto (P1 del Host), Puerto 1 es Local (P2)
            if (port == 0) {
                input::Pad rem{};
                if (netplay::GetRemotePad(rem)) {
                    pad = rem;
                } else {
                    pad = {};
                }
                pad.connected = true;
                return;
            } else if (port == 1) {
                pad = get_local_pad();
                netplay::SendLocalPad(pad);
                pad.connected = true;
                return;
            } else {
                pad = {};
                pad.connected = false;
                return;
            }
        }
    }

    // --- MODO NORMAL (Netplay desactivado) ---
    if (blocked) {
        pad.buttons = 0;
        std::memset(pad.analog, 0, sizeof(pad.analog));
        pad.lx = pad.ly = pad.rx = pad.ry = 0;
        return;
    }

    // Mando 2 (puerto 1): en PC forzamos conectado; en Android usamos el estado real del mando.
    if (port >= 1 && port <= 3) {
        s_raw_poll = true;
#ifdef __ANDROID__
        input::Pad p_raw = input::Poll(port);
        s_raw_poll = false;
        pad = p_raw;
#else
        input::Pad p_raw = input::Poll(port - 1);
        s_raw_poll = false;
        pad = p_raw;
        pad.connected = true;
#endif
        if (booting) {
            pad.buttons = (pad.buttons & 0x0010) ? 0x0010 : 0;
            std::memset(pad.analog, 0, sizeof(pad.analog));
            pad.lx = pad.ly = pad.rx = pad.ry = 0;
        }
        return;
    }
    if (port != 0) return;

#ifdef _WIN32
    // Puerto 0: teclado SIEMPRE conectado para que el juego inicie sin mando
    pad.connected = true;
    pad.buttons = 0;
    std::memset(pad.analog, 0, sizeof(pad.analog));
    pad.lx = pad.ly = pad.rx = pad.ry = 0;
    s_active.store(true, std::memory_order_relaxed);

    if (booting) {
        bool start = is_down(VK_RETURN) || is_down(VK_SPACE);
        pad.buttons = start ? 0x0010 : 0x0000;
        std::memset(pad.analog, 0, sizeof(pad.analog));
        pad.lx = pad.ly = pad.rx = pad.ry = 0;
        if (start) s_skipped_boot = true;
        return;
    }

    if (!s_active.load(std::memory_order_relaxed) && !is_down(VK_RETURN) && !is_down(VK_SPACE)) {
        return;
    }

    // D-Pad / Movement (Arrows and WASD)
    if (is_down(VK_UP) || is_down('W')) { pad.buttons |= 0x0001; pad.ly = 32767; }
    if (is_down(VK_DOWN) || is_down('S')) { pad.buttons |= 0x0002; pad.ly = -32767; }
    if (is_down(VK_LEFT) || is_down('A')) { pad.buttons |= 0x0004; pad.lx = -32767; }
    if (is_down(VK_RIGHT) || is_down('D')) { pad.buttons |= 0x0008; pad.lx = 32767; }

    // Start (Enter, Space) & Back (Escape, Backspace)
    if (is_down(VK_RETURN) || is_down(VK_SPACE)) pad.buttons |= 0x0010;
    if (is_down(VK_ESCAPE) || is_down(VK_BACK)) pad.buttons |= 0x0020;

    // Face Buttons: A, B, X, Y
    if (is_down('J') || is_down('Z')) pad.analog[0] = 0xFF;
    if (is_down('K') || is_down('X')) pad.analog[1] = 0xFF;
    if (is_down('U') || is_down('C')) pad.analog[2] = 0xFF;
    if (is_down('I') || is_down('V')) pad.analog[3] = 0xFF;

    // Shoulders: Black (RB) & White (LB)
    if (is_down('E') || is_down('2')) pad.analog[4] = 0xFF;
    if (is_down('Q') || is_down('1')) pad.analog[5] = 0xFF;

    // Triggers: LT & RT
    if (is_down(VK_SHIFT) || is_down(VK_LSHIFT)) pad.analog[6] = 0xFF;
    if (is_down(VK_RSHIFT) || is_down(VK_CONTROL)) pad.analog[7] = 0xFF;
#else
    if (booting) {
        bool start = (pad.buttons & 0x0010) != 0;
        pad.buttons = start ? 0x0010 : 0x0000;
        std::memset(pad.analog, 0, sizeof(pad.analog));
        pad.lx = pad.ly = pad.rx = pad.ry = 0;
        if (start) s_skipped_boot = true;
    }
#endif
}

uint16_t s_slot_rumble_left[4] = {};
uint16_t s_slot_rumble_right[4] = {};

void OnRumble(int port, uint16_t& left, uint16_t& right) {
    if (port < 0 || port > 3) return;
    static thread_local bool inner = false;
    if (inner) return;
    inner = true;
    if (port >= 1 && port <= 3) {
        s_slot_rumble_left[port - 1] = left;
        s_slot_rumble_right[port - 1] = right;
        input::Rumble(port - 1, left, right);
    }
    left = s_slot_rumble_left[port];
    right = s_slot_rumble_right[port];
    inner = false;
}

void OnUi(double fps) {
    netplay::Update();
    cfgmenu::Draw(fps);
}

void OnInit() {
    netplay::Init();
}

}  // namespace

const app::GameInfo app::kGame = {
    .title = L"Bloody Roar Extreme",
    .short_title = L"Bloody Roar",
    .name = L"BloodyRoarExtreme",
    .log = "bloody_roar",
    .settings = "settings.toml",
    .splash = L"splash",
    .missing = L"Put the game in the assets folder: its disc image (.iso), or default.xbe with its folders beside it.",
    .images = {{"default.xbe", "BloodyRoarExtreme"}},
    .options = {},
    .load = nullptr,
    .save = nullptr,
    .init = OnInit,
    .loaded = nullptr,
    .window = nullptr,
    .message = OnMessage,
    .ui = OnUi,
    .pad = OnPad,
    .rumble = OnRumble,
};
