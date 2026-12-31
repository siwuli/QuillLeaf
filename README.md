# QuillLeaf

QuillLeaf 是一款面向 Android 的简体中文 EPUB 阅读器。应用展示名在所有语言和启动器中统一为英文 **QuillLeaf**，界面文案保持简体中文。它不内置账号、远程书库或任何书籍：阅读内容来自用户自行导入的 EPUB，或来自用户主动连接的自托管 Grimmory 书库。

本仓库是 **1.0.0-rc1 开放源代码候选**（versionCode 9）。仓库只提供源码和可复现的本地验证工具，不随附 APK、签名密钥或正式发行版本。`assembleRelease` 生成的正式包目前未签名。

## 主要功能与范围

- **本地阅读**：从登录页进入「本地阅读」并导入无 DRM 的 EPUB；断网时仍可阅读已经导入或下载的书。
- **Grimmory 书库**：连接用户自己部署的 Grimmory 3.7.0，浏览系列、作者、书架、分类和标签，按需下载封面与 EPUB。该版本是当前对接目标；未对其他服务器版本或分支作兼容性承诺。
- **离线书库**：仅下载主文件为 EPUB 的卷，每批最多 10 卷；下载可暂停、失败可重试，已完成的卷在「离线」中单独列出。
- **阅读与批注**：支持分页与滚动、竖排、Ruby、脚注、目录、书签、搜索、进度和多套排版设置；支持选区复制、高亮、划线、笔记、取消，以及已有标记的样式、颜色、笔记、移除和撤销。
- **可选 WebDAV 同步**：仅在你填写一个已存在的 HTTPS 目录和应用密码后启用；默认只同步排版设置，位置、书签和摘录另需显式选择。
- **水墨屏与实体键**：提供黑白分页、关闭动画、触区与按键映射等通用设置；硬件厂商刷新能力取决于设备接口，详见下文限制。

项目标识和本地数据兼容性继续使用 `cn.siwu.reader`；调试候选的 applicationId 为 `cn.siwu.reader.candidate`。应用没有内置的 Grimmory 账号、服务器地址、共享书库或示例书籍，Grimmory、WebDAV、字体下载等访问都由用户配置或触发。

## 使用说明

### 1. 登录或本地阅读

在登录页填写自托管服务器的根地址，例如带 HTTPS 和可选子目录的地址，但不要附加 `/api/v1`；然后填写你自己的用户名和密码。普通内部账号需要书库访问与下载权限。没有服务器时，点击「本地阅读」即可导入本地 EPUB。仓库不提供测试账号或默认口令。

### 2. 浏览和下载

1. 在「书库」中切换系列、单卷、作者、书架、分类或标签。进入系列后，带数字的卷按数字顺序排列，未编号的番外排在末尾。
2. 点击「下载」只选择主文件为 EPUB 的卷；下载任务可以暂停，失败的条目可以重试。封面在浏览时按需缓存。
3. 已下载的单卷点击封面进入阅读；「离线」列出进行中和已完成的下载。删除或移动本地文件前，请确认没有尚未备份的阅读记录。

### 3. 阅读、选择与批注

- 点击页面中央切换阅读工具栏；默认左侧回退、右侧前进。
- 长按选字并拖动系统原生选区手柄，然后可以复制、高亮、划线、记笔记或取消本次选择。
- 点击已有的持久标记，可修改样式、颜色或笔记，也可以移除该标记并撤销。
- 底栏提供目录、书签、搜索、进度和排版。页码表示**当前章**按屏幕排出的页数；百分比由阅读引擎按全书内容估算，不是逐字精确计数。

### 4. 排版

「排版」可调整纸色、字体、字重、字号、行高、段距、边距、滚动、竖排和屏幕亮度。水墨模式优先黑白分页并关闭翻页动画；还可以调整两侧触控区域、交换左右方向，或启用音量键和 Page Up/Down。实体键只在阅读页工具栏收起时处理。

### 5. 可选 WebDAV 同步

1. 在「设置」中开启 WebDAV，填写一个**已存在**的 HTTPS 目录和应用专用密码。应用不创建文件夹，也不替你申请账号。
2. 默认只上传排版设置。只有显式勾选后才会额外备份阅读位置、书签与高亮选文；完整选文和笔记还需要单独显式开启。
3. 「导入云端书签与位置」会合并书签，并把备份中的位置作为一个可点击书签。导出 JSON 可能包含选文，应按私人文件保管。

同步前请先在测试目录确认服务端的 WebDAV 语义和访问权限。不要使用共享、临时或来源不明的 WebDAV 目录存放私人阅读记录。

