#include "app/app.h"
#include "android_platform.h"
#include "core/input.h"
#include "core/log.h"
#include "gpu/backend.h"
#include "gpu/enhancements.h"
#include "image_symbols.h"
#include "kernel/kernel.h"

#include <android/asset_manager.h>
#include <android/asset_manager_jni.h>
#include <android/log.h>
#include <android/native_window.h>
#include <android/native_window_jni.h>
#include <dlfcn.h>
#include <jni.h>
#include <unwind.h>

#include <imgui.h>

#include <atomic>
#include <chrono>
#include <condition_variable>
#include <csignal>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

namespace android_platform {

namespace {
std::mutex g_plat_mtx;
std::condition_variable g_win_cv;
AAssetManager* g_asset_mgr = nullptr;
std::string g_files_dir;
std::string g_external_dir;
std::string g_game_path;
ANativeWindow* g_window = nullptr;
std::atomic<uint32_t> g_width{1280};
std::atomic<uint32_t> g_height{720};
std::atomic<uint64_t> g_surface_gen{0};
std::atomic<bool> g_paused{false};
std::atomic<bool> g_booted{false};
std::atomic<int> g_render_percent{100};
std::atomic<int> g_aspect_mode{1};  // 0 = Fill, 1 = 16:9, 2 = 4:3
std::atomic<float> g_audio_volume{1.0f};
std::atomic<float> g_current_fps{60.0f};
std::atomic<int> g_fps_overlay_pos{0};
std::atomic<int> g_touch_opacity_pct{80};
std::atomic<int> g_touch_scale_pct{100};
std::atomic<uint32_t> g_overlay_epoch{0};
}  // namespace

int RenderPercent() { return g_render_percent.load(std::memory_order_relaxed); }
void SetRenderPercent(int pct) { g_render_percent.store(std::clamp(pct, 20, 200), std::memory_order_relaxed); }
int AspectMode() { return g_aspect_mode.load(std::memory_order_relaxed); }
void SetAspectMode(int mode) { g_aspect_mode.store(std::clamp(mode, 0, 2), std::memory_order_relaxed); }
float AudioVolume() { return g_audio_volume.load(std::memory_order_relaxed); }
void SetAudioVolume(float vol) { g_audio_volume.store(std::clamp(vol, 0.0f, 1.0f), std::memory_order_relaxed); }
float CurrentFps() { return g_current_fps.load(std::memory_order_relaxed); }
void SetCurrentFps(float fps) { g_current_fps.store(fps, std::memory_order_relaxed); }
int FpsOverlayPos() { return g_fps_overlay_pos.load(std::memory_order_relaxed); }
void SetFpsOverlayPos(int pos) {
    g_fps_overlay_pos.store(std::clamp(pos, 0, 4), std::memory_order_relaxed);
    g_overlay_epoch.fetch_add(1, std::memory_order_release);
}
int TouchOpacityPct() { return g_touch_opacity_pct.load(std::memory_order_relaxed); }
void SetTouchOpacityPct(int pct) {
    g_touch_opacity_pct.store(std::clamp(pct, 15, 100), std::memory_order_relaxed);
    g_overlay_epoch.fetch_add(1, std::memory_order_release);
}
int TouchScalePct() { return g_touch_scale_pct.load(std::memory_order_relaxed); }
void SetTouchScalePct(int pct) {
    g_touch_scale_pct.store(std::clamp(pct, 60, 150), std::memory_order_relaxed);
    g_overlay_epoch.fetch_add(1, std::memory_order_release);
}
uint32_t OverlayEpoch() { return g_overlay_epoch.load(std::memory_order_acquire); }

void SetPathsAndAssets(AAssetManager* mgr, const std::string& files_dir, const std::string& external_dir, const std::string& game_path) {
    std::lock_guard<std::mutex> lk(g_plat_mtx);
    g_asset_mgr = mgr;
    g_files_dir = files_dir;
    g_external_dir = external_dir;
    g_game_path = game_path;
}

AAssetManager* AssetManager() { return g_asset_mgr; }
const std::string& FilesDir() { return g_files_dir; }
const std::string& ExternalDir() { return g_external_dir; }
const std::string& GamePath() { return g_game_path; }

bool AssetExists(const std::string& rel_path) {
    if (!g_asset_mgr) return false;
    AAsset* a = AAssetManager_open(g_asset_mgr, rel_path.c_str(), AASSET_MODE_UNKNOWN);
    if (!a) return false;
    AAsset_close(a);
    return true;
}

bool ReadAsset(const std::string& rel_path, std::vector<uint8_t>& out) {
    if (!g_asset_mgr) return false;
    AAsset* a = AAssetManager_open(g_asset_mgr, rel_path.c_str(), AASSET_MODE_BUFFER);
    if (!a) return false;
    off_t len = AAsset_getLength(a);
    if (len <= 0) {
        AAsset_close(a);
        out.clear();
        return len == 0;
    }
    out.resize(static_cast<size_t>(len));
    int64_t read_total = 0;
    while (read_total < len) {
        int r = AAsset_read(a, out.data() + read_total, static_cast<size_t>(len - read_total));
        if (r <= 0) break;
        read_total += r;
    }
    AAsset_close(a);
    return read_total == len;
}

ANativeWindow* NativeWindow() {
    std::lock_guard<std::mutex> lk(g_plat_mtx);
    return g_window;
}

uint32_t SurfaceWidth() { return g_width.load(std::memory_order_relaxed); }
uint32_t SurfaceHeight() { return g_height.load(std::memory_order_relaxed); }
uint64_t SurfaceGeneration() { return g_surface_gen.load(std::memory_order_acquire); }
bool IsPaused() { return g_paused.load(std::memory_order_acquire); }

void WaitUntilResumed() {
    std::unique_lock<std::mutex> lk(g_plat_mtx);
    g_win_cv.wait(lk, [] {
        return g_window != nullptr && !g_paused.load(std::memory_order_acquire);
    });
}

}  // namespace android_platform

