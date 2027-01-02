# QuillLeaf

QuillLeaf 是一款面向 Android 的简体中文 EPUB 阅读器。应用展示名在所有语言和启动器中统一为英文 **QuillLeaf**，界面文案保持简体中文。它不内置账号、远程书库或任何书籍：阅读内容来自用户自行导入的 EPUB，或来自用户主动连接的自托管 Grimmory 书库。

本仓库对应 **QuillLeaf 1.0.0**（versionCode 15）的开放源代码。正式签名 APK 可从 [GitHub Releases v1.0.0](https://github.com/siwuli/QuillLeaf/releases/tag/v1.0.0) 下载，并使用同页的 `SHA256SUMS` 校验。仓库只提供源码和可复现的本地验证工具，不随附 APK 或签名密钥。`assembleRelease` 默认输出未签名 APK；正式分发前必须由维护者使用受控发布密钥签名。

## 主要功能与范围

- **本地阅读**：从登录页进入「本地阅读」并导入无 DRM 的 EPUB；断网时仍可阅读已经导入或下载的书。
- **Grimmory 书库**：连接用户自己部署的 Grimmory 3.7.0，浏览系列、作者、书架、分类和标签，按需下载封面与 EPUB。该版本是当前对接目标；未对其他服务器版本或分支作兼容性承诺。
- **离线书库**：仅下载主文件为 EPUB 的卷，每批最多 10 卷；下载可暂停、失败可重试，已完成的卷在「离线」中单独列出。
- **阅读与批注**：支持分页与滚动、竖排、Ruby、脚注、目录、书签、搜索、进度和多套排版设置；支持选区复制、高亮、划线、笔记、取消，以及已有标记的样式、颜色、笔记、移除和撤销。
- **单手与翻页动画**：单手翻页支持关闭、右手和左手；启用后外侧翻页区前进、同侧下角后退、中部打开阅读面板。翻页动画可选无动画、覆盖和滑动；墨水屏优化或系统「减少动态效果」开启时保持即时。导航与跳转请求按顺序协调，过期或失败操作会回滚，不让旧请求覆盖最新位置。
- **响应与启动**：翻页默认立即提交，进度在页面可见后进入按书后台队列并在退出时刷盘，失败可重试；拖动进度滑条时只预览，松开后跳到最新目标，一次完整拖动只发出一个位置请求。本地缓存书架解析与 Compose 启动重叠，WorkManager 在首次使用时初始化。
- **阅读界面**：Aa 快捷区可调亮度、字号、行距、字体和主题，并在底部固定进入阅读设置；阅读面板底部固定「目录 / 搜索 / 夜间（日间） / 阅读设置」。阅读设置按「排版与字体、翻页与手势、阅读显示、水墨屏、实体按键」分组。
- **可选 WebDAV 同步**：仅在你填写一个已存在的 HTTPS 目录和应用密码后启用；默认只同步排版设置，位置、书签和摘录另需显式选择。
- **墨水屏与实体键**：墨水屏优化默认保留纸色、文字、插图与高亮颜色；需要纯黑白时单独开启「单色显示」。分页渲染可在静态与标准之间切换。实体键支持翻页、方向反转、学习与清除；只有精确匹配的已知设备才尝试专用接口，详见下文限制。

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
- 阅读面板底栏固定提供「目录 / 搜索 / 夜间（日间） / 阅读设置」；Aa 快捷区提供亮度、字号、行距、字体和主题，并在底部固定保留「阅读设置」入口。拖动进度滑条时显示章节与百分比预览，松开后跳到最新选中的位置。页码表示**当前章**按屏幕排出的页数；百分比由阅读引擎按全书内容估算，不是逐字精确计数。

### 4. 排版、墨水屏优化与实体键

「阅读设置」按任务分为「排版与字体、翻页与手势、阅读显示、水墨屏、实体按键」，恢复默认是单独的确认操作。可调整纸色、字体、字重、字号、行高、段距、边距、滚动、竖排和屏幕亮度，以及屏幕方向、常亮和页码信息等显示选项。

- **颜色默认保留**：墨水屏优化只控制动画、刷新提示与按完成翻页计数等性能行为，不改变纸色、文字、插图或高亮颜色；开启后仍可切换分页/滚动。「单色显示」是独立选项，旧设置缺少该项时默认关闭；只有显式开启才转为黑白。使用可用硬件接口时，按真实完成翻页计数（默认阈值 10 页）；边界空翻、滚动、重排、跳转、面板、选区/取消及过期回调不计数。
- **静态分页**：兼容设备可选择「静态」分页渲染，其他情况或手动选择「标准」时使用标准分页。浏览器合成回归检查两种模式保持相同内容、CFI 与画面，并检查静态模式不使用额外动画副本、覆盖动画复用有限副本且切到静态时释放。
- **翻页动画与单手翻页**：翻页动画有无动画、覆盖、滑动。墨水屏优化或系统「减少动态效果」开启时使用即时切换；被新导航、重排、面板或选区取消的过渡不会提交未完成页面。单手翻页选择右手或左手后，外侧触区前进、同侧下角后退、中部只打开阅读面板；方向与阅读方向及左右交换解耦。旧版 `oneHand=true` 会迁移为右手单手并保留原布尔兼容值。
- **实体键**：在「设置 → 阅读设备」中可开关实体键、反转方向、学习上/下页实体键或清除学习键。阅读会话中 Page Up/Down 可翻页，分页模式的左/右方向键可翻页；音量键仅在「音量键翻页」有效开启时接管。总开关关闭时不截获翻页键。重复按下只算一次，失焦、暂停和销毁时清空按下状态；学习只接受可学习的导航或厂商键，不接受系统、打字、媒体或音量键，并按本机 Build 身份与物理键编码保存，不参与同步。

内置宋体/黑体在正文中优先使用仓库内的 QuillLeaf Text 常用字子集，完整 Noto 原件保留作为生僻字回退；两套字体均为 SIL OFL 1.1，详见下文许可与生成说明。

### 5. 可选 WebDAV 同步

1. 在「设置」中开启 WebDAV，填写一个**已存在**的 HTTPS 目录和应用专用密码。应用不创建文件夹，也不替你申请账号。
2. 默认只上传排版设置。只有显式勾选后才会额外备份阅读位置、书签与高亮选文；完整选文和笔记还需要单独显式开启。
3. 「导入云端书签与位置」会合并书签，并把备份中的位置作为一个可点击书签。导出 JSON 可能包含选文，应按私人文件保管。

同步前请先在测试目录确认服务端的 WebDAV 语义和访问权限。不要使用共享、临时或来源不明的 WebDAV 目录存放私人阅读记录。

## 设备与已知限制

- 最低 Android 9（API 28），目标 API 35，使用 Android SDK 36 编译。
- **实体水墨屏与 R3 真机未在公开环境中验证。** 公开验证只包含 JVM 单测、浏览器合成回归、构建与静态审计，不能证明实体电子纸的残影/刷新效果，也不能证明 R3 上 `sendOneFullFrame` 的真实行为。设置页的「社区接口已检测（待真机验证）」只是接口探测状态，不是硬件全刷可用的结论；不要将普通设备或合成测试结果当作实体水墨屏验收。
- **社区 R3（iFlytek R3 / 起点）仅按精确 Build 四元组识别**：必须同时满足 `MANUFACTURER=iflytek`、`MODEL=iflytek ebook r3`、`DEVICE=xf-r3`、`PRODUCT=xf-r3`（去除首尾空白、忽略大小写）；不按品牌、营销型号、分辨率或子串泛化到其他 iFlytek 设备。识别后仅通过 `Class.forName("android.os.EinkManager")` 与公开的 `getMethod("sendOneFullFrame")` 尝试调用，不使用 `setAccessible`、隐藏 API 绕过或 sysfs；返回 `Boolean false` 视为失败并停用适配器。BOOX 原有路径保留；其他设备不猜测硬件能力，交由系统管理。
- 当前界面只有简体中文。应用展示名固定为 QuillLeaf，不随系统语言改变；这不会改变包名、数据库或已保存的阅读数据。
- 不支持 DRM 加密 EPUB、OIDC 登录或多版本子文件（multiple rendition）。Grimmory 3.7.0 以外的版本、其他 WebDAV 服务端实现和真实账号环境未作公开承诺。
- 公开验证只包含 JVM 单元测试（77 项、19 个套件）、浏览器合成 EPUB 排版/批注/取消/字体回退/CSP/保色/性能/可靠性/静态分页/缓存与发布门禁回归、Lint、构建和 APK 静态审计；不包含实体电子纸/R3 真机、真实 Grimmory 或真实 WebDAV 服务。合成页、普通设备或 LCD 的结果不能替代实体水墨屏验收。
- 性能与启动验证仅限 JVM、合成 Chromium 与构建结果；实际翻页时延、帧节奏、内存和冷/温启动会受设备、WebView 版本、存储与系统负载影响，不承诺固定性能数字。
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

- 调试候选：`app/build/outputs/apk/debug/app-debug.apk`，applicationId `cn.siwu.reader.candidate`，versionCode 15，versionName `1.0.0-debug`，使用 Android 调试证书签名。
- 正式候选：`app/build/outputs/apk/release/app-release-unsigned.apk`，applicationId `cn.siwu.reader`，versionCode 15，versionName `1.0.0`，未签名。

debug 网络配置只为 `127.0.0.1` 放行明文流量，便于通过本机端口转发测试；其他明文服务不受支持。不要把调试包当作正式发行包，也不要把 debug 证书当作生产签名。

### 默认图标与可选本地图标

不传任何参数时，公共默认构建使用仓库内的原创矢量启动器图标（无第三方图片），同时提供 adaptive、圆形和 legacy 方形/圆形入口。

调试候选可以通过 Gradle 属性显式传入一张**本地方形 PNG**，仅用于个人调试：

```powershell
.\gradlew.bat assembleDebug "-PfeatherbookIcon=<本地方形PNG的路径>"
```

属性名 `featherbookIcon` 是为兼容已有命令而保留的内部名称，界面名称始终是 QuillLeaf。图片会被复制到被忽略的 `app/build/generated/featherbookIcon/res` 并只并入 debug 构建；不会写入源码树，也不会进入 release。仓库不附带任何个人图片。使用前请确认你有该图片的使用权，并且不要分发包含个人图标的调试包。不传参数时会恢复默认图标。

### 可选紧凑 debug 候选

`-PcompactCandidate=true` 在 debug 构建中启用 R8 缩小；release 构建始终启用相同的缩小配置。`app/candidate.pro` 保留应用、Room 与 WorkManager 的反射及持久化入口：

```powershell
.\gradlew.bat clean assembleDebug -PcompactCandidate=true
```

该构建仍使用 Android Debug 证书，不是生产签名，也不改变默认 release 未签名的状态。

### 内置字体与 OFL 衍生子集

仓库保留完整的 `NotoSerifCJKsc-Regular.otf` 与 `NotoSansCJKsc-Regular.otf`，并分发由它们生成的 `QuillLeafTextSerif-Regular.otf`、`QuillLeafTextSans-Regular.otf` 常用字子集。两份子集均为 **SIL Open Font License 1.1** 修改版本，保留原始 Adobe 版权并改用独立字体名；完整原件继续保留用于回退和重建，请不要删除。

- 精确上游来源、原件与子集 SHA-256、OFL 链接和生成说明见 `app/src/main/assets/typefaces/NOTICE.txt`。
- OFL 1.1 全文保留在 `app/src/main/assets/typefaces/OFL.txt`，根 `THIRD_PARTY_NOTICES.md` 亦列明。
- 生成器是 `tests/build_text_faces.py`，使用 Python 3.12 与 FontTools 4.61.1；它只读取仓库内完整原件和固定码点集合，不访问网络、用户字体或书籍内容：

```powershell
python -m pip install fonttools==4.61.1
python tests/build_text_faces.py
```

脚本会重写两个子集 `.otf` 并校验证字形覆盖与横竖度量；生成后请用 `typefaces/NOTICE.txt` 所列 SHA-256 核验结果。不要用子集替换或删除完整原件。

## 自动化验证

以下命令都在仓库根目录执行。它们不需要私有账号、私人书籍或专用模拟器。

### JVM 单元测试与 Lint

```powershell
.\gradlew.bat clean testDebugUnitTest lintDebug lintRelease
```

当前 77 项 JVM 单测（19 个套件）覆盖卷序与筛选、登录地址边界、进度队列/会话围栏与 WebDAV/批注合并、分页布局、注释历史与交互状态，以及保色/单色分离、R3 精确识别、完成翻页计数、实体键路由/去重/清理、单手与动画模式、导航协调和旧设置迁移；不能替代真机 UI 或真实服务器测试。

### 离线浏览器回归

需要 Python 3.10+、Playwright 以及由开发者自行安装的 Chrome（或 Edge）。在 PowerShell 中：

```powershell
python -m pip install playwright
python tests/reader_browser.py
python tests/reader_browser.py --annotations
python tests/reader_cancel.py
python tests/reader_reliability.py
python tests/static_pages.py
python tests/r3_interactions.py
python tests/reader_cache.py
python tests/release_gate_browser.py
python tests/startup_faces.py
python tests/reader_perf.py --label public-run --out build/core-qa/perf.json
```

默认启动 Chrome 通道。若只有 Edge，可在 PowerShell 中先执行 `$env:QUILLLEAF_BROWSER_CHANNEL = "msedge"` 再运行上述命令（macOS/Linux 使用 `QUILLLEAF_BROWSER_CHANNEL=msedge python ...`）。

测试完全离线，使用 `tests/browser_fixture.py` 生成的三章合成 EPUB（原创测试文字与合成渐变图），不接触真实账号、真实书库或私人图片。脚本通过 `https://reader.invalid/` 提供本地静态资源、拦截并中止所有外部请求，检查分页留白/裁字、可变选区不误翻页、CFI 重排锚点、竖排/Ruby、外部资源阻断，以及墨水屏保色、显式单色、减少动画和仅真实完成翻页计数的行为；`--annotations` 运行批注回归。`reader_cancel.py` 检查章节边界动画被布局重排取消后不跨章、不误计翻页并释放锁；`reader_reliability.py` 覆盖单手触区、导航 100 连按、跳转取消与动画中断；`static_pages.py` 检查横排/竖排静态与标准分页的 CFI、像素、触摸、按键、滚动回退和模式切换；`r3_interactions.py`、`reader_cache.py` 与 `release_gate_browser.py` 覆盖交互失效、缓存/Range 复用、可信滚动提交、导航终态与回滚、静态页即时持久化及动画副本内存。`startup_faces.py` 验证常用字子集与完整原字体在合成文本上逐像素一致、生僻字触发完整字体回退且保持外部请求隔离；`reader_perf.py` 在相同合成内容上输出本地 JSON 翻页/帧节奏报告。截图和临时结果只写入被忽略的 `build/`，不应提交或发布。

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
python tests/check_apk.py --mode art-free --apk app/build/outputs/apk/debug/app-debug.apk --expect-package cn.siwu.reader.candidate --expect-version-code 15 --expect-version-name 1.0.0-debug --expect-debug-signer --expect-min-sdk 28 --expect-target-sdk 35 --forbid-label Featherbook --forbid-label 羽书 --forbid-resource-text Featherbook --forbid-resource-text 羽书
```

正式候选（release 资源名称会缩短，并跳过签名校验）：

```powershell
python tests/check_apk.py --mode art-free --allow-optimized-resources --skip-signing --apk app/build/outputs/apk/release/app-release-unsigned.apk --expect-package cn.siwu.reader --expect-version-code 15 --expect-version-name 1.0.0 --expect-min-sdk 28 --expect-target-sdk 35 --forbid-label Featherbook --forbid-label 羽书 --forbid-resource-text Featherbook --forbid-resource-text 羽书
```

两者都会检查包名、版本、双语标签、启动器资源、SDK 范围和私用图标标记；调试候选还会核对 v2 调试签名与原创矢量资源。`--mode personal --private-source <本地方形 PNG> --expect-private-px <像素>` 可用于本机核对显式传入的调试图标，但成果不应发布。

## 正式签名与发布

本仓库**不包含签名密钥或口令，也没有配置 release `signingConfig`**，因此 `assembleRelease` 有意输出未签名 APK。维护者在正式分发前应使用与 Android Debug 密钥完全分离、由自己保管的受控 release 密钥，在本地或受保护的 CI 中通过安全通道注入；密钥库、口令、备份和恢复码不能提交到 Git、写入日志或随 APK 发布。应独立记录公开证书指纹，保持 `cn.siwu.reader` 包名与 versionCode 单调递增，并在受信环境验证签名、升级安装和备份恢复。未经维护者明确决定，不应把任何临时或调试密钥签名的 APK 当作正式发行版。

## 许可与第三方组件

项目自有代码按根目录的 [MIT License](LICENSE) 发布，版权为 **2026 siwuli**。随仓库分发的 Foliate JS、zip.js、Noto CJK 完整原件与 QuillLeaf Text OFL 衍生子集、Gradle wrapper，以及构建时解析的 AndroidX/Kotlin 等运行时依赖继续适用各自许可；它们不属于可被 MIT 重新许可的代码。衍生子集的来源、版权保留、哈希与重建方式见 `app/src/main/assets/typefaces/NOTICE.txt` 和 `tests/build_text_faces.py`。

完整运行时依赖清单、vendored 源码与字体的版权/许可说明、可选字体下载来源及许可全文见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。测试工具、浏览器和 Android SDK 由开发者环境提供，不随 APK 分发。QuillLeaf 与各上游项目不存在隶属或背书关系。
