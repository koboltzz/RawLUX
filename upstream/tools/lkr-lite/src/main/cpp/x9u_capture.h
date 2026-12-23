// SPDX-License-Identifier: Apache-2.0
// X9U 2026-12-22. Never hold a driver, camera or blend lock while waiting.
#pragma once
#include <chrono>
#include <atomic>
#include <condition_variable>
#include <mutex>
#include <cstdint>
namespace x9u {
// RawLUX counts only committed tiles, regardless of worker completion order.
inline std::atomic<int>& progress() { static std::atomic<int> p{0}; return p; }
class CaptureGate final {
  using Clock = std::chrono::steady_clock;
  std::mutex guard_;
  std::condition_variable changed_;
  int64_t serial_ = 0, active_ = 0;
  Clock::time_point deadline_;
 public:
  int64_t begin(std::chrono::milliseconds timeout = std::chrono::milliseconds(6000)) {
    std::lock_guard<std::mutex> l(guard_);
    deadline_ = Clock::now() + timeout;
    active_ = ++serial_;
    changed_.notify_all();
    return active_;
  }
  void finish(int64_t serial) {
    std::lock_guard<std::mutex> l(guard_);
    if (serial != active_) return;
    active_ = 0;
    changed_.notify_all();
  }
  void checkpoint() {
    std::unique_lock<std::mutex> l(guard_);
    while (active_) {
      const auto expiry = deadline_;
      if (Clock::now() >= expiry) { active_ = 0; changed_.notify_all(); break; }
      changed_.wait_until(l, expiry);
    }
  }
};
inline CaptureGate& gate() { static CaptureGate shared; return shared; }
}
