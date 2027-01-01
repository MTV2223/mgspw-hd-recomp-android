// Host-side fixes for Peace Walker (disc 2, default.xex 0.0.0.9), at the addresses of the functions that it
// shares with MGS2 and MGS3.
#include <algorithm>
#include <array>
#include <atomic>
#include <bit>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <mutex>
#include <string>
#include <thread>
#include <unordered_map>
#include <unordered_set>

#include <rex/ppc/hook.h>
#include <rex/ppc/midasm.h>

#include "generated/mgspw/mgspw_funcs.h"
#include "gyro.h"
#include "pad.h"
#include "pause.h"

using namespace std::chrono_literals;
using Clock = std::chrono::steady_clock;

// Direct3D polls this check until the GPU catches up (nonzero: keep waiting). On the console the
// loop pauses the CPU; recompiled, it would burn a whole core. Yield briefly, then sleep.
REX_EXTERN(__imp__sub_82F53B10);
REX_HOOK_RAW(sub_82F53B10) {
  __imp__sub_82F53B10(ctx, base);
  if (ctx.r3.u32 == 0) {
    return;
  }
  static thread_local Clock::time_point first, last;
  const auto now = Clock::now();
  if (now - last > 2ms) {
    first = now;
  }
  last = now;
  if (now - first < 1ms) {
    std::this_thread::yield();
  } else {
    std::this_thread::sleep_for(100us);
  }
}

// XAudio2's render callback. The console asks for a block every 5.33 ms. A host that asks for
// several at once laps the game's short sound ring, and codec speech then never finishes.
static std::mutex g_audio_lock;
static std::unordered_map<u32, Clock::time_point> g_audio_due;
static std::atomic<int> g_audio_running{0};
static thread_local bool t_in_audio = false;

REX_EXTERN(__imp__sub_82FAAE08);
REX_HOOK_RAW(sub_82FAAE08) {
  [[maybe_unused]] const u32 client = ctx.r3.u32;
  game_pause::Wait();
  Clock::time_point due;
  {
    std::lock_guard guard(g_audio_lock);
    auto& next = g_audio_due[ctx.r3.u32];
    next = std::max(next + 5ms, Clock::now() - 5ms);
    due = next;
  }
  std::this_thread::sleep_until(due);
  ++g_audio_running;
  t_in_audio = true;
  __imp__sub_82FAAE08(ctx, base);
  t_in_audio = false;
#ifdef MGS2_AUDIO_DUMP  // the final mix: 256 frames of 6 big endian floats
  static FILE* dump = std::fopen(std::getenv("MGS2_AUDIO_DUMP"), "wb");
  std::fwrite(base + REX_LOAD_U32(client + 24), 4, 256 * 6, dump);
#endif
  --g_audio_running;
}

// Ends an audio client. The game expects no callback to be in flight afterwards, and clears the
// client's stop event (at +48) with a plain store that the host event never sees.
REX_EXTERN(__imp__KeResetEvent);
REX_EXTERN(__imp__sub_82FAAF10);
REX_HOOK_RAW(sub_82FAAF10) {
  const u32 stop_event = REX_LOAD_U32(ctx.r3.u32 + 48);
  __imp__sub_82FAAF10(ctx, base);
  if (!t_in_audio) {
    const auto limit = Clock::now() + 1s;
    while (g_audio_running != 0 && Clock::now() < limit) {
      std::this_thread::sleep_for(100us);
    }
  }
  if (stop_event != 0) {
    const auto saved = ctx;
    ctx.r3.u64 = stop_event;
    __imp__KeResetEvent(ctx, base);
    ctx = saved;
  }
}

// XAudio2 waits here for its worker threads. The console paused the core with db16cyc.
REX_MIDASM_HOOK(WaitForVoices, ()) {
  std::this_thread::yield();
}
REX_MIDASM_AT(WaitForVoices, 0x82FA86FC, before);

// A thread can be given a debug name before it has started, which races with the runtime naming it.
// Such a name is only for debuggers, so drop it.
static std::mutex g_thread_lock;
static std::unordered_set<u32> g_started_threads;

