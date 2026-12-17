// SPDX-License-Identifier: BSD-3-Clause
// Bounded synchronous worker fallback for Android bitmap operations.
// KiriKiriZ's task callbacks partition bitmap regions; executing them serially
// preserves ordering and correctness on low-memory Android hosts.

#include "tjsCommHead.h"
#include "ThreadIntf.h"
#include "SystemImpl.h"

#include <algorithm>
#include <mutex>
#include <utility>
#include <vector>

namespace {
struct AndroidThreadTask {
    TVP_THREAD_TASK_FUNC function;
    TVP_THREAD_PARAM parameter;
};
std::mutex g_taskMutex;
std::vector<AndroidThreadTask> g_pendingTasks;
}

tjs_int TVPGetThreadNum()
{
    const tjs_int requested = TVPDrawThreadNum > 0 ? TVPDrawThreadNum : 1;
    return std::max<tjs_int>(1, std::min<tjs_int>(TVPMaxThreadNum, requested));
}

void TVPBeginThreadTask(tjs_int num)
{
    std::lock_guard<std::mutex> guard(g_taskMutex);
    g_pendingTasks.clear();
    if (num > 0) g_pendingTasks.reserve(static_cast<size_t>(std::min<tjs_int>(num, TVPMaxThreadNum)));
}

void TVPExecThreadTask(TVP_THREAD_TASK_FUNC function, TVP_THREAD_PARAM parameter)
{
    if (function == nullptr) return;
    std::lock_guard<std::mutex> guard(g_taskMutex);
    g_pendingTasks.push_back(AndroidThreadTask{function, parameter});
}

void TVPEndThreadTask()
{
    std::vector<AndroidThreadTask> tasks;
    {
        std::lock_guard<std::mutex> guard(g_taskMutex);
        tasks.swap(g_pendingTasks);
    }
    for (const AndroidThreadTask &task : tasks) {
        if (task.function != nullptr) task.function(task.parameter);
    }
}