## 设备与已知限制

- 最低 Android 9（API 28），目标 API 35，使用 Android SDK 36 编译。
- **实体水墨屏硬件刷新未在公开环境中实测。** 没有检测到专用硬件接口时，设置页会显示通用的「10 页全刷参数」说明，但不会执行硬件全刷；只有检测到 BOOX 专用接口时才调用相应的 `full()` 路径。通用模式不等同于任何厂商的硬件刷新。其他品牌电子纸设备可能仍有残影、触控或刷新差异。
- 当前界面只有简体中文。应用展示名固定为 QuillLeaf，不随系统语言改变；这不会改变包名、数据库或已保存的阅读数据。
- 不支持 DRM 加密 EPUB、OIDC 登录或多版本子文件（multiple rendition）。Grimmory 3.7.0 以外的版本、其他 WebDAV 服务端实现和真实账号环境未作公开承诺。
- 公开验证只包含 JVM 单元测试、浏览器合成 EPUB 排版/批注/CSP 回归、Lint、两种构建和 APK 静态审计；不包含真实电子纸设备、真实 Grimmory 或真实 WebDAV 服务。合成页、模拟环境或 LCD 设备的结果不能替代实体水墨屏验收。
- debug 候选携带 Android 调试证书，不是正式发行签名；release 构建未配置生产签名。debug 与 release 包名不同，发布前还需要独立制定正式签名、升级与备份验证流程。

## 从源码构建

需要 JDK 17、Android SDK 36 和 Android Build Tools 36。设置好 `JAVA_HOME` 与 `ANDROID_HOME` 后，在仓库根目录运行 Gradle wrapper；不要依赖机器预装的另一份 Gradle。

Windows：

```powershell
.\gradlew.bat clean testDebugUnitTest lintDebug lintRelease assembleDebug assembleRelease
```

macOS / Linux：

```bash
./gradlew clean testDebugUnitTest lintDebug lintRelease assembleDebug assembleRelease
```

第一次构建会从 Google Maven、Maven Central 与 Gradle 分发站点获取依赖。构建产物位于：

- 调试候选：`app/build/outputs/apk/debug/app-debug.apk`，applicationId `cn.siwu.reader.candidate`，versionCode 9，versionName `1.0.0-rc1`，使用 Android 调试证书签名。
- 正式候选：`app/build/outputs/apk/release/app-release-unsigned.apk`，applicationId `cn.siwu.reader`，versionCode 9，versionName `1.0.0`，未签名。

debug 网络配置只为 `127.0.0.1` 放行明文流量，便于通过本机端口转发测试；其他明文服务不受支持。不要把调试包当作正式发行包，也不要把 debug 证书当作生产签名。

### 默认图标与可选本地图标

不传任何参数时，公共默认构建使用仓库内的原创矢量启动器图标（无第三方图片），同时提供 adaptive、圆形和 legacy 方形/圆形入口。

调试候选可以通过 Gradle 属性显式传入一张**本地方形 PNG**，仅用于个人调试：

```powershell
.\gradlew.bat assembleDebug "-PfeatherbookIcon=<本地方形PNG的路径>"
```

属性名 `featherbookIcon` 是为兼容已有命令而保留的内部名称，界面名称始终是 QuillLeaf。图片会被复制到被忽略的 `app/build/generated/featherbookIcon/res` 并只并入 debug 构建；不会写入源码树，也不会进入 release。仓库不附带任何个人图片。使用前请确认你有该图片的使用权，并且不要分发包含个人图标的调试包。不传参数时会恢复默认图标。

## 自动化验证

以下命令都在仓库根目录执行。它们不需要私有账号、私人书籍或专用模拟器。

### JVM 单元测试与 Lint

```powershell
.\gradlew.bat clean testDebugUnitTest lintDebug lintRelease
```

单元测试覆盖卷序与筛选、登录地址边界、进度与 WebDAV/批注合并、分页布局、注释历史与交互状态等纯 JVM 逻辑；不能替代真机 UI 或真实服务器测试。

### 离线浏览器回归

需要 Python 3.10+、Playwright 以及由开发者自行安装的 Chrome（或 Edge）。在 PowerShell 中：

```powershell
python -m pip install playwright
python tests/reader_browser.py
python tests/reader_browser.py --annotations
```

默认启动 Chrome 通道。若只有 Edge，可在 PowerShell 中先执行 `$env:QUILLLEAF_BROWSER_CHANNEL = "msedge"` 再运行上述命令（macOS/Linux 使用 `QUILLLEAF_BROWSER_CHANNEL=msedge python ...`）。