REX_EXTERN(__imp__sub_82E45AA8);
REX_HOOK_RAW(sub_82E45AA8) {  // thread entry
  const u32 thread = REX_LOAD_U32(ctx.r13.u32 + 0x100);
  {
    std::lock_guard guard(g_thread_lock);
    g_started_threads.insert(REX_LOAD_U32(thread + 0x14C));
  }
  __imp__sub_82E45AA8(ctx, base);
}

REX_EXTERN(__imp__sub_82E45378);
REX_HOOK_RAW(sub_82E45378) {  // RaiseException
  constexpr u32 kSetThreadName = 0x406D1388;
  if (ctx.r3.u32 == kSetThreadName && ctx.r5.u32 == 4 && ctx.r6.u32 != 0 &&
      REX_LOAD_U32(ctx.r6.u32) == 0x1000) {
    const u32 target = REX_LOAD_U32(ctx.r6.u32 + 8);
    std::lock_guard guard(g_thread_lock);
    if (target != 0xFFFFFFFF && !g_started_threads.contains(target)) {
      return;
    }
  }
  __imp__sub_82E45378(ctx, base);
}

// Pauses the job worker: waits until it left its last pause (count at +8 is 0), sets the flag (+0) and
// waits until it pauses again. At the start the flag is set already, and the game counts on being faster
// than its new thread. If that thread pauses first, the count never gets to 0.
REX_EXTERN(__imp__sub_82558E78);
REX_HOOK_RAW(sub_82558E78) {
  const u32 pause = ctx.r3.u32;
  const auto load = [&](u32 address) {
    return __builtin_bswap32(__atomic_load_n(reinterpret_cast<u32*>(base + address), __ATOMIC_SEQ_CST));
  };
  if (load(pause) == 0) {
    __imp__sub_82558E78(ctx, base);
    return;
  }
  while (static_cast<i32>(load(pause + 8)) < 1) {
    std::this_thread::sleep_for(50us);
  }
}

#ifdef MGS2_AUDIO_DUMP  // test build: the game's own messages, which the released game does not print
REX_EXTERN(__imp__sub_82DCB0E0);
REX_HOOK_RAW(sub_82DCB0E0) {
  const auto text = [&](u32 address) { return reinterpret_cast<const char*>(base + address); };
  // The empty function is shared: only constants of the program that look like text are messages.
  const auto good = [&](u64 address) {
    if (address < 0x82000000 || address >= 0x84000000) return false;
    int n = 0;
    for (const char* p = text(static_cast<u32>(address)); *p != 0; ++p, ++n) {
      if (n > 500 || static_cast<signed char>(*p) < 9) return false;
    }
    return n > 3;
  };
  if (!good(ctx.r3.u32)) {
    return;
  }
  std::string out;
  const u64 values[] = {ctx.r4.u64, ctx.r5.u64, ctx.r6.u64, ctx.r7.u64, ctx.r8.u64, ctx.r9.u64, ctx.r10.u64};
  size_t next = 0;
  for (const char* p = text(ctx.r3.u32); *p != 0; ++p) {
    if (*p != '%') {
      out += *p;
      continue;
    }
    while (*++p != 0 && std::strchr("diuxXcsfgp%", *p) == nullptr) {
    }
    const u64 value = *p == '%' || next == 7 ? 0 : values[next++];
    char part[64] = "";
    if (*p == 's') {
      out += good(value) ? text(static_cast<u32>(value)) : "(?)";
    } else if (*p == 'f' || *p == 'g') {
      std::snprintf(part, sizeof(part), "%g", std::bit_cast<double>(value));
    } else if (*p == 'c' || *p == '%') {
      part[0] = *p == 'c' ? static_cast<char>(value) : '%';
    } else if (*p == 0) {
      break;
    } else {
      std::snprintf(part, sizeof(part), *p == 'x' || *p == 'X' || *p == 'p' ? "%x" : "%d", static_cast<u32>(value));
    }
    out += part;
  }
  std::fprintf(stderr, "GAME %s%s", out.c_str(), out.ends_with('\n') ? "" : "\n");
  __imp__sub_82DCB0E0(ctx, base);
}
#endif

