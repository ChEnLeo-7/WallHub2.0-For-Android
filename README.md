<div align="center">
  <img src="app/src/main/res/drawable-nodpi/wallhub_logo.png" width="112" height="112" alt="WallHub for Android Logo">
  <h1>WallHub for Android</h1>
  <p><strong>在 Android 手机上探索、播放、下载和导入 Wallpaper Engine 创意工坊内容。</strong></p>
  <p>
    <a href="README_EN.md">English</a> ·
    <a href="#-快速开始">快速开始</a> ·
    <a href="#-基本使用">基本使用</a> ·
    <a href="https://github.com/ChEnLeo-7/WallHub2.0-For-Android/releases/latest">下载最新版</a> ·
    <a href="https://github.com/ChEnLeo-7/WallHub2.0-For-Android/issues">反馈问题</a>
  </p>
  <p>
    <a href="https://github.com/ChEnLeo-7/WallHub2.0-For-Android/stargazers"><img src="https://img.shields.io/github/stars/ChEnLeo-7/WallHub2.0-For-Android?style=flat-square&amp;label=%E2%AD%90%20Stars" alt="⭐ GitHub Stars"></a>
    <a href="https://github.com/ChEnLeo-7/WallHub2.0-For-Android/releases/latest"><img src="https://img.shields.io/github/v/release/ChEnLeo-7/WallHub2.0-For-Android?display_name=tag&style=flat-square" alt="Latest release"></a>
    <a href="LICENSE"><img src="https://img.shields.io/badge/license-AGPL--3.0--only-blue?style=flat-square" alt="License: AGPL-3.0-only"></a>
  </p>
</div>

WallHub for Android 是一款独立的原生 Android 客户端，帮助你直接在手机上浏览和管理 Wallpaper Engine 创意工坊内容。无需电脑或额外服务，即可在线播放视频壁纸、转换并导入兼容作品，并在国内直连网络环境下访问 Steam。

**📱 原生 Android 应用** · **▶️ 视频免下载在线播放** · **📦 PKG 转 MPKG 导入** · **🌐 Steam 国内直连支持**

