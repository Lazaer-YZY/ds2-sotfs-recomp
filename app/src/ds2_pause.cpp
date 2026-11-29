// ds2 - "Pause game"; see ds2_pause.h.

#include "ds2_pause.h"

#include "ds2_watchdog.h"

#include <rex/logging.h>
#include <rex/runtime.h>

#include <atomic>
#include <chrono>
#include <condition_variable>
#include <mutex>
#include <thread>

extern "C" void rex_swap_set_hold(bool hold);           // xboxkrnl_video.cpp
extern "C" std::atomic<bool> rex_audio_hold;            // sdl_audio_driver.cpp: silence, the game's frames kept
extern "C" std::atomic<bool> rex_swap_holding;          // the presenting thread waits in VdSwap now

namespace ds2::pause {
namespace {

std::atomic<rex::Runtime*> g_runtime{nullptr};
std::mutex g_mutex;
std::condition_variable g_cv;
bool g_wanted = false;     // the latest request
bool g_applied = false;    // what the worker has done
bool g_worker_started = false;
std::atomic<bool> g_paused{false};

void Apply(bool paused) {
  const auto t0 = std::chrono::steady_clock::now();
  // Nothing here waits on another thread: the output goes silent and keeps the game's audio frames (its audio
  // threads then wait by themselves), and the presenting thread is held at its next VdSwap.
  if (paused) {
    ds2::watchdog::SetPaused(true);
    rex_audio_hold.store(true, std::memory_order_relaxed);
    rex_swap_set_hold(true);
  } else {
    rex_swap_set_hold(false);
    rex_audio_hold.store(false, std::memory_order_relaxed);
    ds2::watchdog::SetPaused(false);
  }
  g_paused.store(paused, std::memory_order_release);
  const auto ms = std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - t0).count();
  REXLOG_INFO("ds2 pause: {} ({} ms, audio {}, game {})", paused ? "paused" : "resumed", ms,
              paused ? "silent" : "running", paused ? "held at its next frame" : "running");
}

void Worker() {
  std::unique_lock<std::mutex> lock(g_mutex);
  for (;;) {
    g_cv.wait(lock, [] { return g_wanted != g_applied; });
    const bool want = g_wanted;
    lock.unlock();
    Apply(want);
    lock.lock();
    g_applied = want;
  }
}

}  // namespace

void Start(rex::Runtime* runtime) { g_runtime.store(runtime, std::memory_order_release); }

void Set(bool paused) {
  std::lock_guard<std::mutex> lock(g_mutex);
  g_wanted = paused;
  if (!g_worker_started) {
    g_worker_started = true;
    std::thread(Worker).detach();
  }
  g_cv.notify_all();
}

bool IsPaused() { return g_paused.load(std::memory_order_acquire); }

}  // namespace ds2::pause
