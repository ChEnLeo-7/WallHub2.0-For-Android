<div align="center">
  <img src="app/src/main/res/drawable-nodpi/wallhub_logo.png" width="112" height="112" alt="WallHub for Android Logo">
  <h1>WallHub for Android</h1>
  <p><strong>Explore, play, download, and import Wallpaper Engine Workshop content on Android.</strong></p>
  <p>
    <a href="README.md">简体中文</a> ·
    <a href="#-quick-start">Quick start</a> ·
    <a href="#-basic-usage">Basic usage</a> ·
    <a href="https://github.com/ChEnLeo-7/WallHub2.0-For-Android/releases/latest">Latest release</a> ·
    <a href="https://github.com/ChEnLeo-7/WallHub2.0-For-Android/issues">Report an issue</a>
  </p>
  <p>
    <a href="https://github.com/ChEnLeo-7/WallHub2.0-For-Android/stargazers"><img src="https://img.shields.io/github/stars/ChEnLeo-7/WallHub2.0-For-Android?style=flat-square&amp;label=%E2%AD%90%20Stars" alt="⭐ GitHub Stars"></a>
    <a href="https://github.com/ChEnLeo-7/WallHub2.0-For-Android/releases/latest"><img src="https://img.shields.io/github/v/release/ChEnLeo-7/WallHub2.0-For-Android?display_name=tag&style=flat-square" alt="Latest release"></a>
    <a href="LICENSE"><img src="https://img.shields.io/badge/license-AGPL--3.0--only-blue?style=flat-square" alt="License: AGPL-3.0-only"></a>
  </p>
</div>

WallHub for Android is an independent native Android client for browsing and managing Wallpaper Engine Workshop content on your phone. No PC or extra service is needed to stream video wallpapers, convert and import compatible items, or access Steam directly on supported mainland China networks.

**📱 Native Android app** · **▶️ Stream video without downloading** · **📦 Convert PKG to MPKG** · **🌐 Direct Steam access in China**

