package com.legion.orion.runtime.buildtools

/** Profiles measured on physical ARM64 phones. Android still controls placement and clocks. */
enum class WorkstationProfile(val label: String, val sharedWorkers: Int) {
    Magic7Pro("HONOR Magic7 Pro", 6),
    RedmiNote14Pro("Redmi Note 14 Pro", 4),
    Automatic("Automatic", 4);

    companion object {
        fun identify(model: String, device: String): WorkstationProfile = when {
            model.equals("PTP-N49", true) || device.equals("HNPTPX", true) -> Magic7Pro
            model.equals("24090RA29I", true) -> RedmiNote14Pro
            else -> Automatic
        }
    }
}

enum class WorkerPolicy { Severe, Constrained, Shared, Dedicated, Automatic }

data class BuildLimits(
    val resources: BuildResources,
    val policy: WorkerPolicy,
    val policyWorkers: Int,
    val workersPerJob: Int,
    val memoryWorkers: Int,
)

data class BuildResources(val workers: Int, val jvmHeapMib: Int) {
    val canStartApk get() = jvmHeapMib >= MIN_APK_HEAP_MIB

    /** Prefix for LinuxRuntime's existing env -i invocation. Tools can still override these defaults. */
    fun toolEnvironment() = listOf(
        "ORION_BUILD_WORKERS=$workers",
        "MAKEFLAGS=-j$workers",
        "CMAKE_BUILD_PARALLEL_LEVEL=$workers",
        "CARGO_BUILD_JOBS=$workers",
        "GOMAXPROCS=$workers",
    )

    companion object {
        const val MIN_APK_HEAP_MIB = 512

        fun plan(
            cpuCount: Int,
            totalMemoryMib: Long,
            availableMemoryMib: Long,
            reservedMemoryMib: Long,
            sharingDevice: Boolean,
            powerConstrained: Boolean,
            workloads: Int = 1,
            profile: WorkstationProfile = WorkstationProfile.Automatic,
            severePressure: Boolean = false,
        ): BuildResources = limits(cpuCount, totalMemoryMib, availableMemoryMib, reservedMemoryMib,
            sharingDevice, powerConstrained, workloads, profile, severePressure).resources

        fun limits(
            cpuCount: Int,
            totalMemoryMib: Long,
            availableMemoryMib: Long,
            reservedMemoryMib: Long,
            sharingDevice: Boolean,
            powerConstrained: Boolean,
            workloads: Int = 1,
            profile: WorkstationProfile = WorkstationProfile.Automatic,
            severePressure: Boolean = false,
        ): BuildLimits {
            val memoryHeadroom = (availableMemoryMib - reservedMemoryMib).coerceAtLeast(0)
            val policy = when {
                severePressure -> WorkerPolicy.Severe
                powerConstrained -> WorkerPolicy.Constrained
                sharingDevice -> WorkerPolicy.Shared
                profile != WorkstationProfile.Automatic -> WorkerPolicy.Dedicated
                else -> WorkerPolicy.Automatic
            }
            val cpuLimit = when (policy) {
                WorkerPolicy.Severe -> 1
                WorkerPolicy.Constrained -> 2
                WorkerPolicy.Shared -> profile.sharedWorkers
                WorkerPolicy.Dedicated -> cpuCount.coerceAtLeast(1)
                WorkerPolicy.Automatic -> (cpuCount - 1).coerceAtLeast(1)
            }
            // Build tools also use native memory and may spawn child processes outside the JVM heap.
            val concurrent = workloads.coerceAtLeast(1)
            val perJobCores = (cpuCount.coerceAtLeast(1) / concurrent).coerceAtLeast(1)
            val memoryLimit = (memoryHeadroom / 384 / concurrent).coerceIn(1, 8).toInt()
            val heap = minOf(totalMemoryMib * 35 / 100, memoryHeadroom * 2 / 3, 4096).toInt()
            return BuildLimits(BuildResources(minOf(perJobCores, cpuLimit, memoryLimit), heap),
                policy, cpuLimit, perJobCores, memoryLimit)
        }
    }
}