namespace app {

std::filesystem::path ExeDir() {
    const auto& d = android_platform::FilesDir();
    return d.empty() ? std::filesystem::path(".") : std::filesystem::path(d);
}

int Instance() { return 0; }

void* Window() { return android_platform::NativeWindow(); }

bool OpenSplash() { return false; }
void SplashFirstFrame() {}
void CloseSplash() {}
void OpenGameWindow(bool) {}
bool StartHandover() { return false; }
bool HandingOver() { return false; }
void FinishHandover() {}

void ApplyDisplay() {}

std::recursive_mutex& UiLock() {
    static std::recursive_mutex m;
    return m;
}

void LogSystem() {
    LOGR("Platform: Android arm64-v8a (%ux%u)", android_platform::SurfaceWidth(), android_platform::SurfaceHeight());
    LogSettings();
}

void Pace() {
    using clock = std::chrono::steady_clock;
    static clock::time_point next = clock::now();
    uint32_t cap = Get().fps_cap;
    auto now = clock::now();
    if (!cap) {
        next = now;
        return;
    }
    auto period = std::chrono::nanoseconds(1000000000ull / cap);
    next += period;
    if (next < now) next = now;
    auto diff = next - now;
    if (diff > std::chrono::milliseconds(2)) {
        std::this_thread::sleep_for(diff - std::chrono::milliseconds(1));
    }
    while (clock::now() < next) std::this_thread::yield();
}

}  // namespace app

struct BacktraceState {
    int count = 0;
};