// Snake's own reading of the gamepad. It runs in play, and not in menus.
REX_EXTERN(__imp__sub_82C2D578);
REX_HOOK_RAW(sub_82C2D578) {
  pad::InPlay();
  __imp__sub_82C2D578(ctx, base);
}

// Start ends both logos, but what comes before them has to stay: the save notice, and a legal text
// that Start does not end anyway. The game's count of what is on the screen tells them apart: 9 with
// KONAMI, 8 with Kojima Productions, 48 with the animation that leads to the title screen.
static void SkipLogos(u8* base) {
  static bool starting = std::getenv("SKIP_LOGOS") != nullptr;
  if (starting) {
    const u32 count = REX_LOAD_U32(0x8341BE9C);
    starting = count < 40;
    pad::TapStart(count == 8 || count == 9);
  }
}

// XInputGetState. For the D-pad as a stealth walk: LB and RB choose items with it, LT zooms.
REX_EXTERN(__imp__sub_82F44D00);
REX_HOOK_RAW(sub_82F44D00) {
  const u32 user = ctx.r3.u32, state = ctx.r4.u32;
  if (user == 0) {
    game_pause::Wait();  // the sound thread alone does not hold the game
  }
  __imp__sub_82F44D00(ctx, base);
  if (user == 0 && ctx.r3.u32 == 0) {
    SkipLogos(base);
    pad::Apply(base + state, 19500, 0x300, true, false);
  }
}

// The color of a menu's part. The dark frame around the map and the other backgrounds goes through
// 100%, 91% and 91% in turn, one step in each picture. On a screen near the eyes that looks like a
// fault, so it stays at 100% here. A part that only fades past these values stays as it is.
REX_EXTERN(__imp__sub_8264A638);
REX_EXTERN(__imp__sub_82972D50);
REX_HOOK_RAW(sub_82972D50) {
  constexpr u32 kFull = 0x80FFFFFF;
  static std::array<std::pair<u32, u32>, 256> last{};  // where the color is, and what it was
  PPCContext find = ctx;
  find.r5.u64 = 32;
  __imp__sub_8264A638(find, base);
  const u32 at = find.r3.u32, color = at != 0 ? REX_LOAD_U32(at) : 0;
  const auto flickers = [](u32 value) { return value == 0x74FFFFFF || value == 0x75FFFFFF || value == kFull; };
  bool hold = false;
  if (at != 0) {
    auto& seen = last[(at >> 2) % last.size()];
    hold = color != kFull && flickers(color) && seen.first == at && flickers(seen.second);
    seen = {at, color};
  }
  if (hold) REX_STORE_U32(at, kFull);
  __imp__sub_82972D50(ctx, base);
  if (hold) REX_STORE_U32(at, color);
}

// Gyro aiming: the aim's step for the stick. At its end the game adds an extra turn from the player
// (pitch at +2000, yaw at +2002, a full turn is 65536) and clears it; the limits of the pose come
// after that. So the gyro only adds its part to that extra turn.
REX_EXTERN(__imp__sub_82D71B58);
REX_HOOK_RAW(sub_82D71B58) {
  const u32 player = ctx.r3.u32;
  static float left_yaw = 0, left_pitch = 0;  // less than a step
  const gyro::Turn turn = gyro::Take();
  // The game itself does not look at the stick in these states.
  const bool held = (REX_LOAD_U64(REX_LOAD_U32(player + 152)) >> 38 & 1) != 0 ||
                    (REX_LOAD_U64(REX_LOAD_U32(player + 144)) & 0x200) != 0;
  if ((turn.yaw != 0 || turn.pitch != 0) && !held) {
    const float zoom = std::bit_cast<float>(REX_LOAD_U32(player + 1876)) / 2;  // 1: no scope
    const float steps = 65536 / 6.2831853f / (zoom > 1 && zoom < 100 ? zoom : 1);
    // At most an eighth of a turn at once, so that a jerk cannot wrap around the limits.
    left_yaw = std::clamp(left_yaw + turn.yaw * steps, -8192.0f, 8192.0f);
    left_pitch = std::clamp(left_pitch - turn.pitch * steps, -8192.0f, 8192.0f);
    const int yaw = static_cast<int>(left_yaw), pitch = static_cast<int>(left_pitch);
    left_yaw -= yaw;
    left_pitch -= pitch;
    REX_STORE_U16(player + 2000, static_cast<u16>(REX_LOAD_U16(player + 2000) + pitch));
    REX_STORE_U16(player + 2002, static_cast<u16>(REX_LOAD_U16(player + 2002) + yaw));
  }
  __imp__sub_82D71B58(ctx, base);
}

