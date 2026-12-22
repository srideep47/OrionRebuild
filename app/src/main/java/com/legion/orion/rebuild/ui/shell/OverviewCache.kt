package com.legion.orion.rebuild.ui.shell

import com.legion.orion.runtime.buildtools.WorkstationProfile

/** Bound the extra render target to measured phones, idle grids and phone-sized displays. */
internal object OverviewCache {
    fun eligible(profile: WorkstationProfile, windows: Int, idle: Boolean) =
        idle && windows >= 12 && profile != WorkstationProfile.Automatic

    fun fits(width: Float, height: Float) = width > 0 && height > 0 && width * height <= 4_000_000f

    fun hasRoom(lowRam: Boolean, lowMemory: Boolean, available: Long, threshold: Long) =
        !lowRam && !lowMemory && available - threshold >= 1024L * 1024 * 1024
}
