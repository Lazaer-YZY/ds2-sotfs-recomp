#pragma once
/**
 * @file        rex/input/state_merge.h
 * @brief       Combining several devices into one guest controller state.
 *
 * @copyright   Copyright (c) 2026 Tom Clay <tomc@tctechstuff.com>
 *              All rights reserved.
 *
 * @license     BSD 3-Clause License
 *              See LICENSE file in the project root for full license text.
 */

#include <array>
#include <mutex>
#include <vector>

#include <rex/input/device.h>
#include <rex/input/input.h>

namespace rex::input {

// XInput's published thresholds.
constexpr int32_t kThumbDeadzone = 7849;
constexpr uint8_t kTriggerThreshold = 30;

/// Folds src into dst: buttons OR, triggers max, stick axes larger magnitude,
/// packet number newest.
void MergeInto(X_INPUT_STATE& dst, const X_INPUT_STATE& src);

bool IsNeutral(const X_INPUT_GAMEPAD& gamepad);

/// Tracks which device most recently produced real input, per guest user, so
/// button glyphs follow the pad in the player's hands.
class ActiveDeviceTracker {
 public:
  /// Neutral gamepads never take over, so stick drift on an idle pad cannot
  /// steal the slot.
  void Observe(uint32_t user_index, DeviceId id, const X_INPUT_GAMEPAD& gamepad);

  DeviceId Active(uint32_t user_index) const;
  void Forget(DeviceId id);

 private:
  // Zero-initialized, which is DeviceId::kInvalid.
  std::array<DeviceId, kMaxGuestUsers> active_ = {};
};

/// Per stick axis (lx, ly, rx, ry): back at rest (inside the dead zone) since it last counted as a move.
using StickRest = std::array<bool, 4>;
StickRest RestOf(const X_INPUT_GAMEPAD& gamepad);

/// Why a pad became the active one (ActivePadSelector::Observe).
enum class PadClaim : uint8_t { kNone, kButton, kTrigger, kStick };

/// For single-player games that give every pad to user 0: picks the one physical pad that feeds the user, the one
/// the player last used, instead of merging every pad's state (ds2 Android, public issue #37: a second or stale entry
/// for the same controller with its stick held to one side walked the character by itself once every pad was merged).
/// A pad takes over only on new input: a button going down, a trigger pulled past its threshold, or a stick moved
/// from rest to past half-way. A pad whose state never changes (a stuck duplicate) never takes over, and at worst a
/// pad that gets stuck takes over once, until the player touches the real one. The first state seen from a pad is
/// only its baseline.
class ActivePadSelector {
 public:
  PadClaim Observe(uint32_t user_index, DeviceId id, const X_INPUT_GAMEPAD& gamepad);
  DeviceId Active(uint32_t user_index) const;
  void Forget(DeviceId id);

 private:
  struct Last {
    DeviceId id;
    X_INPUT_GAMEPAD gamepad;
    StickRest rest;
  };
  mutable std::mutex mutex_;  // the game may poll from more than one thread
  std::vector<Last> last_;
  // Zero-initialized, which is DeviceId::kInvalid.
  std::array<DeviceId, kMaxGuestUsers> active_ = {};
};

/// New input on `now` compared with `before` (ActivePadSelector's takeover rule); `rest` carries each stick axis's
/// state between calls, so a stick pushed slowly over several polls still counts once it passes half-way.
PadClaim NewInput(const X_INPUT_GAMEPAD& before, const X_INPUT_GAMEPAD& now, StickRest& rest);

}  // namespace rex::input
