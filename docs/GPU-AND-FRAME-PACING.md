# GPU rendering and frame pacing on the two target phones

15 December 2026. The primary HONOR installation was left alone. Workstation tests used the separate HONOR QA app and the Redmi development installation. Blender is a separate, signed, ARM64 companion. No root, driver replacement, system tuning or quality preset changes.

## Kestrel No. 07

Replayed the same on-device agent script through the companion queue with isolated output directories. This measures the actual mobile Blender engine, excluding agent latency and the Orion UI. The script creates 67 objects, 66,554 evaluated triangles, eight materials and four lights. Both report Blender 5.3.1, EEVEE, Vulkan, 1024 × 1024, 64 render samples, 128 MiB shadow pool and a 1024 world probe. No claim about Cycles acceleration.

The final companion on both phones has SHA-256 61859ed86d2f72e89f647f6c521c90770173cd4c748fe40bc86c4743ae35b9a3. Each pair started together. The first run follows a package update and relaunch with existing caches. The other runs repeat in the same process. Both phones stayed plugged in. Each new pair waited on the slower phone, so the HONOR had longer to cool. Times come from the script's render call.

| Device and run | Seconds | Samples | Peak PSS MiB | Graphics MiB | GPU start → peak °C | Battery peak °C |
|---|---:|---:|---:|---:|---:|---:|
| Magic7 Pro, Adreno 830, first | 11.453 | 11 | 747 | 65 | 43.2 → 62.1 | 37 |
| HONOR warm 1 | 3.415 | 3 | 658 | 74 | 39.7 → 59.0 | 37 |
| HONOR warm 2 | 3.057 | 3 | 656 | 74 | 39.3 → 60.2 | 37 |
| Note 14 Pro, Mali-G615 MC2, first | 36.539 | 33 | 1474 | 909 | 59.2 → 66.3 | 35 |
| Redmi warm 1 | 35.502 | 33 | 1390 | 861 | 42.1 → 52.7 | 35 |
| Redmi warm 2 | 34.315 | 31 | 1397 | 859 | 43.0 → 50.3 | 35 |

Mean warm times were 3.236 and 34.909 s, about 10.8× apart in this short test. First-run ratio was 3.19×. The devices have visible shading differences. Do not generalize these ratios to arbitrary scenes or identical output.

Android process PSS and Graphics are separately sampled maxima from dumpsys meminfo. Never add them. The drivers account for graphics allocations very differently. This does not establish a 2× physical RAM advantage. The sampling interval of roughly 1.1 s can miss short peaks. Thermal readings are the maximum reported current GPU sensor from the thermal HAL, with battery temperature from dumpsys battery. The sensors differ across vendors and the Redmi first run started hotter. Android thermal status stayed at 0. No battery-life or sustained throttling conclusion.

## How the shadow failure was isolated

On the original 45ad149c build the HONOR took 11.332, 2.601 and 2.865 s and reached 710 MiB sampled PSS. It produced a brighter lamp with missing floor and joint shadows. Redmi took 36.429, 34.416 and 35.500 s and peaked at 1540 MiB PSS. The faster incomplete HONOR image cannot serve as the quality baseline.

Re-optimizing the shadow compute shaders, forcing a single viewport, and disabling local reads each left the original HONOR pixels unchanged. The diagnostic build confirmed enabled shadows and no pipeline fallback. Readback found 371 allocated pages, zero shadow views, zero rendered pages and a completely empty 128 MiB atlas. The failure localized to shadow tile-map finalization. This evidence cannot separate a driver defect from shader behavior.

The retained change replaces 32 × 32 threads with 32 × 8, iterating rows in steps of eight within one workgroup. Both coverage and final page output still visit all 1024 tiles. One thread initializes the shared mask. The viewport and driver features remain enabled. No diagnostic readbacks or logging in the shipped test build. Apply the pinned shader with the --mobile-tiles option to tools/blender/companion/apply_overlay.py before rebuilding. This flag is opt-in for untested hardware.

All three final HONOR renders had identical RGB pixels and visible shadows. Compared with the original Redmi image, pixels with any RGB channel off by more than 8/255 fell from 3.098% to 0.638%. Mean absolute channel error dropped from 1.356 to 0.913 levels, with residual differences around shadow edges. Worst-case channel difference remains 60/255. Redmi changed by at most 3/255. The 1% check in tools/bench/lamp-compare.py separates this known failure from the observed repaired image. It was selected after examining this scene and cannot certify general image quality. Next test moving lights, directional shadows, additional scenes and longer sequential renders.

## Frame pacing

The same minified benchmark package ran in retained, texture, texture, retained order at each size with ten measured open/close cycles per block. Each pair of values shows the two blocks of that mode. These are Android gfxinfo p95s across frames, not time to first usable content.

| Device | Windows | Retained p95 ms | Texture p95 ms | Late frames retained → texture |
|---|---:|---:|---:|---:|
| HONOR | 33 | 20, 19 | 15, 15 | 7/40 → 0/40 |
| HONOR | 16 | 19, 20 | 15, 15 | 13/40 → 0/40 |
| Redmi | 33 | 17, 18 | 10, 11 | 0/80 → 0/80 |
| Redmi | 16 | 17, 19 | 13, 13 | 0/80 → 0/80 |

Redmi's 33-window PSS moved from 82–83 to 108–112 MiB. HONOR's reported PSS overlapped at 70–76 MiB. The production policy restricts the extra texture to the two measured phone profiles, at least 12 open windows, idle Home, an untouched All grid, a resumed activity, at most four million pixels and at least one GiB above Android's memory threshold. The threshold of 12 is a design choice. Measurements cover 15, 16 and 33. The choice falls back to Android's normal compositing on a memory callback or low RAM. The hidden idle grid is disposed after 12 seconds. The driver can keep allocations after disposal. Redmi PSS did not drop immediately after the timeout.

On the real debug Redmi workspace the prior checkpoint had 44 ms p95, GPU p95 10 ms and 10/20 late frames. The texture trial gave 44 ms, 8 ms and 10/50. An extra layer hiding desktop drawing gave 44 ms, 9 ms and 9/20 and was removed. Final recheck gave 42 ms, 8 ms and 10/50. Different total frame counts make percentages misleading. Each test used five opens and five closes and the late-frame count stayed near ten. Traces reported slow UI and draw command submission. Do not promise smooth full-app switching. The empty HONOR QA desktop opened and dismissed the switcher. No equivalent long-lived 15-window HONOR workspace was measured.

## Reproduction

The local evidence directory is %LOCALAPPDATA%/OrionQA/2026-12-15-development/gpu-pair. It includes lamp.py, paired.py, paired APKs, grid logs, compared.jsonl and per-run directories with raw samples, model, PNG, job status, result and summary. The lamp script replaces the current scene. Use a fresh, disposable companion session. The replay itself did not send any new AI requests.

    python tools/bench/overview-profile.py --serial DEVICE --windows 33 16 --modes retained texture texture retained --output result.json
    python tools/bench/lamp-compare.py REFERENCE_DIR RUN_DIR [RUN_DIR ...]

For the paired data the reference is redmi-first and the final folders are honor-pair1 through honor-pair3 and redmi-pair1 through redmi-pair3. Compare the original honor-first as a negative control. A nonzero exit flags the known missing-shadow result. Pillow and NumPy are required on the analysis host only.
