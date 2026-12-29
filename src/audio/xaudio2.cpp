// mixer output through XAudio2 (Windows) or AAudio (Android)
#ifdef __ANDROID__
#include <aaudio/AAudio.h>
#include <algorithm>
#include <atomic>
#include <cstring>
#include <thread>
#include <vector>

#include "audio/audio.h"
#include "core/log.h"
#include "android_platform.h"

namespace audio {

namespace {
struct AAudioState {
    std::function<void(float*, uint32_t)> render;
    std::vector<float> scratch;
    uint32_t device_rate = kRate;
};

aaudio_data_callback_result_t AudioCallback(AAudioStream* stream, void* user_data, void* audio_data, int32_t num_frames) {
    auto* st = static_cast<AAudioState*>(user_data);
    float* out = static_cast<float*>(audio_data);
    if (!st || !st->render || num_frames <= 0 || android_platform::IsPaused()) {
        if (out && num_frames > 0) {
            std::memset(out, 0, size_t(num_frames) * 2 * sizeof(float));
        }
        return AAUDIO_CALLBACK_RESULT_CONTINUE;
    }
    if (st->device_rate == kRate) {
        st->render(out, uint32_t(num_frames));
    } else {
        // Simple linear resampling if the device's native rate differs from kRate (48000 Hz)
        uint32_t src_frames = std::max<uint32_t>(1, uint32_t((uint64_t(num_frames) * kRate + st->device_rate - 1) / st->device_rate));
        if (st->scratch.size() < size_t(src_frames + 2) * 2) {
            st->scratch.resize(size_t(src_frames + 2) * 2);
        }
        st->render(st->scratch.data(), src_frames);
        double step = double(src_frames - 1) / double(std::max(1, num_frames - 1));
        for (int32_t i = 0; i < num_frames; ++i) {
            double pos = i * step;
            uint32_t idx = uint32_t(pos);
            float frac = float(pos - idx);
            uint32_t idx2 = std::min(idx + 1, src_frames - 1);
            out[i * 2 + 0] = st->scratch[idx * 2 + 0] * (1.0f - frac) + st->scratch[idx2 * 2 + 0] * frac;
            out[i * 2 + 1] = st->scratch[idx * 2 + 1] * (1.0f - frac) + st->scratch[idx2 * 2 + 1] * frac;
        }
    }
    float vol = android_platform::AudioVolume();
    if (vol < 0.999f) {
        for (int32_t i = 0; i < num_frames * 2; ++i) {
            out[i] *= vol;
        }
    }
    return AAUDIO_CALLBACK_RESULT_CONTINUE;
}
}  // namespace

void StartOutput(std::function<void(float*, uint32_t)> render) {
    auto* st = new AAudioState();
    st->render = std::move(render);

    AAudioStreamBuilder* builder = nullptr;
    if (AAudio_createStreamBuilder(&builder) != AAUDIO_OK || !builder) {
        LOGE("audio: AAudio_createStreamBuilder failed");
        delete st;
        return;
    }
    AAudioStreamBuilder_setDirection(builder, AAUDIO_DIRECTION_OUTPUT);
    AAudioStreamBuilder_setSharingMode(builder, AAUDIO_SHARING_MODE_SHARED);
    AAudioStreamBuilder_setPerformanceMode(builder, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
    AAudioStreamBuilder_setFormat(builder, AAUDIO_FORMAT_PCM_FLOAT);
    AAudioStreamBuilder_setChannelCount(builder, 2);
    AAudioStreamBuilder_setSampleRate(builder, kRate);
    AAudioStreamBuilder_setDataCallback(builder, AudioCallback, st);

    AAudioStream* stream = nullptr;
    aaudio_result_t res = AAudioStreamBuilder_openStream(builder, &stream);
    AAudioStreamBuilder_delete(builder);
    if (res != AAUDIO_OK || !stream) {
        LOGE("audio: AAudioStreamBuilder_openStream failed (%d)", int(res));
        delete st;
        return;
    }
    st->device_rate = uint32_t(AAudioStream_getSampleRate(stream));
    res = AAudioStream_requestStart(stream);
    if (res != AAUDIO_OK) {
        LOGE("audio: AAudioStream_requestStart failed (%d)", int(res));
        AAudioStream_close(stream);
        delete st;
        return;
    }
    LOGR("audio: AAudio started (rate=%u Hz)", st->device_rate);
}

}  // namespace audio
#else
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#ifndef NOMINMAX
#define NOMINMAX
#endif
#include <windows.h>
#include <xaudio2.h>

#include <thread>
#include <vector>

#include "audio/audio.h"
#include "core/log.h"
#include "android_platform.h"
#include <mmsystem.h>

namespace audio {

struct VoiceCallback : public IXAudio2VoiceCallback {
    HANDLE buffer_event{nullptr};
    VoiceCallback() { buffer_event = CreateEventW(nullptr, FALSE, FALSE, nullptr); }
    ~VoiceCallback() { if (buffer_event) CloseHandle(buffer_event); }
    void STDMETHODCALLTYPE OnStreamEnd() override {}
    void STDMETHODCALLTYPE OnVoiceProcessingPassEnd() override {}
    void STDMETHODCALLTYPE OnVoiceProcessingPassStart(UINT32) override {}
    void STDMETHODCALLTYPE OnBufferEnd(void*) override { if (buffer_event) SetEvent(buffer_event); }
    void STDMETHODCALLTYPE OnBufferStart(void*) override {}
    void STDMETHODCALLTYPE OnLoopEnd(void*) override {}
    void STDMETHODCALLTYPE OnVoiceError(void*, HRESULT) override {}
};

void StartOutput(std::function<void(float*, uint32_t)> render) {
    std::thread([render] {
        SetThreadPriority(GetCurrentThread(), THREAD_PRIORITY_TIME_CRITICAL);
        timeBeginPeriod(1);
        CoInitializeEx(nullptr, COINIT_MULTITHREADED);
        IXAudio2* xa = nullptr;
        IXAudio2MasteringVoice* master = nullptr;
        IXAudio2SourceVoice* voice = nullptr;
        VoiceCallback callback;
        WAVEFORMATEX wf{};
        wf.wFormatTag = WAVE_FORMAT_IEEE_FLOAT;
        wf.nChannels = 2;
        wf.nSamplesPerSec = kRate;
        wf.wBitsPerSample = 32;
        wf.nBlockAlign = 8;
        wf.nAvgBytesPerSec = kRate * 8;
        if (FAILED(XAudio2Create(&xa, 0, XAUDIO2_DEFAULT_PROCESSOR)) || FAILED(xa->CreateMasteringVoice(&master)) ||
            FAILED(xa->CreateSourceVoice(&voice, &wf, 0, 2.0f, &callback))) {
            LOGE("audio: XAudio2 unavailable, no sound");
            timeEndPeriod(1);
            return;
        }
        voice->Start();
        constexpr uint32_t kFrames = (kRate * 20) / 1000, kSlots = 12;
        std::vector<float> bufs(kSlots * kFrames * 2);
        for (uint32_t n = 0;;) {
            XAUDIO2_VOICE_STATE st;
            voice->GetState(&st, XAUDIO2_VOICE_NOSAMPLESPLAYED);
            if (st.BuffersQueued >= 6) {
                WaitForSingleObject(callback.buffer_event, 25);
                continue;
            }
            float* b = &bufs[(n % kSlots) * kFrames * 2];
            render(b, kFrames);
            XAUDIO2_BUFFER xb{};
            xb.AudioBytes = kFrames * 8;
            xb.pAudioData = reinterpret_cast<const BYTE*>(b);
            voice->SubmitSourceBuffer(&xb);
            n++;  // only a submitted buffer takes a slot, XAudio2 still reads the queued ones
        }
        timeEndPeriod(1);
    }).detach();
}

}  // namespace audio
#endif