static _Unwind_Reason_Code TraceCallback(struct _Unwind_Context* ctx, void* arg) {
    auto* st = static_cast<BacktraceState*>(arg);
    uintptr_t pc = _Unwind_GetIP(ctx);
    if (pc) {
        Dl_info info{};
        if (dladdr(reinterpret_cast<void*>(pc), &info) && info.dli_fname) {
            uintptr_t off = pc - reinterpret_cast<uintptr_t>(info.dli_fbase);
            LOGE("  #%02d pc 0x%08llX %s (%s)", st->count, (unsigned long long)off,
                 info.dli_fname, info.dli_sname ? info.dli_sname : "?");
        } else {
            LOGE("  #%02d pc 0x%016llX", st->count, (unsigned long long)pc);
        }
        st->count++;
    }
    return st->count >= 24 ? _URC_END_OF_STACK : _URC_NO_REASON;
}

static void CrashSignalHandler(int sig, siginfo_t* info, void*) {
    uint64_t addr = info ? uint64_t(reinterpret_cast<uintptr_t>(info->si_addr)) : 0;
    if (kernel::Thread* t = kernel::Current(); t && t->ctx) {
        uint64_t base = uint64_t(reinterpret_cast<uintptr_t>(kernel::g_base));
        LOGE("CRASH signal %d at addr=0x%llX (guest=0x%08llX) on thread %X", sig,
             (unsigned long long)addr, (unsigned long long)(addr - base), t->id);
        kernel::LogGuestStack(*t->ctx, 128);
    } else {
        LOGE("CRASH signal %d at addr=0x%llX on non-guest thread", sig, (unsigned long long)addr);
    }
    BacktraceState bt;
    _Unwind_Backtrace(TraceCallback, &bt);
    logx::Flush();
    std::signal(sig, SIG_DFL);
    std::raise(sig);
}

static void InstallCrashHandlers() {
    struct sigaction sa{};
    sa.sa_sigaction = CrashSignalHandler;
    sa.sa_flags = SA_SIGINFO | SA_RESETHAND;
    sigemptyset(&sa.sa_mask);
    sigaction(SIGSEGV, &sa, nullptr);
    sigaction(SIGABRT, &sa, nullptr);
    sigaction(SIGBUS, &sa, nullptr);
    sigaction(SIGFPE, &sa, nullptr);
    sigaction(SIGILL, &sa, nullptr);
}

static void StartGameBootThread() {
    if (android_platform::g_booted.exchange(true)) return;
    std::thread([] {
        InstallCrashHandlers();
        // Wait until SurfaceView provides a valid ANativeWindow
        {
            std::unique_lock<std::mutex> lk(android_platform::g_plat_mtx);
            android_platform::g_win_cv.wait(lk, [] { return android_platform::g_window != nullptr; });
        }

        std::string log = app::kGame.log ? app::kGame.log : "bloodyroar";
        std::filesystem::path log_dir = app::ExeDir() / "logs";
        if (!android_platform::GamePath().empty()) {
            std::error_code ec;
            std::filesystem::path gp(android_platform::GamePath());
            std::filesystem::path candidate = std::filesystem::is_directory(gp, ec) ? gp : gp.parent_path();
            if (!candidate.empty() && std::filesystem::is_directory(candidate, ec)) {
                log_dir = candidate;
            }
        }
        logx::Init(log_dir.string(), log, false);

        app::Load();
        // Force Vulkan on Android
        app::Get().renderer = "vulkan";
        if (app::kGame.init) app::kGame.init();
        app::LogSystem();

        app::GameFiles game;
        if (!app::FindGame(game)) {
            LOGR("Android: FindGame failed! Ensure assets/default.xbe is present.");
            return;
        }

        IMGUI_CHECKVERSION();
        ImGui::CreateContext();
        ImGuiIO& io = ImGui::GetIO();
        io.IniFilename = nullptr;
        io.DisplaySize = ImVec2(float(android_platform::SurfaceWidth()), float(android_platform::SurfaceHeight()));

        input::Init();
        if (app::kGame.window) app::kGame.window(app::Window());

        std::string hdd_dir = (app::ExeDir() / "hdd").string();
        std::filesystem::create_directories(hdd_dir);
        if (!kernel::Boot(std::move(game.xbe), IMAGE_XBE, game.dir.string(), hdd_dir)) {
            LOGR("Android: kernel::Boot failed!");
            return;
        }
        LOGR("Android: kernel::Boot finished.");
    }).detach();
}

