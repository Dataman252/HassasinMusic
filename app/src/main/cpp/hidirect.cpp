// Direct HD: Android's own (private) C++ AudioTrack with AUDIO_OUTPUT_FLAG_DIRECT, so 32-bit PCM at the song's
// rate goes to the phone's direct output (no mixer). The public Java API cannot ask for that flag; this is the
// route Poweramp's Hi-Res output and UAPP's direct driver take.
//
// Safety:
//  - Nothing is loaded: libaudioclient and libutils are already in every app process; their exported symbols are
//    read from memory (dl_iterate_phdr + the dynamic symbol table).
//  - Only an exact, known AudioTrack::set() signature is used (the C++ mangled name spells out every parameter
//    type). Any other Android version: not available, the app keeps its normal outputs.
//  - The object lives under a strong reference (RefBase), like sp<AudioTrack>, and is released the same way.
//  - The app first runs all of this once in a separate process (DirectHdProbeService): a crash there cannot take
//    the player down, and turns the feature off for that phone build.
#include <jni.h>
#include <link.h>
#include <elf.h>
#include <string.h>
#include <stdlib.h>
#include <stdint.h>
#include <unistd.h>
#include <sys/uio.h>
#include <android/log.h>
#include <string>
#include <vector>

#define TAG "DirectHD"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, TAG, __VA_ARGS__)