#ifdef MGS2_AUDIO_DUMP  // test build: drives the game's own sessions from a file, "create", "search", "join <n>"
REX_EXTERN(__imp__sub_82550738);
REX_EXTERN(__imp__sub_82551B70);
REX_EXTERN(__imp__sub_82551B90);
REX_EXTERN(__imp__sub_82551BD0);
REX_EXTERN(__imp__sub_82552040);
REX_EXTERN(__imp__sub_82551860);
REX_EXTERN(__imp__sub_82552080);
REX_EXTERN(__imp__sub_82551CE8);
REX_HOOK_RAW(sub_82550738) {
  __imp__sub_82550738(ctx, base);
  static const char* path = std::getenv("NET_TEST");
  if (path == nullptr) return;
  const auto word = [&](u32 a) { return __builtin_bswap32(*reinterpret_cast<u32*>(base + a)); };
  const auto put = [&](u32 a, u32 v) { *reinterpret_cast<u32*>(base + a) = __builtin_bswap32(v); };
  const u32 net = word(0x83B1D130);
  if (net == 0) return;
  static u32 before = ~0u;
  static bool joined = false, driven = false;
  const u32 state = word(net + 0x86B14);
  if (state != before) {
    std::fprintf(stderr, "NETTEST state %u -> %u, members %u, error %u\n", before, state, *(base + net + 0x33D),
                 word(net + 0x86B1C));
    before = state;
  }
  const auto saved = ctx;
  ctx.r1.u64 -= 0x400;
  const u32 data = ctx.r1.u32 + 0x200;
  std::memset(base + data, 0, 0x40);
  ctx.r3.u64 = data;
  if (FILE* file = std::fopen(path, "r")) {
    char what[16] = "";
    int n = 0;
    std::fscanf(file, "%15s %d", what, &n);
    std::fclose(file);
    std::remove(path);
    const std::string_view order = what;
    driven = true;
    if (order == "start") {
      __imp__sub_82551860(ctx, base);  // the first word of data is the user index
    } else if (order == "create") {
      put(data + 8, 4);  // slots
      put(data + 0x18, 8);
      __imp__sub_82551B70(ctx, base);
    } else if (order == "search") {
      ctx.r4.u64 = data + 4;  // mode, type and no filters
      ctx.r5.u64 = data + 8;
      put(net + 0x1D4, 8);
      put(net + 0x1D8, 2);
      base[net + 0x1DC] = 0;
      __imp__sub_82551CE8(ctx, base);
    } else if (order == "join") {
      const u32 found = word(net + 0x28C);
      if (found != 0 && word(found) > static_cast<u32>(n)) {
        const u32 result = word(found + 4) + static_cast<u32>(n) * 0x5C;
        // the host's MAC address, from the property the join compares
        const u32 properties = word(result + 0x54);
        for (u32 i = 0; i < word(result + 0x4C); ++i) {
          if (word(properties + i * 24) == 0x2000001B) {
            for (u32 b = 0; b < 6; ++b) base[data + b] = base[properties + i * 24 + 23 - b];
          }
        }
        __imp__sub_82551BD0(ctx, base);
        joined = true;
      } else {
        ctx.r3.u64 = 99;
      }
    }
    std::fprintf(stderr, "NETTEST %s %d gives %u\n", what, n, ctx.r3.u32);
  } else if (driven && (state == 8 || state == 11 || (joined && state == 21))) {
    static int frame = 0;
    if (++frame % 4 == 0 && joined) __imp__sub_82552080(ctx, base);
    if (frame % 4 == 0 && !joined) __imp__sub_82552040(ctx, base);  // the steps that wait for the menu
  }
  ctx = saved;
}
#endif