测试完全离线，使用 `tests/browser_fixture.py` 生成的三章合成 EPUB（原创测试文字与合成渐变图），不接触真实账号、真实书库或私人图片。脚本通过 `https://reader.invalid/` 提供本地静态资源、拦截并中止所有外部请求，检查分页留白/裁字、可变选区不误翻页、CFI 重排锚点、竖排/Ruby、批注交互及外部资源阻断；`--annotations` 运行批注回归。截图和临时结果只写入被忽略的 `build/core-qa/`，不应提交或发布。

### 可选 ADB 辅助工具

`tests/device_harness.py` 是可配置的手动辅助脚本，不绑定模拟器、序列号、端口或机器路径。它默认只针对调试候选包，并要求显式选择设备：

```powershell
python tests/device_harness.py --help
python tests/device_harness.py --serial <设备序列号> --adb <adb可执行文件> --output build/device-qa install app/build/outputs/apk/debug/app-debug.apk
```

`--adb` 可省略（使用 `PATH` 或 `ANDROID_HOME` 中的 platform-tools）；`--serial` 也可通过环境变量 `ANDROID_SERIAL` 提供。可用 `--package` 和 `--activity` 指定其他构建。工具只操作选中的设备，截图与证据默认写入被忽略的 `build/device-qa/`。由于它可能读取所安装调试应用的界面、本地数据库配置或屏幕内容，请只在自己的、已获授权的测试设备上使用，并在分享前清除包含账号、书库或私人阅读记录的截图与证据。

### APK 静态审计

`tests/check_apk.py` 需要 Python 3 和 Android build-tools 中的 `aapt2`、`apksigner`；只有 `--mode personal` 的本地图检查需要 Pillow。脚本只读 APK，不内嵌包名、版本、证书指纹或任何机器路径。

调试候选（未压缩资源布局）：

```powershell
python tests/check_apk.py --mode art-free --apk app/build/outputs/apk/debug/app-debug.apk --expect-package cn.siwu.reader.candidate --expect-version-code 9 --expect-version-name 1.0.0-rc1 --expect-debug-signer --expect-min-sdk 28 --expect-target-sdk 35 --forbid-label Featherbook --forbid-label 羽书 --forbid-resource-text Featherbook --forbid-resource-text 羽书
```

正式候选（release 资源名称会缩短，并跳过签名校验）：

```powershell
python tests/check_apk.py --mode art-free --allow-optimized-resources --skip-signing --apk app/build/outputs/apk/release/app-release-unsigned.apk --expect-package cn.siwu.reader --expect-version-code 9 --expect-version-name 1.0.0 --expect-min-sdk 28 --expect-target-sdk 35 --forbid-label Featherbook --forbid-label 羽书 --forbid-resource-text Featherbook --forbid-resource-text 羽书
```

两者都会检查包名、版本、双语标签、启动器资源、SDK 范围和私用图标标记；调试候选还会核对 v2 调试签名与原创矢量资源。`--mode personal --private-source <本地方形 PNG> --expect-private-px <像素>` 可用于本机核对显式传入的调试图标，但成果不应发布。

## 正式签名与发布

此候选**没有配置 release `signingConfig`**，因此 `assembleRelease` 有意输出未签名 APK。维护者在正式分发前应使用与 Android Debug 密钥完全分离的受控 release 密钥，在本地或受保护的 CI 中通过安全通道注入；密钥库、口令、备份和恢复码不能提交到 Git、写入日志或随 APK 发布。应独立记录公开证书指纹，保持 `cn.siwu.reader` 包名与 versionCode 单调递增，并在受信环境验证签名、升级安装和备份恢复。本次准备没有生成、读取或使用真实签名密钥，也没有创建 GitHub 仓库、push 或发布 release。

## 许可与第三方组件

项目自有代码按根目录的 [MIT License](LICENSE) 发布，版权为 **2026 siwuli**。随仓库分发的 Foliate JS、zip.js、Noto CJK 字体、Gradle wrapper，以及构建时解析的 AndroidX/Kotlin 等运行时依赖继续适用各自许可；它们不属于可被 MIT 重新许可的代码。

完整运行时依赖清单、vendored 源码与字体的版权/许可说明、可选字体下载来源及许可全文见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。测试工具、浏览器和 Android SDK 由开发者环境提供，不随 APK 分发。QuillLeaf 与各上游项目不存在隶属或背书关系。