extern "C" {

JNIEXPORT void JNICALL Java_com_bloodyroar_recomp_NativeBridge_nativeInit(
    JNIEnv* env, jclass, jobject asset_mgr, jstring files_dir, jstring external_dir, jstring game_path) {
    const char* f_str = env->GetStringUTFChars(files_dir, nullptr);
    const char* e_str = external_dir ? env->GetStringUTFChars(external_dir, nullptr) : "";
    const char* g_str = game_path ? env->GetStringUTFChars(game_path, nullptr) : "";
    AAssetManager* mgr = AAssetManager_fromJava(env, asset_mgr);
    android_platform::SetPathsAndAssets(mgr, f_str ? f_str : "", e_str ? e_str : "", g_str ? g_str : "");
    if (f_str) env->ReleaseStringUTFChars(files_dir, f_str);
    if (external_dir && e_str) env->ReleaseStringUTFChars(external_dir, e_str);
    if (game_path && g_str) env->ReleaseStringUTFChars(game_path, g_str);
}

JNIEXPORT void JNICALL Java_com_bloodyroar_recomp_NativeBridge_nativeOnSurfaceCreated(
    JNIEnv* env, jclass, jobject surface) {
    ANativeWindow* win = ANativeWindow_fromSurface(env, surface);
    {
        std::lock_guard<std::mutex> lk(android_platform::g_plat_mtx);
        if (android_platform::g_window) {
            ANativeWindow_release(android_platform::g_window);
        }
        android_platform::g_window = win;
        if (win) {
            android_platform::g_width.store(uint32_t(ANativeWindow_getWidth(win)), std::memory_order_relaxed);
            android_platform::g_height.store(uint32_t(ANativeWindow_getHeight(win)), std::memory_order_relaxed);
            android_platform::g_surface_gen.fetch_add(1, std::memory_order_release);
        }
    }
    android_platform::g_win_cv.notify_all();
    StartGameBootThread();
}

JNIEXPORT void JNICALL Java_com_bloodyroar_recomp_NativeBridge_nativeOnPause(JNIEnv*, jclass) {
    android_platform::g_paused.store(true, std::memory_order_release);
    android_platform::g_win_cv.notify_all();
}

JNIEXPORT void JNICALL Java_com_bloodyroar_recomp_NativeBridge_nativeOnResume(JNIEnv*, jclass) {
    android_platform::g_paused.store(false, std::memory_order_release);
    android_platform::g_win_cv.notify_all();
}

JNIEXPORT void JNICALL Java_com_bloodyroar_recomp_NativeBridge_nativeSyncOverlayFromUi(
    JNIEnv*, jclass, jint fps_pos, jint opacity_pct, jint scale_pct) {
    android_platform::g_fps_overlay_pos.store(std::clamp<int>(fps_pos, 0, 4), std::memory_order_relaxed);
    android_platform::g_touch_opacity_pct.store(std::clamp<int>(opacity_pct, 15, 100), std::memory_order_relaxed);
    android_platform::g_touch_scale_pct.store(std::clamp<int>(scale_pct, 60, 150), std::memory_order_relaxed);
}

JNIEXPORT jintArray JNICALL Java_com_bloodyroar_recomp_NativeBridge_nativePollOverlayUpdates(JNIEnv* env, jclass) {
    jint vals[4] = {
        static_cast<jint>(android_platform::g_overlay_epoch.load(std::memory_order_acquire)),
        static_cast<jint>(android_platform::g_fps_overlay_pos.load(std::memory_order_relaxed)),
        static_cast<jint>(android_platform::g_touch_opacity_pct.load(std::memory_order_relaxed)),
        static_cast<jint>(android_platform::g_touch_scale_pct.load(std::memory_order_relaxed))
    };
    jintArray arr = env->NewIntArray(4);
    if (arr) env->SetIntArrayRegion(arr, 0, 4, vals);
    return arr;
}

JNIEXPORT void JNICALL Java_com_bloodyroar_recomp_NativeBridge_nativeOnSurfaceChanged(
    JNIEnv*, jclass, jint width, jint height) {
    if (width > 0 && height > 0) {
        android_platform::g_width.store(uint32_t(width), std::memory_order_relaxed);
        android_platform::g_height.store(uint32_t(height), std::memory_order_relaxed);
    }
}

JNIEXPORT void JNICALL Java_com_bloodyroar_recomp_NativeBridge_nativeOnSurfaceDestroyed(JNIEnv*, jclass) {
    std::lock_guard<std::mutex> lk(android_platform::g_plat_mtx);
    if (android_platform::g_window) {
        ANativeWindow_release(android_platform::g_window);
        android_platform::g_window = nullptr;
    }
}

JNIEXPORT void JNICALL Java_com_bloodyroar_recomp_NativeBridge_nativeSetTouchPad(
    JNIEnv* env, jclass, jint buttons, jbyteArray analog_arr, jint lx, jint ly, jint rx, jint ry) {
    uint8_t analog[8]{};
    if (analog_arr) {
        jsize len = env->GetArrayLength(analog_arr);
        if (len >= 8) {
            env->GetByteArrayRegion(analog_arr, 0, 8, reinterpret_cast<jbyte*>(analog));
        }
    }
    android_platform::SetTouchPadState(static_cast<uint16_t>(buttons), analog,
                                       static_cast<int16_t>(lx), static_cast<int16_t>(ly),
                                       static_cast<int16_t>(rx), static_cast<int16_t>(ry));
}

JNIEXPORT void JNICALL Java_com_bloodyroar_recomp_NativeBridge_nativeSetGamepad(
    JNIEnv* env, jclass, jint port, jboolean connected, jint buttons, jbyteArray analog_arr, jint lx, jint ly, jint rx, jint ry) {
    uint8_t analog[8]{};
    if (analog_arr) {
        jsize len = env->GetArrayLength(analog_arr);
        if (len >= 8) {
            env->GetByteArrayRegion(analog_arr, 0, 8, reinterpret_cast<jbyte*>(analog));
        }
    }
    android_platform::SetGamepadState(port, connected == JNI_TRUE, static_cast<uint16_t>(buttons), analog,
                                      static_cast<int16_t>(lx), static_cast<int16_t>(ly),
                                      static_cast<int16_t>(rx), static_cast<int16_t>(ry));
}

JNIEXPORT void JNICALL Java_com_bloodyroar_recomp_NativeBridge_nativeOnImGuiTouch(
    JNIEnv*, jclass, jfloat x, jfloat y, jboolean down) {
    std::lock_guard<std::recursive_mutex> lk(app::UiLock());
    if (!ImGui::GetCurrentContext()) return;
    ImGuiIO& io = ImGui::GetIO();
    io.AddMousePosEvent(x, y);
    io.AddMouseButtonEvent(0, down == JNI_TRUE);
}

JNIEXPORT void JNICALL Java_com_bloodyroar_recomp_NativeBridge_nativeApplySettings(
    JNIEnv*, jclass, jint render_percent, jint aspect_mode, jint aa_mode, jint aniso, jint volume_pct, jint language) {
    android_platform::SetRenderPercent(render_percent);
    android_platform::SetAspectMode(aspect_mode);
    android_platform::SetAudioVolume(float(volume_pct) / 100.0f);
    app::Get().aniso = uint32_t(aniso);
    app::Get().language = uint32_t(language);
    app::Get().menu_language = (language == 5) ? "es" : "en";
    enhancements::Get().anti_aliasing = (aa_mode != 0);
    app::Save();
    enhancements::Save();
}

JNIEXPORT jfloat JNICALL Java_com_bloodyroar_recomp_NativeBridge_nativeGetFps(JNIEnv*, jclass) {
    return android_platform::CurrentFps();
}

}  // extern "C"
