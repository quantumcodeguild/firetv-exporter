# FireTV Prometheus Exporter (Headless)

A sideloadable, **headless** Android / Amazon Fire TV OS service (`com.quantumcodeguild.firetvexporter`) that turns a Fire TV Stick or Fire TV Cube into a persistent, LAN-discoverable Prometheus metrics exporter without requiring root access or any TV launcher UI.

## Features

- **Headless & Persistent**: No TV launcher icon or activity. Runs as a `START_STICKY` foreground service (`ExporterService`) with `android:stopWithTask="false"`, partial `WakeLock`, and high-performance `WifiLock`.
- **Automatic Boot Startup**: Starts automatically on `BOOT_COMPLETED`, `LOCKED_BOOT_COMPLETED`, `QUICKBOOT_POWERON`, and `MY_PACKAGE_REPLACED` when `startOnBoot=true` (enabled by default).
- **OS-Kill Recovery & Watchdog**: Automatically schedules an `AlarmManager` restart (`RestartReceiver`) on unexpected termination (`onDestroy` / `onTaskRemoved`) plus a persistent 15-minute `JobScheduler` watchdog (`WatchdogJobService`) that restarts the exporter if Fire OS kills it.
- **Built-in HTTP Server**: `java.net.ServerSocket` on port `9100` (configurable) serving:
  - `GET /metrics` — Prometheus text exposition (`0.0.4`), optional `?collector=cpu,memory` filter and `?force=true`.
  - `GET /http_sd` (alias `/sd`) — Prometheus HTTP Service Discovery JSON array reflecting the live LAN IP.
  - `GET /healthz` — `200 ok\n` health probe (exempt from bearer auth).
  - `GET /version` — JSON build/runtime/uptime metadata.
  - `GET /` — HTML status page with device metadata and copyable Prometheus config.
- **Discovery**: mDNS / DNS-SD advertisement (`_firetv-exporter._tcp.local.` and `_prometheus-http._tcp.local.`) using JmDNS + `WifiManager.MulticastLock`.
- **Graceful Degradation**: `/proc` and `/sys` reads are bounded and sandbox-safe; collector failures never fail `/metrics` and are tracked via `firetv_collector_errors_total`.

## Build & Install Quickstart

Build with the Gradle wrapper (JVM 17, Android SDK 34):

```bash
chmod +x gradlew
./gradlew testDebugUnitTest lintDebug assembleDebug assembleRelease assembleAndroidTest
```

### APK Variants

Gradle and GitHub Releases produce three APKs (using `appVersion` from `gradle.properties`, e.g. `1.0.0`):

| APK | Path | Purpose |
| --- | --- | --- |
| **Debug** | `app/build/outputs/apk/debug/firetv-exporter-<version>-debug.apk` | Signed automatically with Android's debug keystore (`debuggable = true`). Ready for immediate sideloading via `adb install`, attaching a debugger, or running instrumentation tests against. |
| **Release** | `app/build/outputs/apk/release/firetv-exporter-<version>-release.apk` | Non-debuggable build (`debuggable = false`) for long-term deployment. Signed when `KEYSTORE_FILE`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, and `KEY_PASSWORD` are set (or the corresponding GitHub Secrets in CI); otherwise copied from `*-release-unsigned.apk` and **must be signed before Fire TV / Android will install it**. |
| **AndroidTest** | `app/build/outputs/apk/androidTest/debug/firetv-exporter-<version>-debug-androidTest.apk` | Instrumentation test suite (`ExporterInstrumentationTest`). Not installed for normal exporter use; runs on-device tests alongside `firetv-exporter-<version>-debug.apk`. |

> **Switching between Debug and Release:** Both variants share the same application ID (`com.quantumcodeguild.firetvexporter`) but use different signing keys. Uninstall the existing app (`adb uninstall com.quantumcodeguild.firetvexporter`) before switching between a debug build and a signed release build.

To run the instrumentation tests on a connected Fire TV / Android device or emulator:

```bash
adb install -r app/build/outputs/apk/debug/firetv-exporter-<version>-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/firetv-exporter-<version>-debug-androidTest.apk
adb shell am instrument -w com.quantumcodeguild.firetvexporter.test/androidx.test.runner.AndroidJUnitRunner
```

### Sideloading & Starting on Fire TV (Headless)

1. Enable **ADB Debugging** and **Apps from Unknown Sources** on your Fire TV under *Settings → My Fire TV → Developer Options*.
2. Connect, install, whitelist from Doze, and start the headless service once via `adb` (Android requires an explicit component start once after initial sideload to move the package out of the initial stopped state so boot/watchdog receivers activate):

```bash
adb connect <firetv-ip>:5555
adb install -r app/build/outputs/apk/debug/firetv-exporter-<version>-debug.apk

# Recommended: exempt from Doze / App Standby so Fire OS does not throttle or kill it
adb shell dumpsys deviceidle whitelist +com.quantumcodeguild.firetvexporter

# Start the headless foreground service immediately (Fire OS 7/8, API 26+)
adb shell am start-foreground-service -n com.quantumcodeguild.firetvexporter/.service.ExporterService -a com.quantumcodeguild.firetvexporter.action.START
```

