// SPDX-License-Identifier: Apache-2.0
// X9U 2026-12-22. Never hold a driver, camera or blend lock while waiting.
#pragma once
#include <chrono>
#include <atomic>
#include <condition_variable>
#include <mutex>
#include <cstdint>
namespace x9u {
// RawLUX R3.2. Only committed tiles count, regardless of worker completion order.
inline std::atomic<int>& progress() { static std::atomic<int> p{0}; return p; }
// The caller binds a photo ticket only for its synchronous JNI merge.
// Capture the value before dispatching workers. Zero belongs to unrelated work.
inline int64_t& queueTicket() { static thread_local int64_t value=0; return value; }
inline std::atomic<int64_t>& discardLimit() { static std::atomic<int64_t> v{0}; return v; }
inline void discardThrough(int64_t id) {
  auto& v=discardLimit();
  int64_t old=v.load();
  while (id>old && !v.compare_exchange_weak(old,id)) {}
}
inline bool discarded(int64_t ticket) {
  return ticket>0 && ticket<=discardLimit().load(std::memory_order_acquire);
}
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