namespace {

struct Lib {
    uintptr_t base = 0, lo = 0, hi = 0;
    const ElfW(Sym)* symtab = nullptr;
    const char* strtab = nullptr;
    uint32_t nsyms = 0;
};

struct FindCtx { const char* name; Lib* lib; bool found; };

uint32_t gnuHashCount(const uint32_t* gh) {
    uint32_t nbuckets = gh[0], symoffset = gh[1], bloomSize = gh[2];
    const ElfW(Addr)* bloom = reinterpret_cast<const ElfW(Addr)*>(gh + 4);
    const uint32_t* buckets = reinterpret_cast<const uint32_t*>(bloom + bloomSize);
    const uint32_t* chains = buckets + nbuckets;
    uint32_t last = 0;
    for (uint32_t i = 0; i < nbuckets; i++) if (buckets[i] > last) last = buckets[i];
    if (last < symoffset) return symoffset;
    while ((chains[last - symoffset] & 1) == 0) last++;
    return last + 1;
}

int phdrCallback(struct dl_phdr_info* info, size_t, void* data) {
    auto* c = static_cast<FindCtx*>(data);
    if (!info->dlpi_name) return 0;
    const char* slash = strrchr(info->dlpi_name, '/');
    const char* file = slash ? slash + 1 : info->dlpi_name;
    if (strcmp(file, c->name) != 0) return 0;
    Lib* l = c->lib;
    l->base = info->dlpi_addr;
    uintptr_t lo = UINTPTR_MAX, hi = 0;
    const ElfW(Dyn)* dyn = nullptr;
    for (int i = 0; i < info->dlpi_phnum; i++) {
        const ElfW(Phdr)& p = info->dlpi_phdr[i];
        if (p.p_type == PT_LOAD) {
            uintptr_t a = l->base + p.p_vaddr;
            if (a < lo) lo = a;
            if (a + p.p_memsz > hi) hi = a + p.p_memsz;
        } else if (p.p_type == PT_DYNAMIC) {
            dyn = reinterpret_cast<const ElfW(Dyn)*>(l->base + p.p_vaddr);
        }
    }
    l->lo = lo; l->hi = hi;
    if (!dyn) return 1;
    const uint32_t* gnu = nullptr;
    const uint32_t* sysv = nullptr;
    auto at = [&](ElfW(Addr) a) -> uintptr_t { return a < l->base ? l->base + a : a; };
    for (const ElfW(Dyn)* d = dyn; d->d_tag != DT_NULL; d++) {
        switch (d->d_tag) {
            case DT_SYMTAB: l->symtab = reinterpret_cast<const ElfW(Sym)*>(at(d->d_un.d_ptr)); break;
            case DT_STRTAB: l->strtab = reinterpret_cast<const char*>(at(d->d_un.d_ptr)); break;
            case DT_GNU_HASH: gnu = reinterpret_cast<const uint32_t*>(at(d->d_un.d_ptr)); break;
            case DT_HASH: sysv = reinterpret_cast<const uint32_t*>(at(d->d_un.d_ptr)); break;
            default: break;
        }
    }
    if (gnu) l->nsyms = gnuHashCount(gnu); else if (sysv) l->nsyms = sysv[1];
    c->found = l->symtab && l->strtab && l->nsyms > 0;
    return 1;
}

bool findLib(const char* name, Lib& out) {
    FindCtx c{name, &out, false};
    dl_iterate_phdr(phdrCallback, &c);
    return c.found;
}

void* sym(const Lib& l, const char* name) {
    for (uint32_t i = 0; i < l.nsyms; i++) {
        const ElfW(Sym)& s = l.symtab[i];
        if (s.st_shndx == SHN_UNDEF || s.st_value == 0) continue;
        if (strcmp(l.strtab + s.st_name, name) == 0) return reinterpret_cast<void*>(l.base + s.st_value);
    }
    return nullptr;
}

// ---- The private interface (Android 12: C callback; 13+: callback object; Android 17 adds the log session id).
// android::AudioTrack::set(audio_stream_type_t, unsigned int, audio_format_t, audio_channel_mask_t, size_t,
//   audio_output_flags_t, wp<IAudioTrackCallback> const&, int, sp<IMemory> const&, bool, audio_session_t,
//   transfer_type, audio_offload_info_t const*, AttributionSourceState const&, audio_attributes_t const*, bool,
//   float, audio_port_handle_t[, std::string const& logSessionId])
const char* SET_17 = "_ZN7android10AudioTrack3setE19audio_stream_type_tj14audio_format_t20audio_channel_mask_tm20audio_output_flags_tRKNS_2wpINS0_19IAudioTrackCallbackEEEiRKNS_2spINS_7IMemoryEEEb15audio_session_tNS0_13transfer_typeEPK20audio_offload_info_tRKNS_7content22AttributionSourceStateEPK18audio_attributes_tbfiRKNSt3__112basic_stringIcNSR_11char_traitsIcEENSR_9allocatorIcEEEE";
const char* SET_13 = "_ZN7android10AudioTrack3setE19audio_stream_type_tj14audio_format_t20audio_channel_mask_tm20audio_output_flags_tRKNS_2wpINS0_19IAudioTrackCallbackEEEiRKNS_2spINS_7IMemoryEEEb15audio_session_tNS0_13transfer_typeEPK20audio_offload_info_tRKNS_7content22AttributionSourceStateEPK18audio_attributes_tbfi";

// Android 12 / 12L: a plain C callback (callback_t cbf, void* user) where 13+ take wp<IAudioTrackCallback>.
const char* SET_12 = "_ZN7android10AudioTrack3setE19audio_stream_type_tj14audio_format_t20audio_channel_mask_tm20audio_output_flags_tPFviPvS5_ES5_iRKNS_2spINS_7IMemoryEEEb15audio_session_tNS0_13transfer_typeEPK20audio_offload_info_tRKNS_7content22AttributionSourceStateEPK18audio_attributes_tbfi";

// MIUI 13 (Android 12) also keeps the Android 11 form, with uid and pid instead of an AttributionSourceState:
// set(stream, rate, format, uint32 channelMask, size_t frameCount, flags, callback_t cbf, void* user, int notificationFrames,
//     sp<IMemory> const&, bool, audio_session_t, transfer_type, audio_offload_info_t const*, uid_t uid, pid_t pid,
//     audio_attributes_t const*, bool, float, audio_port_handle_t). With uid/pid -1 Android fills in the app's own,
// which MIUI's audio policy appears to need before it gives an app the direct output (Poweramp: "MIUI_STREAM_12").
const char* SET_12_UID = "_ZN7android10AudioTrack3setE19audio_stream_type_tj14audio_format_tjm20audio_output_flags_tPFviPvS4_ES4_iRKNS_2spINS_7IMemoryEEEb15audio_session_tNS0_13transfer_typeEPK20audio_offload_info_tjiPK18audio_attributes_tbfi";
typedef int (*Set12UidFn)(void* self, int stream, uint32_t rate, uint32_t format, uint32_t channelMask, size_t frameCount, uint32_t flags,
                          void* cbf, void* user, int32_t notificationFrames, const void* sharedBufferSp, bool threadCanCallJava, int session,
                          int transferType, const void* offloadInfo, uint32_t uid, int32_t pid, const void* attributes, bool doNotReconnect,
                          float maxRequiredSpeed, int selectedDeviceId);

typedef void (*CtorFn)(void* self, const void* attributionSource);
typedef int (*Set17Fn)(void* self, int stream, uint32_t rate, uint32_t format, uint32_t channelMask, size_t frameCount, uint32_t flags,
                       const void* callbackWp, int32_t notificationFrames, const void* sharedBufferSp, bool threadCanCallJava, int session,
                       int transferType, const void* offloadInfo, const void* attributionSource, const void* attributes, bool doNotReconnect,
                       float maxRequiredSpeed, int selectedDeviceId, const void* logSessionId);
typedef int (*Set13Fn)(void* self, int stream, uint32_t rate, uint32_t format, uint32_t channelMask, size_t frameCount, uint32_t flags,
                       const void* callbackWp, int32_t notificationFrames, const void* sharedBufferSp, bool threadCanCallJava, int session,
                       int transferType, const void* offloadInfo, const void* attributionSource, const void* attributes, bool doNotReconnect,
                       float maxRequiredSpeed, int selectedDeviceId);
typedef int (*Set12Fn)(void* self, int stream, uint32_t rate, uint32_t format, uint32_t channelMask, size_t frameCount, uint32_t flags,
                       void* cbf, void* user, int32_t notificationFrames, const void* sharedBufferSp, bool threadCanCallJava, int session,
                       int transferType, const void* offloadInfo, const void* attributionSource, const void* attributes, bool doNotReconnect,
                       float maxRequiredSpeed, int selectedDeviceId);
typedef int (*StatusFn)(void* self);
typedef void (*VoidFn)(void* self);
typedef ssize_t (*WriteFn)(void* self, const void* buffer, size_t size, bool blocking);
typedef int (*GetPosFn)(void* self, uint32_t* position);
typedef int (*SetVolFn)(void* self, float left, float right);
typedef int (*SetRateFn)(void* self, uint32_t rate);
typedef void (*RefFn)(const void* self, const void* id);

struct Api {
    bool ready = false;
    int variant = 0; // 17, 13 or 12
    Lib ac, ut;
    CtorFn ctor = nullptr;
    void* set = nullptr;
    void* setUid = nullptr;   // the MIUI uid/pid form, where present
    StatusFn start = nullptr;
    VoidFn stop = nullptr, pause = nullptr, flush = nullptr;
    WriteFn write = nullptr;
    GetPosFn getPosition = nullptr;
    SetVolFn setVolume = nullptr;
    SetRateFn setSampleRate = nullptr;
    RefFn incStrong = nullptr, decStrong = nullptr;
} api;

/** Why the driver cannot run here (for the Test my setup page). */
const char* gWhy = "not checked";

bool resolve() {
    if (api.ready) return true;
    if (!findLib("libaudioclient.so", api.ac)) { gWhy = "libaudioclient not found"; LOGW("libaudioclient not found in the process"); return false; }
    if (!findLib("libutils.so", api.ut)) { gWhy = "libutils not found"; LOGW("libutils not found in the process"); return false; }
    api.ctor = reinterpret_cast<CtorFn>(sym(api.ac, "_ZN7android10AudioTrackC1ERKNS_7content22AttributionSourceStateE"));
    if ((api.set = sym(api.ac, SET_17))) api.variant = 17;
    else if ((api.set = sym(api.ac, SET_13))) api.variant = 13;
    else if ((api.set = sym(api.ac, SET_12))) api.variant = 12;
    if (api.variant == 12) api.setUid = sym(api.ac, SET_12_UID);
    api.start = reinterpret_cast<StatusFn>(sym(api.ac, "_ZN7android10AudioTrack5startEv"));
    api.stop = reinterpret_cast<VoidFn>(sym(api.ac, "_ZN7android10AudioTrack4stopEv"));
    api.pause = reinterpret_cast<VoidFn>(sym(api.ac, "_ZN7android10AudioTrack5pauseEv"));
    api.flush = reinterpret_cast<VoidFn>(sym(api.ac, "_ZN7android10AudioTrack5flushEv"));
    api.write = reinterpret_cast<WriteFn>(sym(api.ac, "_ZN7android10AudioTrack5writeEPKvmb"));
    api.getPosition = reinterpret_cast<GetPosFn>(sym(api.ac, "_ZN7android10AudioTrack11getPositionEPj"));
    api.setVolume = reinterpret_cast<SetVolFn>(sym(api.ac, "_ZN7android10AudioTrack9setVolumeEff"));
    api.setSampleRate = reinterpret_cast<SetRateFn>(sym(api.ac, "_ZN7android10AudioTrack13setSampleRateEj"));
    api.incStrong = reinterpret_cast<RefFn>(sym(api.ut, "_ZNK7android7RefBase9incStrongEPKv"));
    api.decStrong = reinterpret_cast<RefFn>(sym(api.ut, "_ZNK7android7RefBase9decStrongEPKv"));
    api.ready = api.ctor && api.set && api.start && api.stop && api.pause && api.flush && api.write && api.getPosition &&
                api.setVolume && api.setSampleRate && api.incStrong && api.decStrong;
    if (!api.ready) {
        gWhy = sizeof(size_t) != 8 ? "the app runs 32-bit here"
             : !api.set ? "its AudioTrack::set() has an unknown shape"
             : !api.ctor ? "its AudioTrack constructor has an unknown shape"
             : (!api.incStrong || !api.decStrong) ? "RefBase not found"
             : "an AudioTrack call is missing";
    }
    LOGI("private AudioTrack: %s (set variant %d)%s%s", api.ready ? "usable" : "not usable on this Android", api.variant,
         api.ready ? "" : ": ", api.ready ? "" : gWhy);
    return api.ready;
}

constexpr size_t OBJECT_BYTES = 32 * 1024;    // far more than sizeof(AudioTrack) on any version
constexpr size_t ATTRIBUTION_BYTES = 2048;      // AttributionSourceState: all-zero is its empty value
constexpr int AUDIO_STREAM_MUSIC = 3;
constexpr uint32_t AUDIO_FORMAT_PCM_32_BIT = 0x3;
constexpr uint32_t AUDIO_FORMAT_PCM_8_24_BIT = 0x4;   // 24 bits in a 32-bit word (Q8.23): what Qualcomm's direct_pcm_24 takes natively
constexpr uint32_t AUDIO_CHANNEL_OUT_STEREO = 0x3;
constexpr uint32_t AUDIO_OUTPUT_FLAG_DIRECT = 0x1;
constexpr uint32_t AUDIO_OUTPUT_FLAG_DEEP_BUFFER = 0x8;   // MIUI routes DIRECT to its direct_pcm output only with this too
constexpr int TRANSFER_SYNC = 3;
constexpr int INVALID_OPERATION = -38;

struct Track {
    void* obj = nullptr;
    void* ref = nullptr;   // the RefBase inside it
    uint32_t rate = 0;
    uint32_t format = 0x3;   // what Android was asked for; writes are always 32-bit from the app
    uint32_t flags = 0;
    bool direct = false;
};

/** Reads memory that may not be mapped without crashing: the kernel answers EFAULT instead. */
bool safeRead(uintptr_t addr, void* out, size_t n) {
    if (addr < 4096) return false;
    struct iovec local{out, n}, remote{reinterpret_cast<void*>(addr), n};
    if (process_vm_readv(getpid(), &local, 1, &remote, 1, 0) == static_cast<ssize_t>(n)) return true;
    // Where that call is not allowed: a pipe write of the memory fails with EFAULT instead of crashing.
    static int fds[2] = {-1, -1};
    if (fds[0] < 0 && pipe(fds) != 0) return false;
    if (write(fds[1], reinterpret_cast<void*>(addr), n) != static_cast<ssize_t>(n)) return false;
    return read(fds[0], out, n) == static_cast<ssize_t>(n);
}

/**
 * A RefBase: [vtable][mRefs], where mRefs is its counters object {int32 strong, int32 weak, RefBase* base, ...} whose
 * base points back at it. That back-pointer can only match the real one. Strong is INITIAL_STRONG_VALUE when fresh
 * (or a small count if the phone maker's code already holds the object).
 */
bool isRefBase(uint8_t* rb, int32_t* strongOut = nullptr) {
    uintptr_t refs = *reinterpret_cast<uintptr_t*>(rb + sizeof(void*));
    if (refs < 4096 || (refs & 7) != 0) return false;
    struct { int32_t strong, weak; uintptr_t base; } w{};
    if (!safeRead(refs, &w, sizeof(w))) return false;
    if (strongOut) *strongOut = w.strong;
    return w.base == reinterpret_cast<uintptr_t>(rb) && (w.strong == 0x10000000 || (w.strong > 0 && w.strong < 16));
}

const char* gLayoutWhy = "";
bool gDetailLogged = false;

/** The RefBase sub-object: AudioTrack derives from it virtually, so its place is in the vtable (Itanium ABI). */
void* refBaseOf(void* obj) {
    auto* base = static_cast<uint8_t*>(obj);
    auto vptr = *reinterpret_cast<intptr_t**>(obj);
    intptr_t off = 0;
    bool vtIn = vptr && reinterpret_cast<uintptr_t>(vptr) >= api.ac.lo && reinterpret_cast<uintptr_t>(vptr) < api.ac.hi;
    if (!vtIn) gLayoutWhy = "vtable outside libaudioclient";
    else {
        off = vptr[-3];
        if (off <= 0 || off >= static_cast<intptr_t>(OBJECT_BYTES) - 16) gLayoutWhy = "virtual base offset out of range";
        else if (isRefBase(base + off)) return base + off;
        else gLayoutWhy = "no RefBase at the virtual base offset";
    }
    // Phone makers (MIUI) change the class: find the RefBase by its counters pointing back at it. A virtual base sits
    // at the end of the object, so the last match is it.
    uint8_t* found = nullptr;
    int matches = 0;
    for (size_t o = 0; o + 2 * sizeof(void*) <= OBJECT_BYTES; o += sizeof(void*)) {
        if (*reinterpret_cast<uintptr_t*>(base + o + sizeof(void*)) == 0) continue;
        if (isRefBase(base + o)) { found = base + o; matches++; }
    }
    if (found) LOGI("RefBase found by scan at +%zu (%d match, %s)", static_cast<size_t>(found - base), matches, gLayoutWhy);
    else if (!gDetailLogged) {
        // For the report: what the vtable said, and whether safe reads work at all here.
        gDetailLogged = true;
        int probe = 42, got = 0;
        bool readsOk = safeRead(reinterpret_cast<uintptr_t>(&probe), &got, sizeof(got)) && got == 42;
        size_t used = 0;
        for (size_t o = 0; o < OBJECT_BYTES; o += sizeof(void*)) if (*reinterpret_cast<uintptr_t*>(base + o)) used = o + sizeof(void*);
        LOGW("layout detail: vtable %s, vt[-2]=%ld vt[-3]=%ld vt[-4]=%ld vt[-5]=%ld, object uses %zu bytes, safe reads %s",
             vtIn ? "in lib" : "outside", vtIn ? static_cast<long>(vptr[-2]) : 0L, static_cast<long>(off),
             vtIn ? static_cast<long>(vptr[-4]) : 0L, vtIn ? static_cast<long>(vptr[-5]) : 0L, used, readsOk ? "work" : "FAIL");
    }
    return found;
}

Track* openTrackWith(uint32_t rate, size_t frameCount, uint32_t flags, uint32_t format = AUDIO_FORMAT_PCM_32_BIT, bool withUid = false) {
    if (!resolve()) return nullptr;
    void* mem = calloc(1, OBJECT_BYTES);
    if (!mem) return nullptr;
    auto* attribution = static_cast<uint8_t*>(calloc(1, ATTRIBUTION_BYTES));
    api.ctor(mem, attribution);
    void* ref = refBaseOf(mem);
    if (!ref) {
        LOGW("unexpected object layout (%s): not used", gLayoutWhy);   // left as is: freeing a half-known object is not safe
        free(attribution);
        return nullptr;
    }
    api.incStrong(ref, mem);   // like sp<AudioTrack>: from here on RefBase owns its lifetime
    uint8_t wpNull[16] = {0};   // wp<IAudioTrackCallback>: no callback
    void* spNull = nullptr;     // sp<IMemory>: no shared buffer
    uint8_t emptyString[32] = {0};   // std::string: empty
    int status;
    if (withUid && api.setUid) {
        status = reinterpret_cast<Set12UidFn>(api.setUid)(mem, AUDIO_STREAM_MUSIC, rate, format, AUDIO_CHANNEL_OUT_STEREO, frameCount,
                                                         flags, nullptr, nullptr, 0, &spNull, false, 0, TRANSFER_SYNC, nullptr,
                                                         0xFFFFFFFFu, -1, nullptr, false, 1.0f, 0);
    } else if (api.variant == 17) {
        status = reinterpret_cast<Set17Fn>(api.set)(mem, AUDIO_STREAM_MUSIC, rate, format, AUDIO_CHANNEL_OUT_STEREO, frameCount,
                                                   flags, wpNull, 0, &spNull, false, 0, TRANSFER_SYNC, nullptr, attribution,
                                                   nullptr, false, 1.0f, 0, emptyString);
    } else if (api.variant == 12) {
        status = reinterpret_cast<Set12Fn>(api.set)(mem, AUDIO_STREAM_MUSIC, rate, format, AUDIO_CHANNEL_OUT_STEREO, frameCount,
                                                   flags, nullptr, nullptr, 0, &spNull, false, 0, TRANSFER_SYNC, nullptr,
                                                   attribution, nullptr, false, 1.0f, 0);
    } else {
        status = reinterpret_cast<Set13Fn>(api.set)(mem, AUDIO_STREAM_MUSIC, rate, format, AUDIO_CHANNEL_OUT_STEREO, frameCount,
                                                   flags, wpNull, 0, &spNull, false, 0, TRANSFER_SYNC, nullptr, attribution,
                                                   nullptr, false, 1.0f, 0);
    }
    free(attribution);
    if (status != 0) {
        LOGW("set%s(%u Hz, format 0x%x, flags 0x%x) failed: %d", withUid && api.setUid ? "[uid]" : "", rate, format, flags, status);
        api.decStrong(ref, mem);
        return nullptr;
    }
    auto* t = new Track();
    t->obj = mem; t->ref = ref; t->rate = rate; t->format = format; t->flags = flags;
    // Android refuses rate changes on direct streams: a refusal means this one really is direct.
    int r = api.setSampleRate(mem, rate - 1);
    if (r == 0) api.setSampleRate(mem, rate);
    t->direct = (r == INVALID_OPERATION);
    LOGI("%s%u Hz format 0x%x, flags 0x%x: %s", withUid && api.setUid ? "[uid] " : "", rate, format, flags, t->direct ? "DIRECT output" : "mixed by Android");
    return t;
}

void closeTrack(Track* t);

/**
 * Asks for the direct output several ways (the first that Android really gives wins): 32-bit with DIRECT, then
 * with DIRECT + DEEP_BUFFER (MIUI), then the same in 8.24 (Qualcomm's direct_pcm_24 format). A short pause after
 * each refusal lets the phone release the output. Where none goes direct, a plain DIRECT request is returned (mixed).
 */
Track* openTrack(uint32_t rate, size_t frameCount) {
    const uint32_t tries[][2] = {
        {AUDIO_FORMAT_PCM_32_BIT, AUDIO_OUTPUT_FLAG_DIRECT},
        {AUDIO_FORMAT_PCM_32_BIT, AUDIO_OUTPUT_FLAG_DIRECT | AUDIO_OUTPUT_FLAG_DEEP_BUFFER},
        {AUDIO_FORMAT_PCM_8_24_BIT, AUDIO_OUTPUT_FLAG_DIRECT},
        {AUDIO_FORMAT_PCM_8_24_BIT, AUDIO_OUTPUT_FLAG_DIRECT | AUDIO_OUTPUT_FLAG_DEEP_BUFFER},
    };
    // Where the phone has the uid/pid form (MIUI), each way is also tried through it.
    for (int pass = 0; pass < (api.setUid ? 2 : 1); pass++) {
        for (auto& tr : tries) {
            Track* t = openTrackWith(rate, frameCount, tr[1], tr[0], pass == 1);
            if (t && t->direct) return t;
            if (!api.ready) return t;
            if (t) closeTrack(t);
            usleep(60 * 1000);
        }
    }
    return openTrackWith(rate, frameCount, AUDIO_OUTPUT_FLAG_DIRECT);
}

/** Every AudioTrack constructor and set() this phone exports (for reports: how a phone maker changed them). */
std::string audioTrackShapes() {
    Lib ac;
    if (!findLib("libaudioclient.so", ac)) return "libaudioclient not found";
    std::string out;
    for (uint32_t i = 0; i < ac.nsyms; i++) {
        const ElfW(Sym)& s = ac.symtab[i];
        if (s.st_shndx == SHN_UNDEF || s.st_value == 0) continue;
        const char* n = ac.strtab + s.st_name;
        if (strncmp(n, "_ZN7android10AudioTrack3setE", 28) == 0 || strncmp(n, "_ZN7android10AudioTrackC1E", 26) == 0) {
            if (!out.empty()) out += "\n";
            out += n;
            if (out.size() > 6000) break;
        }
    }
    return out.empty() ? "none exported" : out;
}

void closeTrack(Track* t) {
    if (!t) return;
    api.stop(t->obj);
    api.decStrong(t->ref, t->obj);   // the last strong reference: AudioTrack deletes itself (and frees the memory)
    delete t;
}

} // namespace