After this first start, the exporter will auto-start on every reboot and auto-restart if Fire OS terminates it.

3. Verify endpoints from your workstation:

```bash
curl http://<firetv-ip>:9100/healthz
curl http://<firetv-ip>:9100/http_sd
curl http://<firetv-ip>:9100/metrics
```

To restart or stop the headless service manually via ADB:

```bash
adb shell am start-foreground-service -n com.quantumcodeguild.firetvexporter/.service.ExporterService -a com.quantumcodeguild.firetvexporter.action.RESTART
adb shell am start-foreground-service -n com.quantumcodeguild.firetvexporter/.service.ExporterService -a com.quantumcodeguild.firetvexporter.action.STOP
```

## Prometheus Discovery & Scrape Configuration

### Option A: HTTP Service Discovery (`http_sd_configs`)

```yaml
scrape_configs:
  - job_name: firetv
    http_sd_configs:
      - url: http://<device-hostname-or-ip>:9100/http_sd
    relabel_configs:
      - source_labels: [__address__]
        target_label: instance
```

### Option B: mDNS + `file_sd_configs`

Run `scripts/discover.sh` (using `avahi-browse` or `dns-sd` for `_firetv-exporter._tcp`) to write a `file_sd` JSON file, then configure Prometheus:

```yaml
scrape_configs:
  - job_name: firetv
    file_sd_configs:
      - files:
          - /etc/prometheus/firetv_targets.json
```

## Configuration (`exporter.properties`)

Because the app runs headlessly, configure it by pushing `exporter.properties` to external app storage (loaded on every service start/restart; takes precedence over `SharedPreferences` and `Defaults`):

`/sdcard/Android/data/com.quantumcodeguild.firetvexporter/files/exporter.properties`

```bash
adb push exporter.properties.sample /sdcard/Android/data/com.quantumcodeguild.firetvexporter/files/exporter.properties
adb shell am start-foreground-service -n com.quantumcodeguild.firetvexporter/.service.ExporterService -a com.quantumcodeguild.firetvexporter.action.RESTART
```

## Metric Highlights

- **CPU**: `firetv_cpu_seconds_total{core,mode}`, `firetv_cpu_cores`, `firetv_cpu_frequency_khz{core}`, `firetv_load1`, `firetv_load5`, `firetv_load15`
- **Thermal**: `firetv_temperature_celsius{zone,type}`, `firetv_thermal_throttling_state`, `firetv_thermal_available`
- **Memory**: `firetv_memory_bytes{type}`, `firetv_memory_available_bytes`, `firetv_memory_threshold_bytes`, `firetv_memory_low`, `firetv_process_memory_bytes{type}`
- **Storage**: `firetv_storage_bytes{mount,type}`, `firetv_storage_files{mount,type}`
- **Network**: `firetv_network_receive_bytes_total{iface}`, `firetv_network_transmit_bytes_total{iface}`, `firetv_network_wifi_signal_dbm`, `firetv_network_connected{type}`
- **Display / HDMI**: `firetv_display_width_pixels`, `firetv_display_height_pixels`, `firetv_display_refresh_rate_hz`, `firetv_display_density_dpi`, `firetv_hdmi_connected`
- **Device Info & Uptime**: `firetv_info{...}`, `firetv_uptime_seconds`, `firetv_boot_time_seconds`
- **Apps & Processes**: `firetv_apps_installed_total`, `firetv_apps_by_installer{installer}`, `firetv_app_info{...}`, `firetv_process_listing_supported`, `firetv_process_info{process,importance}`
- **Exporter Self-Metrics**: `firetv_exporter_info`, `firetv_exporter_uptime_seconds`, `firetv_scrape_duration_seconds`, `firetv_scrape_requests_total{code}`, `firetv_collector_duration_seconds{collector}`, `firetv_collector_last_success_seconds{collector}`, `firetv_collector_errors_total{collector}`

## Security & Permissions

- **Cleartext HTTP (`0.0.0.0:9100`)**: Metrics are served over plaintext HTTP on the local network for Prometheus compatibility. Run on a trusted LAN/VLAN and configure `authToken` (`Authorization: Bearer <token>`) when needed.
- **Permissions**:
  - `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `CHANGE_WIFI_MULTICAST_STATE`: HTTP server, LAN IP/RSSI lookup, and mDNS multicast lock.
  - `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `WAKE_LOCK`, `POST_NOTIFICATIONS`: Keep the exporter alive with the TV screen off and show status notification.
  - `RECEIVE_BOOT_COMPLETED`: Auto-start exporter on reboot and persist the `JobScheduler` watchdog.
  - `QUERY_ALL_PACKAGES`: Inventory installed packages and versions on Android 11+ (Fire OS 8+).
