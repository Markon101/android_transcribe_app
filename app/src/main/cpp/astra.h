#pragma once
#include <fstream>

static bool is_moss(const std::string &path) {
    static constexpr char key[] =
        "\x14\0\0\0\0\0\0\0general.architecture\x08\0\0\0\x17\0\0\0\0\0\0\0moss_transcribe_diarize";
    char header[24 + sizeof(key) - 1];
    return std::ifstream(path, std::ios::binary).read(header, sizeof header) &&
        !memcmp(header, "GGUF\x03\0\0\0", 8) && !memcmp(header + 24, key, sizeof(key)-1);
}

static jobjectArray moss_info(JNIEnv *env) {
    const char *fields[] = {"moss_transcribe_diarize", "", "MOSS Transcribe + Diarize", "", "30000", "ad", ""};
    auto out = env->NewObjectArray(7, env->FindClass("java/lang/String"), nullptr);
    for (int i=0; i<7 && out; ++i) env->SetObjectArrayElement(out, i, env->NewStringUTF(fields[i]));
    return out;
}

// Each plugin owns its ggml instance for the lifetime of the process.
struct Astra {
    void *session = nullptr;
    void (*close)(void *) = nullptr;
    const char *(*invoke)(void *, const float *, int, double, uint64_t *, bool) = nullptr;
    bool accelerated = false;
    std::string path;
    int threads = 0;

    ~Astra() { if (session) close(session); }

    bool load(bool htp) {
        if (session) close(session);
        session = nullptr;
        static void *cpu = dlopen("libastra_cpu.so", RTLD_NOW | RTLD_LOCAL);
        void *lib = cpu;
        if (htp) {
            static void *dsp = dlopen("libastra_htp.so", RTLD_NOW | RTLD_LOCAL);
            lib = dsp;
        }
        if (!lib) return false;
        auto open = reinterpret_cast<void *(*)(const char *, int)>(dlsym(lib, "astra_open"));
        close = reinterpret_cast<decltype(close)>(dlsym(lib, "astra_close"));
        invoke = reinterpret_cast<decltype(invoke)>(dlsym(lib, "astra_run_v3"));
        accelerated = htp;
        if (open && close && invoke) session = open(path.c_str(), threads);
        return session != nullptr;
    }

    uint64_t counts[3]{};
    const char *run(const float *pcm, int count, double offset, bool retry) {
        memset(counts, 0, sizeof counts);
        auto text = session ? invoke(session, pcm, count, offset, counts, retry) : nullptr;
        if (!text && accelerated) {
            LOG(ANDROID_LOG_WARN, "MOSS retrying on CPU");
            if (load(false)) text = invoke(session, pcm, count, offset, counts, false);
        }
        // Empty parsed output after actual graph work remains retryable by the
        // caller. It does not indicate a hardware fault or justify a CPU reload.
        return text && !*text && counts[0] ? nullptr : text;
    }
};
