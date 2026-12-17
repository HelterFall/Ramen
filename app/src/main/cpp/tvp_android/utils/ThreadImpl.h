// SPDX-License-Identifier: BSD-3-Clause
// Android std::thread implementation for the KiriKiriZ ThreadIntf contract.

#ifndef ThreadImplH
#define ThreadImplH

#include "tjsNative.h"
#include <atomic>
#include <chrono>
#include <condition_variable>
#include <mutex>
#include <thread>

class tTVPThread {
    std::atomic<bool> terminated_;
    std::mutex mutex_;
    std::condition_variable condition_;
    bool suspended_;
    std::thread worker_;

    void Run()
    {
        std::unique_lock<std::mutex> lock(mutex_);
        condition_.wait(lock, [this] { return !suspended_ || terminated_.load(); });
        const bool shouldRun = !terminated_.load();
        lock.unlock();
        if (shouldRun) Execute();
    }

protected:
    virtual void Execute() = 0;

public:
    explicit tTVPThread(bool suspended)
        : terminated_(false), suspended_(suspended),
          worker_([this] { Run(); }) {}

    virtual ~tTVPThread()
    {
        Terminate();
        if (worker_.joinable() && worker_.get_id() != std::this_thread::get_id())
            worker_.join();
    }

    bool GetTerminated() const { return terminated_.load(); }
    void SetTerminated(bool value) { terminated_.store(value); if (!value) Resume(); }
    void Terminate() { terminated_.store(true); condition_.notify_all(); }
    void WaitFor()
    {
        if (worker_.joinable() && worker_.get_id() != std::this_thread::get_id())
            worker_.join();
    }
    tTVPThreadPriority GetPriority() { return ttpNormal; }
    void SetPriority(tTVPThreadPriority) {}
    void Suspend() { std::lock_guard<std::mutex> lock(mutex_); suspended_ = true; }
    void Resume()
    {
        { std::lock_guard<std::mutex> lock(mutex_); suspended_ = false; }
        condition_.notify_all();
    }
};

class tTVPThreadEvent {
    std::mutex mutex_;
    std::condition_variable condition_;
    bool manual_reset_;
    bool signaled_;

public:
    explicit tTVPThreadEvent(bool manualreset = false)
        : manual_reset_(manualreset), signaled_(false) {}
    void Set()
    {
        { std::lock_guard<std::mutex> lock(mutex_); signaled_ = true; }
        if (manual_reset_) condition_.notify_all();
        else condition_.notify_one();
    }
    void Reset()
    {
        std::lock_guard<std::mutex> lock(mutex_);
        signaled_ = false;
    }
    bool WaitFor(tjs_uint timeout)
    {
        std::unique_lock<std::mutex> lock(mutex_);
        bool ready = false;
        if (timeout == 0) {
            condition_.wait(lock, [this] { return signaled_; });
            ready = true;
        } else {
            ready = condition_.wait_for(
                lock, std::chrono::milliseconds(timeout), [this] { return signaled_; }
            );
        }
        if (ready && !manual_reset_) signaled_ = false;
        return ready;
    }
};

#endif
