# Streaming download bandwidth: measurements and conclusions

Device: `192.168.2.127:33445` (arm64-v8a, Android 16, 11.4 GB RAM).
Item used for every run: Workshop `3423261668` (read cursor advances ~14 MB/s, so the video itself is
roughly 112 Mbps).
Link: Wi-Fi 5 GHz, 1080 Mbps, RSSI -42 dBm. The link is not the limit in any run below.

Measurement method: `/proc/net/dev` `wlan0` receive counter sampled every 0.5 s on the device, plus the
app's own `area=sdk_stream` telemetry (`fetch_started_delta`, `fetch_us_delta`, `decode_us_delta`,
`foreground_waits_delta`, `cached`, `target`). Peak is the highest 0.5 s window; mean is over ~60 s.

## Results

| Build | Change | Peak | Mean | Notes |
| --- | --- | --- | --- | --- |
| 0.9.15 | memory cache 32 → 64 MiB (SDK window ceiling) | 40.8 MB/s | 16.0 MB/s | window pinned at 63.9/64 MiB |
| 0.9.16 | SDK `BASE_SPECULATIVE_WORKERS` 8 → 16 | **53.5 MB/s** | 15.2 MB/s | +31% peak, zero fetch failures, zero foreground waits |
| experiment | workers 24 + `MAX_FETCHES_PER_TASK` 24 | not shipped | — | fixture flakiness, see below |

Baseline before any change was 40.5 MB/s peak / 15.7 MB/s mean (8 workers, 32 MiB cache).

## What the telemetry says

- The window is always full (`cached` ≈ `target`), so the pipeline is demand-limited in steady state, not
  bandwidth-limited: average in-flight fetches were only ~1.5–2.4.
- Peaks happen when the window frees space and many workers fire at once, so **peak scales with worker
  count**, not with cache size. Doubling the cache moved the peak by 0.3 MB/s; doubling the workers moved
  it by 12.7 MB/s.
- `decode_us_delta` stays around 1.0–1.4 s per second of wall time, i.e. one core is nearly saturated on
  decode. That caps sustained throughput independently of the network.
- The video consumes ~14 MB/s, so any "sustained 30 MB/s" needs the window to keep growing: 64 MiB covers
  about 4.5 s, 30 s would need ~900 MB. That is a memory/disk design question, not a tuning one.

## Conclusion for the 60 MB/s peak target

16 workers reach 53.5 MB/s. The remaining gap is bounded by per-chunk latency and the per-task fetch cap
(`MAX_FETCHES_PER_TASK`), which was 16 in the shipped build.

Raising workers to 24 together with the per-task cap to 24 was tried and reverted: `online_preview_behavior`
failed (`peak=12` and `peak=22` on different runs) because its fixture only carries 24 chunks, so the test
cannot exercise that concurrency. Shipping it would have required rewriting the fixture, and the measured
result was not established.

Next levers, in order of expected value:

1. Rewrite the prefetch fixture with enough chunks, then retry 24 workers + per-task 24. Expected peak
   60–70 MB/s if the CDN sustains ~4 MB/s per connection.
2. Allow the 32-worker mode while the cache is below its target (not only on rebuffer). This raises the
   refill burst without changing steady-state behaviour.
3. Investigate per-chunk latency: chunk size comes from the manifest, and a 1 MiB chunk over ~180 ms is
   what caps a worker at ~5.5 MB/s.
4. For sustained 30 MB/s, add a disk-backed window; RAM cannot hold the ~900 MB a 30 s lookahead needs at
   this bitrate.

## Burst while filling (the metric that matters)

The question is not the session-wide mean but how fast a refill can go when the player actually needs data.
Measured with 0.2 s windows, counting a window as "filling" when it exceeds 10 MB/s:

| Build | Workers | Peak | Filling p90 | Filling mean |
| --- | --- | --- | --- | --- |
| 0.9.16 | 16 (per-task cap 16) | 53.5 MB/s | — | — |
| 0.9.17 | 32 (per-task cap 32) | **85.5 MB/s** | 42.2 | 22.6 |
| 0.9.17 rerun | 32 | 76.4 MB/s | 49.0 | 22.0 |

Reference: the Steam client on the same network logged 610 Mbps peak (76 MB/s) and 570 Mbps p90 (71 MB/s),
so the link itself can carry this.

The peak now clears the 60 MB/s target in both runs. The filling *mean* stays near 22 because a 64 MiB
window fills in well under a second at these rates and the pipeline then falls back to playback rate; the
window is deliberately not enlarged (that only widens the lookahead, it does not raise burst speed).

Remaining levers for burst, if the mean during filling should also exceed 30:

1. Keep all 32 workers busy for the whole refill instead of letting the window size throttle admission.
2. Check whether `decode_us_delta` (~1.0–1.4 s per wall second) becomes the limiter once the network stops
   being one.
3. Per-connection throughput: at 32 workers and 85 MB/s the average worker carries ~2.7 MB/s, so a chunk is
   around 180 ms end to end.

## Reproducing a run

```
adb shell am force-stop com.wallhub.android
adb shell am start -a android.intent.action.VIEW -d "wallhub://workshop/3423261668"
# wait for the detail page, then tap the play control (720,1393 on this device)
adb shell 'i=0; while [ $i -lt 120 ]; do echo $(cut -d" " -f1 /proc/uptime) $(grep wlan0 /proc/net/dev | tr -s " " | cut -d" " -f3); sleep 0.5; i=$((i+1)); done'
adb logcat -d -s WallHubWorkshop WallHubStreamTelemetry
```

Keep the display awake and the app in the foreground; a backgrounded player stops the prefetcher and the
numbers collapse to the playback rate.
