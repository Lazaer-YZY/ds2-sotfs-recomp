// ds2 - "Pause game" (the owner, 2026-11-26: "pause/suspend ... either when game is out of focus or paused via ctrl
// menu"). The app asks for it (nativeSetOption("paused")): CTRL's Pause game button, or the game leaving the screen.
//
// The game has no pause of its own (online-style design), so the pause holds the game at a frame boundary: its
// presenting thread waits at the start of its next VdSwap (rex_swap_set_hold in the SDK), which stops the game's loop
// with the last frame on screen; the threads that feed it wait on it. The audio output plays silence and keeps the
// game's queued sound (rex_audio_hold), so the game's audio threads wait too, and the watchdog does not report the
// hold as a stall. Nothing here waits on another thread.

#pragma once

namespace rex {
class Runtime;
}

namespace ds2::pause {
void Start(rex::Runtime* runtime);
// Asynchronous (a worker thread applies the latest request; the caller, Android's UI thread, never waits).
void Set(bool paused);
bool IsPaused();
}  // namespace ds2::pause
