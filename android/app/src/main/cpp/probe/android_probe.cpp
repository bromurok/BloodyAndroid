#include "kernel/crypto.h"
#include "kernel/disc.h"

#include <jni.h>
#include <algorithm>
#include <cctype>
#include <filesystem>
#include <fstream>
#include <string>
#include <vector>

namespace fs = std::filesystem;

namespace {

std::string Sha1Hex(const std::vector<uint8_t>& data) {
    alignas(8) uint8_t ctx[128];
    uint8_t digest[20];
    crypto::ShaInit(ctx);
    crypto::ShaUpdate(ctx, data.data(), data.size());
    crypto::ShaFinal(ctx, digest);
    std::string hex;
    hex.reserve(40);
    for (uint8_t b : digest) {
        hex += "0123456789abcdef"[b >> 4];
        hex += "0123456789abcdef"[b & 15];
    }
    return hex;
}

bool ReadFile(const fs::path& p, std::vector<uint8_t>& out) {
    std::ifstream f(p, std::ios::binary);
    if (!f) return false;
    out.assign(std::istreambuf_iterator<char>(f), {});
    return !out.empty();
}

}  // namespace

extern "C" JNIEXPORT jstring JNICALL Java_com_bloodyroar_recomp_RegionProbe_nativeDetectRegion(
    JNIEnv* env, jclass, jstring game_path) {
    const char* raw = game_path ? env->GetStringUTFChars(game_path, nullptr) : nullptr;
    std::string path_str = raw ? raw : "";
    if (raw) env->ReleaseStringUTFChars(game_path, raw);

    std::string sha;
    std::error_code ec;
    fs::path p(path_str);
    std::vector<uint8_t> xbe;

    if (!path_str.empty()) {
        if (fs::is_regular_file(p, ec)) {
            kernel::Disc disc;
            std::string err;
            if (disc.Open(p, err)) {
                if (disc.Load("default.xbe", xbe) || disc.Load("default_eur.xbe", xbe) || disc.Load("default_jpn.xbe", xbe)) {
                    sha = Sha1Hex(xbe);
                }
            }
        } else if (fs::is_directory(p, ec)) {
            if (ReadFile(p / "default.xbe", xbe) || ReadFile(p / "default_eur.xbe", xbe) || ReadFile(p / "default_jpn.xbe", xbe)) {
                sha = Sha1Hex(xbe);
            }
        }
    }

    const char* region = "usa";
    if (!sha.empty()) {
        if (sha == SHA1_EUR) region = "eur";
        else if (sha == SHA1_JPN) region = "jpn";
        else if (sha == SHA1_USA) region = "usa";
    }
    return env->NewStringUTF(region);
}
