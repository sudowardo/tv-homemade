# JVC (Changhong/Homwee) AI PONT

| | |
|---|---|
| Brand / maker | JVC, built by Changhong (Homwee firmware) |
| Android | Android TV 11 (SDK 30), `RTO2.230416.001` |
| RAM | 1.5 GB (about 1.38 GB usable), `ro.config.low_ram=true` |
| Live TV app | `com.mediatek.wwtv.tvcenter`, tuner input `TunerInputService/HW0` |
| Stock launcher | `com.google.android.tvlauncher` (Android TV, not Google TV) |

## Results

Measured with `dumpsys meminfo`:

| | Launcher RAM | MemAvailable / Free |
|---|---|---|
| Stock | ~190 MB | ~390 MB at home |
| tv-homemade + initial debloat | ~35–65 MB (up to 72 MB) | ~430–500 MB at home |
| tv-homemade (optimized) + [debloat.txt](debloat.txt) + [background-restrict.txt](background-restrict.txt) | ~24 MB foreground / **~19 MB** background (`0 KB` graphics) | ~190 MB available even with Max (`253 MB`) or Apple TV (`142 MB`) active |

## Notes

- **Keep** `com.mediatek.wwtv.tvcenter` (Live TV and HDMI inputs), `com.homwee.synckey` (remote keys),
  `com.homwee.dmt.upgrade` (local firmware updates), `com.homwee.factory`, and the Play Store.
- **Keep** `com.google.android.tts` even with TalkBack and the Assistant disabled: the Live TV app
  binds to it while you watch.
- **Background restrictions & Doze system whitelist** ([background-restrict.txt](background-restrict.txt)):
  `com.netflix.ninja` is hardcoded in the Android TV system power whitelist (`cmd deviceidle sys-whitelist`),
  so its `BootCompleteReceiver` starts `NetflixService` (`REFRESH_RECO_ROW`) on every boot and keeps
  ~100–153 MB PSS resident in `B Services` even when unused, starving Apple TV and Max.
  `tools/disable.ps1` removes restricted packages from `sys-whitelist` and sets `RUN_IN_BACKGROUND` /
  `RUN_ANY_IN_BACKGROUND` to `ignore` (fully reversed by `tools/restore.ps1`).
- **Chromecast built-in** (`com.google.android.apps.mediashell`, ~15–33 MB in `Visible`/`Perceptible`)
  and `com.google.android.backdrop` (Ambient Mode screensaver, up to 92 MB with WebView) are listed
  in [debloat.txt](debloat.txt); remove `mediashell` from the list if you cast from phones.
- **Wi-Fi 2.4 GHz & `MT7668` throughput limit**: even though the TV uses a MediaTek `MT7668` USB
  module (`wlan_mt7668_usb`), this ROM exposes only 2.4 GHz (`wificond` reports empty 5 GHz lists
  under country code `PE`, and `/vendor/firmware/wifi.cfg` sets `Sta2gBw 0`). On Wi-Fi 6 routers
  with `802.11ax` and `40 MHz` enabled on 2.4 GHz (tested with a Huawei WiFi AX3), 1400-byte frames
  to the gateway suffered ~124 ms average RTT (peaks to 240 ms). Switching the router's 2.4 GHz band
  to **`802.11b/g/n`** with **`20 MHz`** dropped idle 1400-byte RTT to **`3.3 ms`** (`117–130 Mbps`
  PHY link). However, sustained raw TCP download into the TV over 2.4 GHz still capped at
  **`~2.16 Mbps`** (`5.33 Mbps` upload) with heavy TCP RX reordering (`TCPOFOQueue`), while another
  client on the same 2.4 GHz channel measured `21.5 Mbps`. Use Ethernet (`eth0`) or an external 4K
  streaming box over HDMI for sustained high-bitrate 4K streaming.
- **Private DNS (DoT) over adb**: Android TV 11 supports Private DNS without setting a static IP:
  `settings put global private_dns_mode hostname` + `settings put global private_dns_specifier one.one.one.one`
  (undo with `private_dns_mode opportunistic` and deleting `private_dns_specifier`).
- **Per-app playback ceilings** (measured in `SurfaceFlinger`):
  - **YouTube**: accepts real `3840x2160` HDR (`BT2020`, `OMX.MS.VP9.Decoder`), but 4K playback
    stalls and drops frames due to the `~2.3 Mbps` Wi-Fi RX ceiling and VP9 decode latency (`1080p`
    is the practical ceiling over Wi-Fi).
  - **Max (Platinum plan)**: plays smoothly at `1920x960` (`1080p` HEVC
    `OMX.MS.HEVC.Decoder.secure` + Dolby audio); the firmware only advertises `1920x1080` in Android
    display modes.
  - **Apple TV+**: on this 2021 MediaTek firmware (`OEMCrypto Apr 2021`), logs
    `GetCurrentSRMVersion result=42` and `OMX.MS.DOLBY_VISION.Decoder.secure` `BadParameter`, capping
    its video surface around `1048x568` SDR (`BT709`) even over Fastly CDN.
- **Bluetooth**: disabling Bluetooth did not change the `~2.1 Mbps` Wi-Fi RX ceiling (`2.0` vs
  `2.1 Mbps`), though `com.android.bluetooth` was observed crash-looping periodically when idle with
  no bonded devices.
- **Play Store auto-updates**: disabling automatic app updates inside the Play Store UI avoids
  background `com.android.vending` + `dex2oat` spikes (~50–100 MB PSS and heavy eMMC I/O).
- "Lost RAM" in `dumpsys meminfo` is video hardware memory: about 160 MB at home and 400 MB while
  watching live TV or DRM video. It is not a leak and cannot be reclaimed.
- Opening "TV en vivo" with a plain launch intent resumes whatever source was last used (often an
  HDMI port). The launcher opens the tuner input explicitly instead.
- Screenshots come out black while DRM video (Netflix, DGO, ...) is playing.