extern "C" {

JNIEXPORT jint JNICALL Java_com_hassasin_music_DirectHdNative_variant(JNIEnv*, jclass) {
    return resolve() ? api.variant : 0;
}

JNIEXPORT jstring JNICALL Java_com_hassasin_music_DirectHdNative_shapes(JNIEnv* env, jclass) {
    return env->NewStringUTF(audioTrackShapes().c_str());
}

JNIEXPORT jstring JNICALL Java_com_hassasin_music_DirectHdNative_whyNot(JNIEnv* env, jclass) {
    return env->NewStringUTF(resolve() ? "" : gWhy);
}

JNIEXPORT jlong JNICALL Java_com_hassasin_music_DirectHdNative_open(JNIEnv*, jclass, jint rate, jint frameCount) {
    return reinterpret_cast<jlong>(openTrack(static_cast<uint32_t>(rate), static_cast<size_t>(frameCount)));
}

JNIEXPORT jboolean JNICALL Java_com_hassasin_music_DirectHdNative_isDirect(JNIEnv*, jclass, jlong h) {
    auto* t = reinterpret_cast<Track*>(h);
    return t && t->direct;
}

JNIEXPORT jint JNICALL Java_com_hassasin_music_DirectHdNative_start(JNIEnv*, jclass, jlong h) {
    auto* t = reinterpret_cast<Track*>(h);
    return t ? api.start(t->obj) : -1;
}

JNIEXPORT void JNICALL Java_com_hassasin_music_DirectHdNative_pause(JNIEnv*, jclass, jlong h) {
    if (auto* t = reinterpret_cast<Track*>(h)) api.pause(t->obj);
}

JNIEXPORT void JNICALL Java_com_hassasin_music_DirectHdNative_flush(JNIEnv*, jclass, jlong h) {
    if (auto* t = reinterpret_cast<Track*>(h)) api.flush(t->obj);
}

JNIEXPORT jint JNICALL Java_com_hassasin_music_DirectHdNative_write(JNIEnv* env, jclass, jlong h, jbyteArray data, jint offset, jint length) {
    auto* t = reinterpret_cast<Track*>(h);
    if (!t || length <= 0) return 0;
    jbyte* p = env->GetByteArrayElements(data, nullptr);
    ssize_t n;
    if (t->format == AUDIO_FORMAT_PCM_8_24_BIT) {
        // 8.24: each 32-bit sample shifted down, in a separate buffer (the Java array is never changed).
        static thread_local std::vector<int32_t> buf;
        size_t count = static_cast<size_t>(length) / 4;
        if (buf.size() < count) buf.resize(count);
        int32_t src;
        for (size_t i = 0; i < count; i++) { memcpy(&src, p + offset + i * 4, 4); buf[i] = src >> 8; }
        n = api.write(t->obj, buf.data(), count * 4, false);
    } else {
        n = api.write(t->obj, p + offset, static_cast<size_t>(length), false);
    }
    env->ReleaseByteArrayElements(data, p, JNI_ABORT);
    return n < 0 ? 0 : static_cast<jint>(n);
}

JNIEXPORT jlong JNICALL Java_com_hassasin_music_DirectHdNative_position(JNIEnv*, jclass, jlong h) {
    auto* t = reinterpret_cast<Track*>(h);
    if (!t) return 0;
    uint32_t pos = 0;
    api.getPosition(t->obj, &pos);
    return static_cast<jlong>(pos);
}

JNIEXPORT void JNICALL Java_com_hassasin_music_DirectHdNative_setVolume(JNIEnv*, jclass, jlong h, jfloat v) {
    if (auto* t = reinterpret_cast<Track*>(h)) api.setVolume(t->obj, v, v);
}

JNIEXPORT void JNICALL Java_com_hassasin_music_DirectHdNative_close(JNIEnv*, jclass, jlong h) {
    closeTrack(reinterpret_cast<Track*>(h));
}

}
