# QuillLeaf

QuillLeaf 是一款面向 Android 的简体中文 EPUB 阅读器，也可连接用户自行维护的 Grimmory 3.7.0 书库。应用展示名在所有语言和启动器中统一为英文 **QuillLeaf**，界面文案保持中文。项目标识为 `cn.siwu.reader`，调试候选使用 `cn.siwu.reader.candidate`。

本仓库是开源开发阶段的源码；不内置账号、远程书库、任何书籍或默认凭据。Grimmory 与 WebDAV 的地址、账号和目录全部由用户自行填写，相关请求只发向你填写并启用的服务。

## 当前功能

- 在登录页选择「本地阅读」导入无 DRM 的 EPUB，或填写自托管 Grimmory 的根地址、用户名和密码后使用在线书库。
- 从系列、单卷、作者、书架、分类和标签浏览书库；下载主文件为 EPUB 的卷，支持暂停、重试、封面缓存和离线列表。
- 阅读页支持点按工具栏、目录、书签、搜索、进度、纸色、字体、字重、字号、行高、段距、边距、滚动、竖排、屏幕亮度、触区、按键映射和水墨分页。
- 在「设置」中可选启用 WebDAV，填写一个已存在的 HTTPS 目录和应用密码。默认只同步排版设置；位置、书签和选文备份需要逐项显式开启。
- 默认构建使用仓库内的原创矢量启动器图标，不依赖第三方图片，不传参数即可从干净检出构建。

更完整的操作说明、硬件限制、验证方法和许可说明将在 1.0.0 公开文档中给出；本阶段的交互和同步语义以源码中的测试和实现为准。

## 构建

需要 JDK 17、Android SDK 36 和 Build Tools 36。设置 `JAVA_HOME`、`ANDROID_HOME` 后运行 Gradle wrapper：

```powershell
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug assembleRelease
```

Windows 以外的系统可使用 `./gradlew`。默认 debug 产物为 `app/build/outputs/apk/debug/app-debug.apk`，使用 Android 调试证书；`assembleRelease` 当前生成未签名的正式候选，不能作为正式发行签名。仅 debug 网络配置为 `127.0.0.1` 放行明文测试流量，其他主机应使用受支持的 HTTPS 配置。不要把调试包当作正式发行包。

公共默认构建使用原创矢量启动器图标。调试候选可通过 `.\gradlew.bat assembleDebug "-PfeatherbookIcon=<本地方形PNG的路径>"` 显式传入个人方图；属性名是兼容名称，图片只进入被忽略的 debug 生成目录和调试包，不进入源码树或 release，不传参数即使用默认图标。请只使用你有权使用的图片，不要把包含个人图片的产物发布到仓库或 release。

APK 静态检查工具位于 `tests/check_apk.py`，调用者需传入包名、版本和 SDK 期望值；详细参数可用 `python tests/check_apk.py --help` 查看。需要 Python 3 与 Android build-tools；可选的个人图标检查需要 Pillow。

## 范围与限制

- 最低 Android 9（API 28），目标 API 35。界面目前只有简体中文。
- 不支持 DRM、OIDC 或多版本子文件。Grimmory 3.7.0 是当前对接目标，其他版本和真实账号环境未作公开承诺。
- 通用水墨模式可在没有专用硬件接口时显示刷新间隔参数，但不会执行厂商硬件全刷；只有检测到 BOOX 专用接口时才调用相应路径。实体电子纸设备和硬件刷新尚未在公开环境中实测，不能以 LCD 或模拟环境替代实体屏验收。
- release 未配置生产签名，仓库不附带密钥、正式 APK、真实账号或用户数据。正式分发前需由维护者独立设置并备份 release 密钥。

## 许可

项目自有代码按根目录 [MIT License](LICENSE) 发布，版权为 **2026 siwuli**。Foliate JS、zip.js、Noto CJK 字体、Gradle wrapper 以及 AndroidX/Kotlin 等第三方组件继续适用各自许可，不属于可被 MIT 重新许可的代码。完整依赖清单、版权与许可全文见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
