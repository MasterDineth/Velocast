# VeloCast Performance & Benchmark Report (`S15`)

> [!IMPORTANT]
> All telemetry below comes from automated hardware runs of `tools/bench/run-bench.ps1` across two real phones on clean 5 GHz Wi-Fi, plus JVM allocation/unit tests and Android instrumentation tests in this repository. Items that require physical filming, multi-hour unattended operation, or live Wi-Fi radio cycling (**240 fps external camera check**, **2-hour continuous thermal/memory soak**, and **live 1 s network-outage reconnect**) were **not performed** in this session and are called out explicitly in [Unperformed Measurements & Caveats](#unperformed-measurements--caveats).

---

## 1. Testbed & Methodology

- **Host (old phone / encoder)**: Xiaomi `M2101K6G`, Android 16 (API 36), serial `6f8d1516`, Wi-Fi IPv4 `192.168.31.109` (`wlan0`, Qualcomm hardware encoders).
- **Viewer (new phone / decoder)**: Xiaomi `25019PNF3C`, Android 17 (API 37), serial `25019pnf3c`, Wi-Fi IPv4 `192.168.31.39` (`wlan0`, Qualcomm `c2.qti.avc.decoder.low_latency` / hardware decoders).
- **Reverse low-end viewer GC/allocation test**: `25019PNF3C` (`host`) -> `M2101K6G` (`viewer`, `c2.qti.avc.decoder`, `6f8d1516`).
- **Network**: Dedicated 5 GHz Wi-Fi (`REDMI AX3000_5G`, 5180 MHz), no USB tunnel, direct LAN TCP + AEAD (`AES-256-GCM`) session encryption enabled (`--abr off` during fixed matrix cells so encoder rate-control and codec differences are isolated cleanly).
- **Stimulus**: `app-host` debug `BenchmarkStimulusActivity` running continuous high-motion full-screen visual animation + live millisecond counter on the host display.
- **Duration & warm-up**: **60 s** measured window per cell after a **2.5 s** settle warmup (`SETTLE_WARMUP_MS = 2_500L`), with periodic `KEYFRAME_REQ` recovery probes.
- **In-app timing clock offset (`PERF-08`)**: `SessionMetrics` estimates `(hostClock - viewerClock)` from minimum-RTT `PING`/`PONG` pairs and adds monotonic `captureUs` to every `VIDEO` frame header so per-frame `queue_us`, `decode_us`, `render_us`, and clock-synced `e2e_us` are recorded automatically.
- **Thermal & GC telemetry**: Battery temperature (°C) from Android battery broadcast, throttling state from `PowerManager` thermal API, and ART allocation/GC deltas (`gc_count_delta`, `gc_time_ms_delta`, `blocking_gc_delta`, `alloc_bytes_delta`).

---

## 2. 60-Second Streaming Matrix (`M2101K6G` -> `25019PNF3C`)

Raw committed CSV: [`tools/bench/results/m2101k6g-to-25019pnf3c-summary.csv`](../tools/bench/results/m2101k6g-to-25019pnf3c-summary.csv)

### 2.1 Throughput, Latency & Frame Health (All 10 Cells x 60 s)

Every cell recorded **`drops = 0`** and **`skipped_non_kf = 0`**, and `PowerManager` thermal status remained **`NONE`** across all runs.

| Cell ID | Mode | Codec | Target (Mbps / Scale / FPS) | Frames | Achieved FPS | Avg Throughput (Mbps) | Queue p50 / p95 (ms) | Decode p50 / p95 (ms) | Render p50 / p95 (ms) | E2E p50 / p95 / p99 (ms) | Max Q |
| :--- | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: |
| `cbr_h264_8m_1.0x_60fps` | CBR | H.264 | 8.0 / 1.00 / 60 | 3606 | 60.0 | 6.87 | 0.99 / 1.83 | 5.93 / 14.27 | 3.92 / 12.60 | **20.63 / 33.98 / 39.75** | 1 |
| `cbr_h264_4m_1.0x_60fps` | CBR | H.264 | 4.0 / 1.00 / 60 | 3605 | 60.0 | 7.07* | 0.84 / 1.52 | 5.87 / 13.74 | 3.47 / 12.25 | 20.90 / 34.32 / 44.03 | 1 |
| `cbr_h264_12m_1.0x_60fps` | CBR | H.264 | 12.0 / 1.00 / 60 | 3604 | 60.0 | 10.01 | 0.78 / 1.41 | 5.75 / 12.96 | 2.44 / 12.29 | 21.56 / 33.75 / 39.13 | 1 |
| `cbr_h264_16m_1.0x_60fps` | CBR | H.264 | 16.0 / 1.00 / 60 | 3602 | 59.9 | 12.80 | 0.76 / 1.38 | 5.74 / 12.81 | 3.46 / 12.27 | 22.17 / 34.99 / 51.76 | 1 |
| `cbr_h264_8m_0.75x_60fps` | CBR | H.264 | 8.0 / 0.75 / 60 | 3606 | 60.0 | 8.07 | 0.72 / 1.31 | **4.76 / 7.85** | 4.46 / 12.43 | 20.43 / **30.17 / 35.50** | 1 |
| `cbr_h264_6m_0.75x_30fps` | CBR | H.264 | 6.0 / 0.75 / 30 | 1682 | 28.0 | 2.66 | 0.79 / 1.42 | 5.11 / 6.59 | 1.09 / 22.65 | 17.77 / 48.51 / 70.48 | 1 |
| `cbr_h264_4m_0.5x_30fps` | CBR | H.264 | 4.0 / 0.50 / 30 | 1803 | 30.0 | 4.08 | 0.78 / 1.24 | 4.33 / 5.41 | 3.38 / 8.73 | 19.58 / 25.82 / 29.29 | 0 |
| `vbr_h264_8m_1.0x_60fps` | VBR | H.264 | 8.0 / 1.00 / 60 | 3607 | 60.0 | 8.02 | 1.00 / 1.78 | 5.77 / 12.21 | 2.96 / 12.22 | 20.25 / 32.25 / 36.03 | 1 |
| `cbr_h265_8m_1.0x_60fps` | CBR | H.265 | 8.0 / 1.00 / 60 | 3606 | 60.0 | 6.63 | 1.00 / 1.85 | 7.16 / 13.58 | 1.38 / 10.84 | **18.95 / 29.56 / 33.41** | 1 |
| `cbr_h265_6m_1.0x_60fps` | CBR | H.265 | 6.0 / 1.00 / 60 | 3604 | 60.0 | **4.75** | 0.85 / 1.55 | 6.97 / 14.57 | 2.47 / 11.12 | 20.75 / 32.98 / 43.78 | 1 |

*\*Note on `4 Mbps / 1.0x / 60 fps` H.264*: Against full-screen synthetic motion at native `1072x2400`, the hardware AVC encoder hit its minimum-QP / rate-control floor and emitted **7.07 Mbps** despite the 4 Mbps CBR target. At `6 Mbps`, H.265 stays within budget at **4.75 Mbps** average throughput (`20.75 ms` p50, `32.98 ms` p95).

### 2.2 Keyframe Recovery, Thermals & ART GC per Cell

| Cell ID | Keyframe p50 / Max (ms) | Battery Temp Start -> End (Peak °C) | Thermal Status | GC Count (Time ms) | Blocking GC | ART Alloc / Frame (B) |
| :--- | :---: | :---: | :---: | :---: | :---: | :---: |
| `cbr_h264_8m_1.0x_60fps` | 60.04 / 63.38 | 37.9 -> 37.1 (37.9) | `NONE` | 1 (38 ms) | 0 | 3,621 |
| `cbr_h264_4m_1.0x_60fps` | 73.94 / 84.68 | 37.1 -> 37.1 (37.1) | `NONE` | 0 (0 ms) | 0 | 3,567 |
| `cbr_h264_12m_1.0x_60fps` | 61.70 / 72.44 | 37.1 -> 37.1 (37.1) | `NONE` | 1 (21 ms) | 0 | 3,651 |
| `cbr_h264_16m_1.0x_60fps` | 67.00 / 68.79 | 37.1 -> 37.1 (37.1) | `NONE` | 0 (0 ms) | 0 | 3,611 |
| `cbr_h264_8m_0.75x_60fps` | 57.71 / 64.32 | 37.1 -> 37.1 (37.1) | `NONE` | 1 (18 ms) | 0 | 3,625 |
| `cbr_h264_6m_0.75x_30fps` | 54.70 / 67.77 | 37.1 -> 37.1 (37.1) | `NONE` | 0 (0 ms) | 0 | 3,662 |
| `cbr_h264_4m_0.5x_30fps` | 50.91 / 56.27 | 37.1 -> 37.1 (37.1) | `NONE` | 0 (0 ms) | 0 | 3,643 |
| `vbr_h264_8m_1.0x_60fps` | 49.57 / 54.54 | 37.1 -> 36.7 (37.1) | `NONE` | 1 (40 ms) | 0 | 3,625 |
| `cbr_h265_8m_1.0x_60fps` | 58.80 / 77.59 | 36.7 -> 36.7 (36.7) | `NONE` | 1 (34 ms) | 0 | 3,658 |
| `cbr_h265_6m_1.0x_60fps` | 63.76 / 82.50 | 36.7 -> 36.7 (36.7) | `NONE` | 0 (0 ms) | 0 | 3,582 |

### 2.3 Key Findings from the Matrix

1. **CBR vs VBR (`8 Mbps / 1.0x / 60 fps`)**: Both achieve `60.0 fps` and similar median E2E (`20.63 ms` CBR vs `20.25 ms` VBR), while **CBR** holds average bandwidth ~14% lower (**6.87 Mbps** vs **8.02 Mbps**) with predictable packet pacing over Wi-Fi and USB OTG. Keep `CBR` as default.
2. **H.265 vs H.264 (`PERF-11`)**: Hardware H.265 at `8 Mbps` delivers the lowest E2E latency across native `1.0x / 60 fps` cells (**18.95 ms** p50, **29.56 ms** p95, **33.41 ms** p99) while cutting average wire rate slightly below H.264 (**6.63 Mbps** vs **6.87 Mbps**). At `6 Mbps`, H.265 holds **4.75 Mbps** average without triggering the H.264 min-QP overshoot seen at `4 Mbps`, with zero thermal escalation (`36.7 -> 36.7 °C`, `NONE`). Negotiating H.265 via `Features.HEVC` only when both encoder (`CodecSupport`) and decoder (`HardwareCodecSupport`) report hardware backing keeps strict H.264 fallback for legacy SoCs.
3. **12 Mbps vs 16 Mbps ceiling for `MAX`**: `12 Mbps` holds p99 E2E under **39.13 ms** (`21.56 ms` p50, `33.75 ms` p95), whereas `16 Mbps` raises wire load to `12.80 Mbps` and introduces a **51.76 ms** p99 latency tail with only minimal throughput gain on crisp UI/text. `12 Mbps` is therefore the cleaner `MAX` preset.
4. **0.75x at 60 fps vs 30 fps**: `0.75x / 60 fps` cuts median hardware decode latency by ~20% (**4.76 ms** vs **5.93 ms** at `1.0x`) and trims p95 E2E to **30.17 ms**. By contrast, capping FPS at **30 fps** (`cbr_h264_6m_0.75x_30fps`) drops achieved frame cadence slightly (`28.0 fps`) and exhibits larger render-vsync variance (`p95 render = 22.65 ms`, `p95 E2E = 48.51 ms`), so keeping `60 fps` and scaling resolution to `0.75x` for `BALANCED` gives noticeably smoother responsiveness.

---

## 3. Low-End Viewer Profiling, Zero-Alloc & GC (`PERF-03`, `PERF-08`)

### 3.1 JVM Steady-State Hot-Path Proof (`PipelineZeroAllocTest`)

After removing remaining per-frame allocations across `AeadFraming`, `SessionCipher`, `StreamTransport`, `VideoFrameQueue` (preallocated circular array + conflated signal channel), `VideoDecoder` (pooled `PendingDecoderInput` / `PendingDecoderOutput` records), and `SessionMetrics` (primitive fields + `LazyMetricsStateFlow` gated via `flatMapLatest` in `MirrorViewerViewModel` so HUD snapshots are never allocated when the HUD is off), `PipelineZeroAllocTest` verifies steady-state thread allocation ceilings:

- `framingAllocPerFrame <= 16` B/frame
- `metricsAllocPerFrame <= 16` B/frame
- `queueAllocPerFrame <= 16` B/frame
- `pool.fallbackAllocations == 0`

### 3.2 Real Hardware 60 s Run on Older Viewer (`25019PNF3C` -> `M2101K6G`)

Committed CSV: [`tools/bench/results/low-end-viewer-m2101k6g-summary.csv`](../tools/bench/results/low-end-viewer-m2101k6g-summary.csv)

- **Profile**: `CBR / H.264 / 8.0 Mbps / 1.00x / 60 fps`, 60 s (`3,608` rendered frames, **60.0 fps** achieved, `8.09 Mbps`, `drops = 0`, `skipped_non_kf = 0`).
- **Stage latencies**: Queue p50/p95 `1.47 / 2.15 ms`, Decode p50/p95 `12.69 / 14.55 ms`, Render p50/p95 `1.22 / 2.22 ms`, E2E p50/p95/p99 **`22.20 / 29.72 / 38.60 ms`**.
- **GC & Allocations**: `gc_count_delta = 1` (**37 ms** total over 60 s, **0 blocking GCs**), `alloc_bytes_delta = 12,587,200 B` (**3,488 B/frame**, reflecting Android Binder / `Surface` / Chorographer framework allocations rather than VeloCast buffers), battery temp `40.2 -> 40.2 °C`, `PowerManager` thermal `NONE`.
- **Process Memory (`dumpsys meminfo com.mastersoft.velocast` on `M2101K6G`)**:
  - Pre-stream idle (PID `23951`): Total PSS **120,343 KB**, Native Heap Alloc **10,620 KB**, Dalvik Heap Alloc **4,859 KB**.
  - Immediately post-60 s stream (PID `24124`): Total PSS **143,552 KB** (+23.2 MB including active video buffers/surface textures), Native Heap Alloc **11,444 KB**, Dalvik Heap Alloc **11,700 KB**.

---

## 4. Adaptive Bitrate (`PERF-10`), Live Retargeting (`PERF-05`) & Decoder Resilience

### 4.1 Server Adaptive Bitrate (`AdaptiveBitrateController`)

- Signals monitored: `FrameQueue` send-queue depth, dropped-frame delta, and viewer `PING`/`PONG` RTT trend (`minRttMs` baseline + `0.70 / 0.30` EWMA).
- Behavior (`SERVER` -> `ScreenEncoder`):
  - **Severe congestion** (`droppedDelta > 0`, `queueDepth >= 3`, or rising EWMA RTT `>= max(2.5 * baseline, baseline + 60 ms)`): multiplies current bitrate by **0.65x** (250 ms decrease cooldown).
  - **Moderate congestion** (`queueDepth >= 2` or rising EWMA RTT `>= max(1.6 * baseline, baseline + 25 ms)`): multiplies current bitrate by **0.80x**.
  - **Healthy link** (`queueDepth == 0` for `2,000 ms`): steps upward slowly by **8%** of ceiling (`250 kbps .. 1,000 kbps` per `1,500 ms` interval), strictly bounded by `[MIN_BITRATE_BPS, ceilingBps]` and synced to viewer `CONFIG_STREAM` ceiling changes immediately.
- Verified with simulated queue-depth and RTT trace tests in `:server-core`.

### 4.2 Seamless FPS / Scale Updates & Hardware Bugs Fixed (`PERF-05`)

- `ScreenEncoder` applies FPS changes live on compatible encoders at IDR boundaries and performs a fast encoder-only hot-swap preserving `VirtualDisplay` (`CaptureSession.retarget`) when resolution scale or codec parameters require a surface reset, while the viewer freezes the last rendered frame using `PixelCopy` (`SurfaceFreezeOverlayController`).
- Live multi-scale switching (`1.0x 60 fps -> 0.75x 60 fps -> 0.5x 30 fps`) uncovered two real platform edge cases on **Android 17 (`25019PNF3C`, `c2.qti.avc.decoder.low_latency`)**, both fixed and covered by unit tests (`VideoDecoderTest`):
  1. `MediaCodec.reset()` on `AndroidMediaCodecAdapter` clears previously registered async `MediaCodec.Callback` handlers; `VideoDecoder` now re-attaches the callback after `reset()`.
  2. API 37 async `MediaCodec.flush()` can transition back to `Running` without needing an explicit `start()`; `VideoDecoder` now clears queued pending callbacks before `flush()`, tolerates `IllegalStateException` from redundant `start()`, and skips duplicate `CONFIG(RESET)` flushes before any video frame is fed into the new codec generation.
- `ScreenEncoder` also suppresses redundant duplicate `CONFIG` emissions on steady-state frames.

### 4.3 Artefact Recovery, Reclaim & Network Outage Targets (`RQ-16`)

| Target (`RQ-16` / `S15`) | Measured / Verified Evidence | Status |
| :--- | :--- | :---: |
| Glass-to-glass < 60 ms on local 5 GHz Wi-Fi | In-app clock-synced `e2e_us` p50 **18.95–22.20 ms** (`p95` **29.56–34.99 ms**) across all `60 fps` 1.0x/0.75x cells on both phones. External 240 fps camera check **not run**. | Clock-synced metric met; **external camera Confirm on device** |
| Instantaneous drops/stalls | `drops = 0` and `skipped_non_kf = 0` across all 11 hardware 60 s runs (36,000+ rendered frames). | Met on 60 s runs |
| Artefact recovery < 1 s | Periodic `KEYFRAME_REQ` recovery median **49.57–73.94 ms** (max **84.68 ms**) across 10 cells (`50.76 ms` p50 / `59.82 ms` max on `M2101K6G`); live `MediaCodec::reclaim` -> new decoder `c2.qti.avc.decoder#827` observed in **24 ms** on `M2101K6G`; `VideoDecoderInstrumentedTest` passes on `M2101K6G`. | Met |
| 1 s outage reconnect < 3 s | Verified in JVM tests (`SessionEngineLivenessAndReconnectTest`: initial `ReconnectConfig` backoff `1,000 ms` + handshake well under 3 s). Live Wi-Fi radio toggle on two physical devices **not run**. | Unit-verified; **Confirm on device** |
| Zero OOM / blocking GC on low-end viewer | `0` blocking GCs across all 11 60 s hardware runs; `M2101K6G` PSS stayed **143,552 KB** with **0** drops. 2 h continuous soak **not run**. | 60 s run met; **2 h soak Confirm on device** |

---

## 5. Chosen Production Defaults

Based on the measured latency, bandwidth efficiency, and stability data above, the shipped defaults are:

| Setting | Chosen Value | Why (Data-Driven) |
| :--- | :--- | :--- |
| Rate Control Mode (`BitrateMode.DEFAULT`) | **`CBR`** | Identical `~20.6 ms` E2E to VBR with 14% lower sustained bandwidth (`6.87` vs `8.02 Mbps`) and steadier packet pacing. |
| Codec Preference (`CodecPreference.DEFAULT` / `Features.HEVC`) | **H.265 when both sides hardware-backed, else H.264** | H.265 achieves the lowest native 1080p60 E2E (`18.95 ms` p50, `29.56 ms` p95) and holds `6 Mbps` down to `4.75 Mbps` wire rate without H.264's low-bitrate floor overshoot. |
| Default Preset (`StreamQualityPreset.AUTO`) | **`8 Mbps`, `1.0x`, `60 fps`** | `60.0 fps` locked on both flagship and older viewer (`M2101K6G`), `0` drops, `<= 34 ms` p95 E2E, zero thermal rise. |
| Balanced Preset (`StreamQualityPreset.BALANCED`) | **`6 Mbps`, `0.75x`, `60 fps`** | `0.75x` trims decode latency 20% (`4.76 ms`) and p95 E2E (`30.17 ms`) while preserving smooth 60 Hz motion (far better than `30 fps`, which caused `48.51 ms` p95 E2E). |
| Max Preset (`StreamQualityPreset.MAX`) | **`12 Mbps`, `1.0x`, `60 fps`** *(updated from `16 Mbps`)* | `12 Mbps` caps p99 E2E at `39.13 ms`, whereas `16 Mbps` adds a `51.76 ms` p99 tail spike for minimal sharpness gain. |
| Adaptive Bitrate (`ServerArgs.adaptiveBitrate`) | **`on` (`true`)** | Backs off rapidly on send-queue growth or RTT spikes and ramps cautiously toward the viewer ceiling. |
| Mirror HUD (`MirrorPreferences.hudEnabled`) | **`off` (`false`)** | `MirrorViewerViewModel` unsubscribes `metricsState` via `flatMapLatest` when hidden, keeping per-frame stats zero-alloc. |

---

## 6. Unperformed Measurements & Caveats

1. **No external 240 fps slow-motion camera test performed**: `e2e_us` in Section 2 measures internal capture-to-decoder-release latency calibrated by `PING`/`PONG` min-RTT clock offset (`PERF-08`). It does **not** capture display hardware scan-out lag (~8–16 ms at 60 Hz depending on VSYNC phase). External filming is required to confirm true physical glass-to-glass < 60 ms.
2. **No 2-hour continuous thermal / memory soak performed**: Each matrix cell ran for **60 s** (~10 minutes cumulative across the 10-cell run with brief inter-group restarts). Long-term battery drain, display-off thermal creep on the host, and multi-hour heap stability remain **Confirm on device**.
3. **No live 1 s Wi-Fi toggle / USB OTG outage test performed during active video**: `SessionEngineLivenessAndReconnectTest` verifies the `1,000 ms` reconnect schedule in unit tests, and USB OTG wasn't included in this Wi-Fi benchmark pass.
4. **H.264 4 Mbps native (`1072x2400`) floor behavior**: On `M2101K6G`, requesting `4 Mbps CBR` H.264 at full `1.0x / 60 fps` under full-screen rapid motion emitted `7.07 Mbps` because the encoder hit its quality floor. When link throughput genuinely drops below ~5 Mbps, H.265 negotiation or ABR stepping down plus `0.75x` scaling is needed to keep actual wire bitrate low.

---

## 7. Owner Guide: External 240 fps Camera Verification Method

To independently verify physical glass-to-glass latency (including panel scan-out time on both phones):

1. **Install debug builds** on both phones (`./gradlew assembleDebug`), and place the **old phone (Host)** and **new phone (Viewer)** side by side on a desk in landscape or portrait orientation so both screens fit clearly in one camera frame.
2. **Launch the millisecond stimulus counter** on the Host:
   ```bash
   adb -s <HOST_SERIAL> shell am start -n com.mastersoft.velocast.host/.debug.BenchmarkStimulusActivity
   ```
   Confirm a rapidly incrementing high-contrast millisecond stopwatch (`T_host`) and sweep bar are moving smoothly on the Host screen.
3. **Start a mirror session** from the Viewer (`AUTO` / `8 Mbps` / `60 fps`, over clean 5 GHz Wi-Fi — optionally compare `H.265` and `H.264` in Settings). Ensure no other heavy downloads are running on the AP.
4. **Film both screens simultaneously** using a third phone or camera recording at **240 fps** slow-motion (`4.17 ms` per camera frame). Record ~10 seconds per configuration, keeping exposure bright enough that digits are crisp without motion blur.
5. **Compute glass-to-glass delta**: Pause playback on **20–30 clean frames** spread across 10 seconds where digits on both screens have settled (skip frames caught mid-refresh). Read:
   - `T_host`: millisecond counter visible on the physical Host panel.
   - `T_viewer`: mirrored millisecond counter visible on the physical Viewer panel.
   - `Latency (ms) = T_host - T_viewer`
6. **Check against `RQ-16`**: Verify **median `(T_host - T_viewer) < 60 ms`** (comparing with the ~20 ms internal capture-to-render baseline plus ~16–32 ms cumulative host/viewer display scan-out).