> [!CAUTION]
> **Warning: This project is currently promoted only on Bilibili and GitHub.** If you find it through other channels, **make sure the download source is GitHub or the [mirror download site](https://pan.nxdyy.cn/) provided by nxdyy** — otherwise third-party sources (not provided by me) **may carry risks of tampered binaries and account theft!**

> [!NOTE]
> WallHub is unofficial and is not affiliated with, authorized by, or endorsed by Valve, Steam, the Wallpaper Engine team, or Workshop creators.

## ✨ Highlights

| Capability | What it does |
| :--- | :--- |
| **▶️ Video streaming** | Play supported video wallpapers online without downloading them first. |
| **📦 Convert and import** | Convert scene or video items from PKG to MPKG, then import them into the official Wallpaper Engine Android client. |
| **🌐 Direct Steam access in China** | Supports direct Steam access on mainland China networks without proxy configuration; availability depends on local network conditions. |
| **🔎 Workshop browsing** | Search, filter, and view item details, previews, and comments. |
| **⭐ Steam library** | Sign in to view and manage your subscriptions and favorites. |
| **📂 Local management** | Organize downloaded wallpapers, with options to favorite, share, and delete them. |

## 🚀 Quick Start

### 📲 Install the app

1. Open [GitHub Releases](https://github.com/ChEnLeo-7/WallHub2.0-For-Android/releases/latest) and download the latest `arm64-v8a` APK. If GitHub is hard to reach, the same release is mirrored on nxdyy's [private download site](https://pan.nxdyy.cn/WallHub%20for%20Android).
2. Install the APK on your Android device. If prompted, allow this source to install apps for this installation.
3. Open WallHub and browse the Workshop. Sign in to Steam to access your personal subscriptions and favorites.

Requires Android 8.0 or newer. Workshop browsing and Steam account features require a network connection to Steam services.

> [!TIP]
> Releases include the APK's SHA-256 checksum. Verify the downloaded file against the value on the release page, and install APKs only from sources you trust. If an update reports a signature mismatch, do not install over the existing app. Uninstalling the old version may delete its data.

### 📦 Import into Wallpaper Engine

Download and convert a compatible scene or video item in WallHub to create an MPKG file, then choose Import. The official Wallpaper Engine Android client must already be installed. Import and playback compatibility depends on each item's content.

## 🧭 Basic Usage

1. Search or filter Workshop items from the home screen, then open an item to view its preview and details.
2. Try online playback for video items, or download them for local use.
3. To use a scene or video item in the official client, download it, convert it to MPKG, and import it.
4. Sign in to Steam to view subscriptions and favorites and manage items.

> [!IMPORTANT]
> To download wallpapers successfully with WallHub for Android, the following conditions must be met:
> 1. You are signed in to a Steam account that owns Wallpaper Engine.
> 2. Your network can reach Steam.

## 🛠️ Build from Source

Install Android Studio, JDK 17 or newer, Android SDK Platform 36, and Build Tools 35.0.0.

```bash
./gradlew :app:assembleDebug
```

On Windows:

```powershell
./gradlew.bat :app:assembleDebug
```

The Debug APK is generated at `app/build/outputs/apk/debug/app-debug.apk`. The app is built with Kotlin and Jetpack Compose;

Release process, artifact naming and release-note rules are documented in [RELEASING.md](RELEASING.md). primary application code is under `app/src/main/kotlin`.

## ❓ FAQ

<details>
<summary>Why does Android say the app is incompatible?</summary>

GitHub Releases provide an `arm64-v8a` APK for most modern Android phones and tablets. Android 8.0 or newer is required.

</details>

<details>
<summary>Why can't I install over the existing app?</summary>

Android only allows an APK to update an existing app when both use the same signing certificate. Verify the APK source if the signatures differ. Uninstalling the old version before installing the new one will delete its app data.

</details>

<details>
<summary>Why won't an item play or import?</summary>

Workshop items use different formats and assets. Check your network connection. MPKG import also requires the official Wallpaper Engine Android client, and some items may not be compatible with mobile devices.

</details>

<details>
<summary>Where can I report a problem?</summary>

Check existing [GitHub Issues](https://github.com/ChEnLeo-7/WallHub2.0-For-Android/issues) first. Include your Android version, WallHub version, and reproduction steps. Do not include passwords, cookies, tokens, or other account credentials.

</details>

## 🙏 Acknowledgements and Inspiration

We thank the following projects and their maintainers. They provide implementation references or foundational components for WallHub's Steam networking, Workshop content handling, Android UI components, and Material 3 interface.

| Project | Description |
| :--- | :--- |
| [SteamKit](https://github.com/SteamRE/SteamKit) | Reference for Steam network protocols and service interactions. |
| [DepotDownloader](https://github.com/SteamRE/DepotDownloader) | Reference for Steam depot manifests and content download flows. |
| [kSteam](https://github.com/iTaysonLab/kSteam) | Reference for Kotlin Steam clients, authentication flows, and asynchronous architecture. |
| [SteamHelper-rs](https://github.com/saskenuba/SteamHelper-rs) | Reference for Rust Steam networking, protocol types, and API wrappers. |
| [material-3-skill](https://github.com/hamen/material-3-skill) | Design reference for Material 3 and Jetpack Compose implementations. |
| [Steam-Content-SDK](https://github.com/ChEnLeo-7/Steam-Content-SDK) | Embeddable Steam content SDK (preview): sessions, Workshop, manifest/CDN downloads and Range streaming; a Rust core with C/C++/Kotlin/Node/.NET bindings. WallHub's underlying content network layer. |
| [WallpaperEnginePlus](https://github.com/nxdyy/WallpaperEnginePlus) | Modded Wallpaper Engine for Android (Xposed/LSPosed module): web wallpaper support, sound fixes and enhancements. WallHub integrates with it for one-click HTML wallpaper import. |
| [platform_uwu-sdk](https://github.com/uwuAOSP/platform_uwu-sdk) | Android Compose UI component library used by WallHub. |
| [Material Design 3](https://m3.material.io/) | Google's official Material Design 3 specifications and component guidance. |

## ⚖️ Disclaimer

WallHub does not provide or host Workshop content. Copyright, permissions, and restrictions for each item belong to its creator or other rights holders. Follow platform rules and local laws; do not distribute content without authorization. The software is provided “as is” under the [GNU Affero General Public License v3.0 only (AGPL-3.0-only)](LICENSE). Modifying and conveying the software, or offering a network service based on a modified version, requires compliance with that license, including applicable source-code obligations. Users assume the risks of its use.

---

**Finding WallHub useful? Leave a Star or report an issue.**

[Star the project](https://github.com/ChEnLeo-7/WallHub2.0-For-Android/stargazers) · [Report an issue](https://github.com/ChEnLeo-7/WallHub2.0-For-Android/issues) · [Get the latest release](https://github.com/ChEnLeo-7/WallHub2.0-For-Android/releases/latest)

## ⭐ Star History

[![Star History Chart](https://api.star-history.com/svg?repos=ChEnLeo-7/WallHub2.0-For-Android&type=Date)](https://star-history.com/#ChEnLeo-7/WallHub2.0-For-Android&Date)

## 💜 Support WallHub

If WallHub is useful to you, you can [voluntarily support the project on Afdian](https://ifdian.net/a/wallhub). This is the project's only donation channel. Donations do not affect app functionality, purchase specific features, or guarantee an update schedule.
