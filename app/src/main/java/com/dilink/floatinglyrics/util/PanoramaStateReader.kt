package com.dilink.floatinglyrics.util

import java.lang.reflect.Method

/**
 * Reads BYD 360-degree panorama camera active state via SystemProperties ("sys.byd.pano").
 * Gracefully returns false on non-BYD devices or when restricted by SELinux/firmware.
 */
object PanoramaStateReader {
    private const val KEY = "sys.byd.pano"

    @Volatile
    private var getMethod: Method? = null

    @Volatile
    private var unavailable = false

    fun isOpen(): Boolean {
        if (unavailable) return false
        return try {
            val method = getMethod ?: Class.forName("android.os.SystemProperties")
                .getMethod("get", String::class.java)
                .also { getMethod = it }
            val value = method.invoke(null, KEY)
            value != null && value.toString().trim() == "1"
        } catch (_: Throwable) {
            unavailable = true
            false
        }
    }
}
