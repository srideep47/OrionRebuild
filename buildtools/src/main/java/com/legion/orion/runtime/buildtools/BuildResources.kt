package com.legion.orion.runtime.buildtools

data class BuildResources(val workers: Int, val jvmHeapMib: Int) {
    companion object {
        fun plan(
            cpuCount: Int,
            totalMemoryMib: Long,
            availableMemoryMib: Long,
            reservedMemoryMib: Long,
            sharingDevice: Boolean,
            powerConstrained: Boolean,
        ): BuildResources {
            val memoryHeadroom = (availableMemoryMib - reservedMemoryMib).coerceAtLeast(0)
            val cpuLimit = when {
                powerConstrained -> 2
                sharingDevice -> 4
                else -> (cpuCount - 1).coerceAtLeast(1)
            }
            // Build tools also use native memory and may spawn child processes outside the JVM heap.
            val memoryLimit = (memoryHeadroom / 384).coerceIn(1, 8).toInt()
            val heap = minOf(totalMemoryMib * 35 / 100, memoryHeadroom * 2 / 3, 4096).toInt()
            return BuildResources(minOf(cpuCount.coerceAtLeast(1), cpuLimit, memoryLimit), heap)
        }
    }
}