> [!CAUTION]
> **警告：本项目当前仅在 B站 与 GitHub 存在部分宣传。** 如果你在其他渠道看到本项目，**请确保下载源是 GitHub 或由 nxdyy 提供的 [镜像下载站](https://pan.nxdyy.cn/)**，否则第三方下载源（非我提供的下载源）**可能会有被二次篡改和盗号的风险！**

> [!NOTE]
> WallHub 是非官方客户端，与 Valve、Steam、Wallpaper Engine 团队及创意工坊作者没有官方隶属、授权或背书关系。

## ✨ 核心功能

| 能力 | 说明 |
| :--- | :--- |
| **▶️ 视频在线播放** | 无需先下载，即可在线播放支持的视频类壁纸。 |
| **📦 转换并导入** | 将场景类或视频类作品从 PKG 转换为 MPKG，再导入官方 Wallpaper Engine Android 客户端。 |
| **🌐 Steam 国内直连** | 针对中国大陆直连网络环境提供 Steam 访问支持，无需配置代理；实际可用性取决于当地网络状况。 |
| **🔎 创意工坊浏览** | 搜索、筛选和查看作品详情、预览与评论。 |
| **⭐ Steam 资料库** | 登录后查看和管理个人订阅与收藏。 |
| **📂 本地管理** | 整理已下载壁纸，支持收藏、分享和删除。 |

## 🚀 快速开始

### 📲 安装应用

1. 前往 [GitHub Releases](https://github.com/ChEnLeo-7/WallHub2.0-For-Android/releases/latest) 下载最新的 `arm64-v8a` APK。国内网络不便时，可从 nxdyy 的 [私有下载站](https://pan.nxdyy.cn/WallHub%20for%20Android) 获取同版本镜像。
2. 在 Android 设备上安装 APK。若系统提示，允许本次安装来源安装应用。
3. 打开 WallHub，开始浏览创意工坊。登录 Steam 后可使用个人订阅与收藏功能。

最低要求：Android 8.0 或更高版本。浏览创意工坊和使用 Steam 账户功能需要设备能够连接 Steam 服务。

> [!TIP]
> Release 页面提供 APK 的 SHA-256 校验值。下载后可按页面说明核对文件；只安装你信任来源的 APK。若更新时提示签名不匹配，请勿直接覆盖安装。卸载旧版本可能会删除应用数据。

### 📦 导入到 Wallpaper Engine

在 WallHub 中下载并转换兼容的场景或视频作品，生成 MPKG 文件后选择导入。设备需要预先安装官方 Wallpaper Engine Android 客户端。是否能正常导入和播放取决于作品内容及其兼容性。

## 🧭 基本使用

1. 在首页搜索或筛选创意工坊作品，打开作品详情查看预览和说明。
2. 视频类作品可尝试在线播放；也可以下载到本地。
3. 需要在官方客户端中使用的场景或视频作品，下载后转换为 MPKG 并导入。
4. 登录 Steam 后，可在应用中查看订阅与收藏并管理作品。

> [!IMPORTANT]
> 使用 WallHub for Android 能够正常下载壁纸需要满足以下条件：
> 1. 登录了购买 Wallpaper Engine 的 Steam 账号
> 2. 确保网络能够连接 Steam

## 🛠️ 从源码构建

需要 Android Studio、JDK 17 或更高版本，以及 Android SDK Platform 36 和 Build Tools 35.0.0。

```bash
./gradlew :app:assembleDebug
```

Windows 使用：

```powershell
./gradlew.bat :app:assembleDebug
```

Debug APK 输出到 `app/build/outputs/apk/debug/app-debug.apk`。项目使用 Kotlin 和 Jetpack Compose；主要应用代码位于 `app/src/main/kotlin`。

发布流程、产物命名与 Release 介绍规范见 [RELEASING.md](RELEASING.md)。

## ❓ 常见问题

<details>
<summary>为什么安装时提示应用不兼容？</summary>

GitHub Release 提供 `arm64-v8a` APK，适用于大多数现代 Android 手机和平板。Android 版本需为 8.0 或更高。

</details>

<details>
<summary>为什么无法覆盖安装？</summary>

Android 只允许使用相同签名证书的 APK 覆盖安装。若签名不一致，需要确认 APK 来源；卸载旧版本后再安装会删除应用数据。

</details>

<details>
<summary>为什么作品无法播放或导入？</summary>

不同创意工坊作品的格式和资源各异。请确认网络连接正常；导入 MPKG 还需要官方 Wallpaper Engine Android 客户端。部分作品可能不兼容手机端。

</details>

<details>
<summary>在哪里报告问题？</summary>

请先查看现有的 [GitHub Issues](https://github.com/ChEnLeo-7/WallHub2.0-For-Android/issues)。提交问题时请提供 Android 版本、WallHub 版本和复现步骤；不要附上密码、Cookie、令牌或其他账户凭据。

</details>

## 🙏 致谢和灵感来源

感谢以下项目及其维护者。它们为 WallHub 的 Steam 网络交互、创意工坊内容处理、Android 组件和 Material 3 界面提供了实现参考或基础组件。

| 项目 | 说明 |
| :--- | :--- |
| [SteamKit](https://github.com/SteamRE/SteamKit) | Steam 网络协议与服务交互的参考实现。 |
| [DepotDownloader](https://github.com/SteamRE/DepotDownloader) | Steam depot 清单与内容下载流程的参考。 |
| [kSteam](https://github.com/iTaysonLab/kSteam) | Kotlin Steam 客户端、认证流程与异步架构的参考。 |
| [SteamHelper-rs](https://github.com/saskenuba/SteamHelper-rs) | Rust Steam 网络、协议类型与 API 封装的参考。 |
| [material-3-skill](https://github.com/hamen/material-3-skill) | Material 3 与 Jetpack Compose 组件实现的设计参考。 |
| [Steam-Content-SDK](https://github.com/ChEnLeo-7/Steam-Content-SDK) | 可嵌入的 Steam 内容 SDK（预览）：会话、创意工坊、Manifest/CDN 下载与 Range 流；Rust 核心 + C/C++/Kotlin/Node/.NET 绑定。WallHub 的底层内容网络层。 |
| [WallpaperEnginePlus](https://github.com/nxdyy/WallpaperEnginePlus) | Wallpaper Engine Android 魔改版（Xposed/LSPosed 模块）：Web 壁纸支持、声音修复与增强。WallHub 与其联动，支持一键导入 HTML 壁纸。 |
| [platform_uwu-sdk](https://github.com/uwuAOSP/platform_uwu-sdk) | WallHub 使用的 Android Compose UI 组件库。 |
| [Material Design 3](https://m3.material.io/) | Google 官方 Material Design 3 设计规范与组件指南。 |

## ⚖️ 免责声明

WallHub 不提供或托管创意工坊内容。作品版权、授权和使用限制归作者或其他权利人所有。请遵守平台规则和所在地法律，勿未经授权分发作品。软件按 [GNU Affero 通用公共许可证第 3 版（AGPL-3.0-only）](LICENSE)“现状”提供。修改并分发本软件，或向用户提供基于本软件修改版本的网络服务时，须遵守该许可证，包括相应源码提供义务。使用者应自行承担使用风险。

---

**WallHub 对你有帮助？欢迎留下 Star 或反馈问题。**

[Star 项目](https://github.com/ChEnLeo-7/WallHub2.0-For-Android/stargazers) · [反馈问题](https://github.com/ChEnLeo-7/WallHub2.0-For-Android/issues) · [下载最新版](https://github.com/ChEnLeo-7/WallHub2.0-For-Android/releases/latest)

## ⭐ Star 历史

[![Star History Chart](https://api.star-history.com/svg?repos=ChEnLeo-7/WallHub2.0-For-Android&type=Date)](https://star-history.com/#ChEnLeo-7/WallHub2.0-For-Android&Date)

## 💜 支持 WallHub

如果 WallHub 对你有帮助，欢迎通过[爱发电自愿支持项目](https://ifdian.net/a/wallhub)。这是项目唯一的捐赠入口；捐赠不会影响软件功能，也不代表购买特定功能或保证更新进度。
