# 发布规范（GitHub Release）

本文档适用于每一次对外发布的 GitHub Release，覆盖产物、命名、Release 介绍与发布前检查。

## 1. 产物规范

### 1.1 架构

- **只发布 arm64-v8a**。当前 Steam Content SDK 的 AAR 只包含 `jni/arm64-v8a` 原生库，WallPaper Engine Android 客户端同样只提供 arm64-v8a；v7a / x86_64 即使打出来也无法运行。
- 不要发布 `armeabi-v7a`、`x86_64` 或“universal”空壳包。
- 如果未来需要多架构：先让 SDK 产出对应 ABI 的 `.so`，再用 ABI splits 构建，并同步修改更新器的资产选择逻辑（按设备 ABI 匹配）。

### 1.2 文件命名

- 资产名必须为：`WallHub-<版本号>-arm64-v8a.apk`
  - 例：`WallHub-0.9.48-arm64-v8a.apk`
- 更新器要求：
  - 资产名必须以 `-arm64-v8a.apk` 结尾；
  - Release 中必须**正好有一个**匹配的资产；
  - 资产需可读取 SHA-256（GitHub 的 `digest` 字段，或 Release 介绍中与资产名同一行的 64 位十六进制值）。
- 不符合上述命名时，App 内“检查更新”会直接失败，并显示“无法检查 GitHub Release”。

### 1.3 构建与校验

发布前至少完成：

```powershell
pwsh scripts/bump-version.ps1
./gradlew.bat :app:detekt :app:ktlintCheck :app:testDebugUnitTest
./gradlew.bat :app:assembleRelease
```

核对：

- `versionName` 与 `versionCode` 正确（`aapt2 dump badging`）。
- `native-code: 'arm64-v8a'`。
- 安装到真机后启动、浏览、下载、转换各走一遍。
- 在 `config/apk-versions.txt` 记录版本、提交、SHA-256、字节数与时间。
- 打 tag（`vX.Y.Z`），保证 tag 指向的提交与构建源码一致。

## 2. Release 介绍规范

### 2.1 语言

- **必须同时包含中文和英文**，放在同一个 Release 介绍中，顺序为：中文在前，English 在后。
- GitHub Release 的标题由发布页显示，**不要在介绍正文里重复一级标题**（不要写 `# WallHub for Android x.y.z`）。
- 中文与英文的小节结构保持一致。

### 2.2 内容

介绍要“开门见山”，直接说明本次发布的核心更新，不写“对比上一版本”“相较上次”之类的措辞，也不要逐条罗列 commit。

建议结构：

1. 一句话总述本次更新覆盖的范围。
2. 按主题分小节（可按实际内容取舍）：
   - 场景壁纸转换（MPKG）
   - 下载、流式播放与性能
   - 社区与评论
   - 浏览与首页
   - 视频播放器
   - 其他
3. 安装说明：文件名、架构（arm64-v8a）、最低系统版本（Android 8.0）。
4. SHA-256。

写作要求：

- 每条写“用户能感知到的变化”，而不是内部实现细节。
- 修复类写清“原来怎样、现在怎样”，但不要写版本号对比。
- 同一主题的中英文条目一一对应。
- 不发布未验证的兼容补丁或实验性改动。

### 2.3 模板

```markdown
## 中文

本次更新覆盖场景壁纸转换、下载与播放体验、社区与浏览、网络容错等方面。

### 场景壁纸转换（MPKG）

- ……
- ……

### 下载、流式播放与性能

- ……

### 社区与评论

- ……

### 浏览与首页

- ……

### 视频播放器

- ……

### 其他

- ……

**安装**

- 适用于 Android 的 WallHub 客户端，直接安装下方 APK。
- 文件：`WallHub-<版本>-arm64-v8a.apk`（arm64-v8a，Android 8.0+）

---

## English

This release covers scene wallpaper conversion, download and playback experience, community and browsing, and network resilience.

### Scene wallpaper conversion (MPKG)

- ……

### Downloads, streaming and performance

- ……

### Community and comments

- ……

### Browsing and home

- ……

### Video player

- ……

### Other

- ……

**Install**

- Android client build; install the attached APK directly.
- File: `WallHub-<版本>-arm64-v8a.apk` (arm64-v8a, Android 8.0+)

SHA-256: `<64 位十六进制值>`
```

### 2.4 参考示例（0.9.48）

0.9.48 的介绍即为本规范的参考实现：中文在前、English 在后，正文不重复标题，按“场景壁纸转换 / 下载与性能 / 社区与评论 / 浏览与首页 / 视频播放器 / 其他”组织，安装说明与 SHA-256 放在末尾。

## 3. 发布流程清单

1. 确认工作区干净，`origin/main` 与本地一致。
2. 更新版本号并提交。
3. 跑完整检查与 Release 构建。
4. 真机安装验证。
5. 记录版本台账并提交。
6. 打 tag 并推送。
7. 用 `gh release create` 上传唯一一个 `WallHub-<版本>-arm64-v8a.apk`。
8. 核对 Release 资产名、大小、digest，以及介绍是否中英齐全、无重复标题。
9. 用上一版 App 点一次“检查更新”，确认能发现新版本（可选但推荐）。

## 4. 不要发布的内容

- Debug 包、测试包、单个作品的兼容补丁包。
- 未在真机验证过的转换策略或 shader 补丁。
- 名称不符合 `-arm64-v8a.apk` 规则的 APK。
