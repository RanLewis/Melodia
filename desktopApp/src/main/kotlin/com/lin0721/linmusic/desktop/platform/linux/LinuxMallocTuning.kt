package com.lin0721.linmusic.desktop.platform.linux

import com.lin0721.linmusic.core.log.AppLogger
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer

private const val TAG = "LinuxMallocTuning"
private const val M_ARENA_MAX = -8
private const val ARENA_MAX = 2

@Suppress("FunctionName")
private interface LibC : Library {
    fun mallopt(param: Int, value: Int): Int
    fun malloc_trim(pad: Long): Int
}

@Suppress("FunctionName")
private interface LibKernel32 : Library {
    fun GetCurrentProcess(): Pointer
}

@Suppress("FunctionName")
private interface LibPsapi : Library {
    fun EmptyWorkingSet(hProcess: Pointer): Boolean
}

// Linux 下限制 glibc 内存池并归还空闲页；Windows 下用 psapi 归还工作集。
// 仅在 Main.kt 既有的后台/托盘回收点调用，不改变前台触发时机。
internal object LinuxMallocTuning {
    @Volatile
    private var libc: LibC? = null
    @Volatile
    private var kernel32: LibKernel32? = null
    @Volatile
    private var psapi: LibPsapi? = null

    fun apply(osName: String) {
        when {
            osName.startsWith("Linux", ignoreCase = true) -> applyLinux()
            osName.startsWith("Windows", ignoreCase = true) -> applyWindows()
        }
    }

    private fun applyLinux() {
        val lib = runCatching { Native.load("c", LibC::class.java) }
            .onFailure { AppLogger.w(TAG, "加载 libc 失败", it) }
            .getOrNull() ?: return
        libc = lib
        // 用户显式设置时以环境变量为准
        if (!System.getenv("MALLOC_ARENA_MAX").isNullOrBlank()) return
        runCatching {
            val ok = lib.mallopt(M_ARENA_MAX, ARENA_MAX)
            if (ok != 1) AppLogger.w(TAG, "mallopt(M_ARENA_MAX) 返回 $ok")
        }.onFailure {
            // 非 glibc（如 musl）没有该参数
            AppLogger.w(TAG, "限制 malloc 内存池失败", it)
        }
    }

    private fun applyWindows() {
        kernel32 = runCatching { Native.load("kernel32", LibKernel32::class.java) }
            .onFailure { AppLogger.w(TAG, "加载 kernel32 失败", it) }
            .getOrNull()
        psapi = runCatching { Native.load("psapi", LibPsapi::class.java) }
            .onFailure { AppLogger.w(TAG, "加载 psapi 失败", it) }
            .getOrNull()
    }

    // 把各内存池里的空闲页归还系统，后台释放缓存之后调用
    fun trim() {
        libc?.let { lib ->
            runCatching { lib.malloc_trim(0) }
                .onFailure {
                    AppLogger.w(TAG, "malloc_trim 失败", it)
                    libc = null
                }
        }
        val k32 = kernel32
        val ps = psapi
        if (k32 != null && ps != null) {
            runCatching {
                val handle = k32.GetCurrentProcess()
                if (handle != null && !ps.EmptyWorkingSet(handle)) {
                    AppLogger.w(TAG, "EmptyWorkingSet 返回 false")
                }
            }.onFailure {
                AppLogger.w(TAG, "EmptyWorkingSet 失败", it)
                psapi = null
            }
        }
    }
}
