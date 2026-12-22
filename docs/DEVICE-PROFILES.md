# Orion target phones

## December 15, 2026

The HONOR Magic7 Pro is the primary workstation and the Redmi Note 14 Pro is the development phone. Both run the same scheduling code. Use the isolated Orion Rebuild (Test) package on the HONOR. Keep the owner's original installation separate.

| Observed on the physical phones | HONOR Magic7 Pro | Redmi Note 14 Pro |
| --- | --- | --- |
| Model and SoC | PTP-N49, SM8750 | 24090RA29I, MT6878 |
| OS | Android 17 | Android 16 |
| Online CPU groups and maximum clocks | 6 × 3.53 GHz, 2 × 4.32 GHz | 4 × 2.0 GHz, 4 × 2.5 GHz |
| GPU reported by SurfaceFlinger | Adreno 830 | Mali-G615 MC2 |
| RAM visible to Android | 10.97 GiB | 7.25 GiB |
| Single Ubuntu terminal, sampled workers | 8 | 7 |
| Second terminal, sampled workers | 6 | 4 |
| Cold first draw, median of 5 | 443 ms | 1,558 ms |
| Settled app PSS, median of 3 | 142.1 MiB | 168.2 MiB |
| Git, Python, Node and Java, three final runs | 1.00, 0.99, 1.04 s | 2.58, 2.39, 2.26 s |
| Battery temperature after those runs | 36 °C | 34 °C |

The HONOR has 12 GB nominal RAM. Android's MemTotal reflects the OS-visible capacity. First draw and PSS are observations of two different workspaces. The new HONOR QA app has very little history. The Redmi has 15 saved windows. A cold start excludes provisioning the Ubuntu workspace, tools and provider CLIs. Tests ran on USB power. Temperature is the battery sensor, not the SoC.

## What Orion changes

[WorkstationBudget](../app/src/main/java/com/legion/orion/rebuild/runtime/WorkstationBudget.kt) samples Android at launch time. [BuildResources](../buildtools/src/main/java/com/legion/orion/runtime/buildtools/BuildResources.kt) selects CPU workers and the managed Gradle heap. Both profiles allow eight workers when the device and memory budget permit it. For shared use, the suggested worker ceiling is six on HONOR and four on Redmi. These shared ceilings are initial policy choices. Further profiling of builds alongside a live preview is needed. Unrecognized devices retain the previous automatic policy.

The planner reserves at least 512 MiB or Android's threshold, whichever is larger, then budgets 384 MiB per worker and accounts for concurrent builds, agents and VMs. The Redmi's available memory gave it seven workers on this run. Power saving or moderate thermal pressure reduces the ceiling to two. Android low-memory or severe thermal pressure reduces it to one. Android controls clocks, core selection and system scheduling.

New Ubuntu terminals and supported agent and build launches receive Make, Cargo, CMake and Go defaults. A shell keeps its original environment. Other processes can override these values. Independent shells can still oversubscribe the device. Managed Gradle and the small offline APK builder have separate limits. These profiles do not change GPU drivers, accelerate remote model inference or provision NPU execution.

Use Files → View and folder options → Check developer tools or run `orionctl doctor` to see the profile and a fresh recommendation. The Task Manager CPU details also identify the profile. Compare the recommendation with `echo "$ORION_BUILD_WORKERS"` in an existing shell to check whether its launch budget differs.

## Evidence behind the limits

The Ubuntu SHA-256 comparison ran 24 independent 480 MiB streams using a reused memory block and a local Node server. The same output digest was required at every worker count. Four paired observations per setting in the order 7, 8, 8, 7, 7, 8, 8, 7 yielded the following means.

| Device | 7 workers | 8 workers | Elapsed time saved |
| --- | ---: | ---: | ---: |
| HONOR | 1.4123 s | 1.2216 s | 13.5% |
| Redmi | 1.5819 s | 1.3596 s | 14.1% |

These are CPU throughput results only. The mixed fixture used [guest-smoke.py](../tools/bench/guest-smoke.py), a temporary repository, 20 verified local HTTP responses, compilation and Java execution with the Node service still running. Every run also checked the workspace boundary. The mixed result measures the complete tested environment. Differences in CPU, firmware, ART, tool versions and history were not isolated. It is not a before/after speedup from tuning.

The same minified benchmark package with 33 synthetic windows produced 61 ms p95 on recreation and 20 ms on retention on HONOR, compared with 53 ms and 18 ms on Redmi. Android reported 8 late frames out of 20 for the retained HONOR run and 1 out of 40 on Redmi. The devices reported different frame counts and deadlines. Compare strategies within a device. The HONOR UI still needs a frame trace. A faster processor does not establish smoother frame pacing.

## Recheck before rollout

- Keep a fresh QA installation and an established workstation separate. Never reuse the primary HONOR package for a benchmark.
- Repeat the mixed workload with identical tool versions, a real multi-module build and active previews. Record new and existing shell limits, memory pressure and latency while typing.
- Qualify prolonged unplugged workloads and a matched GPU render with output verification. No sustained power or render-speed claim is supported by this pass.
