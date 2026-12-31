# 羽书 / Featherbook

羽书 / Featherbook 是一款 Android 中文 EPUB 阅读器。简体中文界面的应用名称为「羽书」，其他语言的默认名称为「Featherbook」。

本应用**不内置任何账号、服务器地址、书库、示例书籍或托管服务**。阅读内容来自用户自行配置的自托管 Grimmory 3.7.0 服务，或用户自行打开的本地 EPUB。WebDAV 只是可选的、由用户自行提供的备份目标。

应用展示名称为「羽书」/「Featherbook」，正式包名保持 `cn.siwu.reader`，调试候选包名为 `cn.siwu.reader.candidate`。包标识与既有数据格式保持兼容，相关版本可覆盖升级；调试签名不能替代正式签名。

## 功能

- **Grimmory 书库**：自行填写 HTTPS 服务器根地址、用户名和密码，浏览系列、单卷、作者、书架、分类与标签；按数字卷序显示系列，支持筛选、搜索、分页加载、按卷下载、暂停、重试和离线阅读。只处理主文件为 EPUB 的卷。
- **本地阅读**：无需连接服务器即可打开本地 EPUB，以文件摘要隔离本地书库；启用 WebDAV 时不必登录 Grimmory。
- **阅读**：目录、书签、搜索、进度与 EPUB CFI 锚点，分页或连续滚动、竖排、Ruby、脚注链接、选文与高亮；阅读进度可保存到本机或按配置备份。
- **排版与水墨屏**：纸色与深浅主题、屏幕亮度、字体、字重、字号、行高、段距、边距、点击区域与左右交换、单手翻页、音量键及 Page Up/Down；水墨模式优先黑白分页并关闭翻页动画，无专用厂商接口时回退到系统控制刷新。
- **字体**：内置 Noto Serif CJK SC 与 Noto Sans CJK SC 完整 OTF（SIL OFL 1.1），可在正文与列表中使用；支持导入本地 TTF/OTF（单个文件最多 40 MB）；也可从项目列出的官方来源获取霞鹜文楷、思源宋体与思源黑体。
- **WebDAV 备份**：填写已有的 HTTPS WebDAV 目录与应用密码；默认只同步阅读设置，勾选后才额外备份进度、书签与高亮选文。「导入云端书签与位置」用于手动合并。书库内容与字体文件不会被应用上传到 WebDAV。
- **本地数据**：登录令牌和 WebDAV 凭据使用 Android Keystore 的 AES-GCM 密钥在本机加密；应用禁用系统备份。包含选文的本地 JSON 导出属于私人文件，请妥善保管。
- **设备与范围**：常规阅读与通用水墨模式无需专用硬件；实体水墨屏的厂商刷新能力依设备支持程度而定。DRM、OIDC 与多版本子文件不在当前范围内。

## 构建

需要 JDK 17、Android SDK 36 与对应的 Build Tools。请自行设置 `JAVA_HOME`、`ANDROID_HOME`（或 `ANDROID_SDK_ROOT`）。从干净的公开 checkout 无需任何私有参数即可构建默认公共版本：

```powershell
.\gradlew.bat --console=plain clean testDebugUnitTest lintDebug assembleDebug assembleRelease
```

Linux / macOS 下把 `.\gradlew.bat` 换成 `./gradlew`。Gradle wrapper 版本由仓库固定；首次构建可能需要联网获取 Gradle 与 Maven 依赖。

- **debug 候选**：包名 `cn.siwu.reader.candidate`，包内使用 Android Debug 证书签名，只用于本机验证，不得作为正式发行包。
- **release**：包名 `cn.siwu.reader`。仓库不包含正式签名密钥或密码，`assembleRelease` 产物默认未签名；正式发行前必须使用独立的生产签名密钥签名。
- Gradle 产物位于 `app/build/outputs/apk/debug/` 与 `app/build/outputs/apk/release/`；按需查看 `app/build.gradle` 中当前 `versionCode` 与 `versionName`。提交源码时不要附带 APK、日志、密钥或生成目录，它们已被 `.gitignore` 排除。

### 可选私用图标（仅本地 debug）

默认公共图标是仓库内的原创矢量设计，不依赖任何外部图片。若需要在本机使用个人图标作候选测试，可显式传入一个本地方形 PNG：

```powershell
.\gradlew.bat clean assembleDebug -PfeatherbookIcon="<本地方形 PNG>"
```

该参数**没有默认值，也不引用固定个人路径**。只有显式传入时，Gradle 才校验 PNG 并在被忽略的 `app/build/generated/featherbookIcon/res` 下生成仅加入 debug source set 的本地资源；`assembleRelease`、不传参数的公共构建以及公共 APK 都不会加载或打包这些资源。请勿提交个人 PNG、生成的资源、包含私人素材的 APK 或相关路径；个人构建完成后，用不带参数的 clean 构建恢复公共默认图标。

## APK 审计工具（可选）

`tests/check_apk.py` 是只读的本地 APK 检查工具，使用 Python 3；图标内容检查需要 Pillow，签名检查需要 Android build-tools（从 `ANDROID_HOME`/`ANDROID_SDK_ROOT` 或 `PATH` 查找）。它不内置证书指纹或版本常量，期望值均通过参数传入。

例如，检查无参数构建的 debug 候选：

```powershell
python tests/check_apk.py --mode art-free --apk <APK> `
  --expect-package cn.siwu.reader.candidate `
  --expect-version-code <与 app/build.gradle 一致> `
  --expect-version-name <与 app/build.gradle 一致> `
  --expect-debug-signer
```

对无参数构建的 debug 候选，用 `--mode art-free` 检查包名、版本、双语标签、图标资源、签名以及是否夹带私用图标资源（可加 `--expect-cert-sha256 <证书公开指纹>` 固定签名身份）。该工具匹配 debug 的未压缩资源布局；release 构建经过资源压缩后资源名会变化，需另行核验签名、包名、资源与私用标记。本机个人 debug 包可用 `--mode personal --private-source <本地方形 PNG>` 核对打包图片与源文件一致且 APK 不包含源文件路径；该模式只应在个人机器上使用，结果和 APK 不进入公开仓库或 release。

## 许可

项目自有代码以 MIT License 发布，Copyright (c) 2026 siwuli，全文见 [LICENSE](LICENSE)。

第三方组件和字体的版权仍归各自作者所有，并保留各自的许可：Foliate JS（MIT）、zip.js（BSD-3-Clause）、AndroidX 与 Kotlin（Apache-2.0）、Noto CJK 字体（SIL OFL 1.1）等。完整组件清单、来源和许可文本见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。**第三方字体与 vendored 代码不由上述 MIT 许可覆盖。**

应用内随包的字体许可文本位于 `app/src/main/assets/typefaces/OFL.txt` 和 `NOTICE.txt`；Foliate 与 zip.js 的许可文本位于各自资源目录。
