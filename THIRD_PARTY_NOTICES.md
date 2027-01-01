# 第三方组件与许可声明 / Third-Party Notices

本文件适用于 QuillLeaf 的公开源码与默认构建 APK，最后更新：2027-01-01。

项目自有代码按 [MIT License](LICENSE) 发布，Copyright (c) 2026 siwuli。下列第三方软件、vendored 代码与字体继续适用各自许可；本文件不改变、也不替代它们各自的许可。各上游组件的版权声明与许可文件应随其副本一并保留。

## 1. 随默认 APK 分发的组件

### 1.1 Foliate JS

- **许可**：MIT License，Copyright (c) 2022 John Factotum。
- **仓库内位置**：`app/src/main/assets/foliate/`；原许可文本保留在 `app/src/main/assets/foliate/LICENSE`（全文见第 4.2 节）。
- **上游**：<https://github.com/johnfactotum/foliate-js>。本项目使用的是其 EPUB 相关模块的子集，并保留项目 `docs/设计.md` 记录的本地修改；修改后的副本仍按 MIT 许可提供。

### 1.2 zip.js

- **许可**：BSD 3-Clause License，Copyright (c) 2023 Gildas Lormeau。
- **版本与位置**：2.7.62，`app/src/main/assets/foliate/vendor/zip.js`；原许可文本保留在 `app/src/main/assets/foliate/vendor/LICENSE`（全文见第 4.3 节）。
- **上游**：<https://github.com/gildas-lormeau/zip.js>。不得使用作者或贡献者名称为本项目背书。

### 1.3 Noto CJK 字体

| 随包文件 | 版本 | 版权 | 上游与许可 |
|---|---|---|---|
| `app/src/main/assets/typefaces/NotoSerifCJKsc-Regular.otf` | Noto Serif CJK SC Regular 2.003 | © 2017-2024 Adobe | [notofonts/noto-cjk](https://github.com/notofonts/noto-cjk/tree/f8d157532fbfaeda587e826d4cd5b21a49186f7c)，SIL OFL 1.1 |
| `app/src/main/assets/typefaces/NotoSansCJKsc-Regular.otf` | Noto Sans CJK SC Regular 2.004 | © 2014-2021 Adobe | [notofonts/noto-cjk](https://github.com/notofonts/noto-cjk/tree/f8d157532fbfaeda587e826d4cd5b21a49186f7c)，SIL OFL 1.1 |
| `app/src/main/assets/typefaces/QuillLeafTextSerif-Regular.otf` | QuillLeaf Text Serif Regular（Noto Serif 2.003 的常用字子集修改版） | © 2017-2024 Adobe（保留） | 同上上游提交的 OFL 衍生子集，SIL OFL 1.1 |
| `app/src/main/assets/typefaces/QuillLeafTextSans-Regular.otf` | QuillLeaf Text Sans Regular（Noto Sans 2.004 的常用字子集修改版） | © 2014-2021 Adobe（保留） | 同上上游提交的 OFL 衍生子集，SIL OFL 1.1 |

两份 Noto 原件为上述上游提交的完整未修改 OTF。`QuillLeafTextSerif-Regular.otf` 与 `QuillLeafTextSans-Regular.otf` 是从对应原件生成的常用字子集，属于 **SIL OFL 1.1** 下的修改版本：保留原始 Adobe 版权声明，改用 QuillLeaf Text 独立字体名，不按 MIT 再许可。完整许可证与来源摘要分别保留在 `app/src/main/assets/typefaces/OFL.txt` 与 `app/src/main/assets/typefaces/NOTICE.txt`，OFL 1.1 全文见第 4.4 节。

`typefaces/NOTICE.txt` 记录两份原件与两份子集的 SHA-256、精确上游来源、许可链接和生成说明。子集由仓库内 `tests/build_text_faces.py` 在 Python 3.12 与 FontTools 4.61.1 下离线重建：只读取仓库内完整原件与固定码点集合，包含常用汉字、假名、标点及全部布局特性，并校验字形覆盖与横竖度量；不读取用户字体、书籍内容，也不访问网络。完整原件同时用于生僻字回退和子集重建，必须保留。字体不得按 MIT 再许可；修改版本保留版权声明并遵守 OFL 的保留字体名要求，不得以原上游字体名发布修改版。

### 1.4 AndroidX、Kotlin、JetBrains、Guava 与 JSpecify 运行时组件

这些组件按 **Apache License 2.0** 提供（全文见第 4.1 节）。共同版权与来源说明：AndroidX 组件来自 The Android Open Source Project / Google LLC；Kotlin、kotlinx 与 JetBrains annotations 来自 JetBrains s.r.o. 及 Kotlin 贡献者；Guava ListenableFuture 来自 The Guava Authors；JSpecify 来自 JSpecify Authors。各组件的上游构件中附带的具体版权/NOTICE 信息应继续保留。

以下为 2026-12-31 对 `releaseRuntimeClasspath` 进行 Gradle 解析得到的 106 个非 BOM 坐标（包含 Android 平台变体与传递依赖；两个 BOM 约束不计入此清单）：

```text
    androidx.activity:activity:1.13.0
    androidx.activity:activity-compose:1.13.0
    androidx.activity:activity-ktx:1.13.0
    androidx.annotation:annotation:1.9.1
    androidx.annotation:annotation-experimental:1.4.1
    androidx.annotation:annotation-jvm:1.9.1
    androidx.arch.core:core-common:2.2.0
    androidx.arch.core:core-runtime:2.2.0
    androidx.autofill:autofill:1.0.0
    androidx.collection:collection:1.5.0
    androidx.collection:collection-jvm:1.5.0
    androidx.collection:collection-ktx:1.5.0
    androidx.compose.animation:animation:1.8.1
    androidx.compose.animation:animation-android:1.8.1
    androidx.compose.animation:animation-core:1.8.1
    androidx.compose.animation:animation-core-android:1.8.1
    androidx.compose.foundation:foundation:1.8.1
    androidx.compose.foundation:foundation-android:1.8.1
    androidx.compose.foundation:foundation-layout:1.8.1
    androidx.compose.foundation:foundation-layout-android:1.8.1
    androidx.compose.material3:material3:1.4.0
    androidx.compose.material3:material3-android:1.4.0
    androidx.compose.material:material-icons-core:1.7.8
    androidx.compose.material:material-icons-core-android:1.7.8
    androidx.compose.material:material-icons-extended:1.7.8
    androidx.compose.material:material-icons-extended-android:1.7.8
    androidx.compose.material:material-ripple:1.8.1
    androidx.compose.material:material-ripple-android:1.8.1
    androidx.compose.runtime:runtime:1.9.2
    androidx.compose.runtime:runtime-android:1.9.2
    androidx.compose.runtime:runtime-annotation:1.9.2
    androidx.compose.runtime:runtime-annotation-android:1.9.2
    androidx.compose.runtime:runtime-saveable:1.9.2
    androidx.compose.runtime:runtime-saveable-android:1.9.2
    androidx.compose.ui:ui:1.9.2
    androidx.compose.ui:ui-android:1.9.2
    androidx.compose.ui:ui-geometry:1.9.2
    androidx.compose.ui:ui-geometry-android:1.9.2
    androidx.compose.ui:ui-graphics:1.9.2
    androidx.compose.ui:ui-graphics-android:1.9.2
    androidx.compose.ui:ui-text:1.9.2
    androidx.compose.ui:ui-text-android:1.9.2
    androidx.compose.ui:ui-unit:1.9.2
    androidx.compose.ui:ui-unit-android:1.9.2
    androidx.compose.ui:ui-util:1.9.2
    androidx.compose.ui:ui-util-android:1.9.2
    androidx.concurrent:concurrent-futures:1.1.0
    androidx.concurrent:concurrent-futures-ktx:1.1.0
    androidx.core:core:1.18.0
    androidx.core:core-ktx:1.18.0
    androidx.core:core-viewtree:1.0.0
    androidx.customview:customview-poolingcontainer:1.0.0
    androidx.emoji2:emoji2:1.4.0
    androidx.graphics:graphics-path:1.0.1
    androidx.interpolator:interpolator:1.0.0
    androidx.lifecycle:lifecycle-common:2.9.4
    androidx.lifecycle:lifecycle-common-java8:2.9.4
    androidx.lifecycle:lifecycle-common-jvm:2.9.4
    androidx.lifecycle:lifecycle-livedata:2.9.4
    androidx.lifecycle:lifecycle-livedata-core:2.9.4
    androidx.lifecycle:lifecycle-livedata-core-ktx:2.9.4
    androidx.lifecycle:lifecycle-process:2.9.4
    androidx.lifecycle:lifecycle-runtime:2.9.4
    androidx.lifecycle:lifecycle-runtime-android:2.9.4
    androidx.lifecycle:lifecycle-runtime-compose:2.9.4
    androidx.lifecycle:lifecycle-runtime-compose-android:2.9.4
    androidx.lifecycle:lifecycle-runtime-ktx:2.9.4
    androidx.lifecycle:lifecycle-runtime-ktx-android:2.9.4
    androidx.lifecycle:lifecycle-service:2.9.4
    androidx.lifecycle:lifecycle-viewmodel:2.9.4
    androidx.lifecycle:lifecycle-viewmodel-android:2.9.4
    androidx.lifecycle:lifecycle-viewmodel-ktx:2.9.4
    androidx.lifecycle:lifecycle-viewmodel-savedstate:2.9.4
    androidx.lifecycle:lifecycle-viewmodel-savedstate-android:2.9.4
    androidx.navigationevent:navigationevent:1.0.0
    androidx.navigationevent:navigationevent-android:1.0.0
    androidx.navigationevent:navigationevent-compose:1.0.0
    androidx.navigationevent:navigationevent-compose-android:1.0.0
    androidx.profileinstaller:profileinstaller:1.4.0
    androidx.room:room-common:2.6.1
    androidx.room:room-ktx:2.6.1
    androidx.room:room-runtime:2.6.1
    androidx.savedstate:savedstate:1.3.3
    androidx.savedstate:savedstate-android:1.3.3
    androidx.savedstate:savedstate-compose:1.3.3
    androidx.savedstate:savedstate-compose-android:1.3.3
    androidx.savedstate:savedstate-ktx:1.3.3
    androidx.sqlite:sqlite:2.4.0
    androidx.sqlite:sqlite-framework:2.4.0
    androidx.startup:startup-runtime:1.1.1
    androidx.tracing:tracing:1.2.0
    androidx.tracing:tracing-ktx:1.2.0
    androidx.versionedparcelable:versionedparcelable:1.1.1
    androidx.work:work-runtime:2.10.1
    com.google.guava:listenablefuture:1.0
    org.jetbrains.kotlin:kotlin-stdlib:2.2.10
    org.jetbrains.kotlin:kotlin-stdlib-common:2.2.10
    org.jetbrains.kotlin:kotlin-stdlib-jdk7:1.8.22
    org.jetbrains.kotlin:kotlin-stdlib-jdk8:1.8.22
    org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0
    org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0
    org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:1.9.0
    org.jetbrains.kotlinx:kotlinx-serialization-core:1.7.3
    org.jetbrains.kotlinx:kotlinx-serialization-core-jvm:1.7.3
    org.jetbrains:annotations:23.0.0
    org.jspecify:jspecify:1.0.0
```

### 1.5 Gradle wrapper

- **许可**：Apache License 2.0；Copyright Gradle, Inc. and contributors。
- **版本与位置**：Gradle 9.2.1；`gradle/wrapper/gradle-wrapper.jar`、`gradlew`、`gradlew.bat`。
- 仓库内的 `gradle-wrapper.jar` 与 Gradle 官方 v9.2.1 的对应文件相同，JAR 内保留 `META-INF/LICENSE`；Apache License 2.0 全文见第 4.1 节。

### 1.6 项目自有图标与界面

公开默认 launcher 与界面图标为项目自有原创矢量设计，按 [MIT License](LICENSE) 提供，不是第三方插画或字体。当前公开源码不含画师原图、裁剪图或私人 PNG。

## 2. 可选的运行时字体下载（不随仓库或 APK 分发）

应用可以提供官方上游链接，由用户在明确操作后自行获取以下字体；项目不托管、不重新打包这些字体。它们适用 SIL OFL 1.1（全文见第 4.4 节），具体版权与保留字体名以各上游许可证为准：

| 字体 | 上游版本/来源 | 许可 |
|---|---|---|
| 霞鹜文楷（LXGW WenKai）Regular | lxgw/LxgwWenKai v1.530，<https://github.com/lxgw/LxgwWenKai> | SIL OFL 1.1 |
| 思源宋体（Source Han Serif） | 2.003R，Adobe Source Han Serif，<https://github.com/adobe-fonts/source-han-serif> | SIL OFL 1.1 |
| 思源黑体（Source Han Sans） | 2.005R，Adobe Source Han Sans，<https://github.com/adobe-fonts/source-han-sans> | SIL OFL 1.1 |

## 3. 构建与测试专用组件（不随 release APK 分发）

- **JUnit 4.13.2**：Eclipse Public License 1.0（EPL-1.0），测试专用；许可文本见 <https://github.com/junit-team/junit4/blob/r4.13.2/LICENSE-junit.txt>。
- **Hamcrest Core 1.3**：BSD 3-Clause，作为 JUnit 4 的测试依赖使用；版权归 hamcrest.org 及其贡献者，许可文本见 <https://github.com/hamcrest/JavaHamcrest/blob/v1.3/LICENSE.txt>。
- **org.json:json 20240303**：Public Domain（该版本 Maven POM 的声明），测试专用；元数据见 <https://repo1.maven.org/maven2/org/json/json/20240303/json-20240303.pom>。
- **Android Gradle Plugin 9.0.1、Kotlin Gradle/Compose 编译器插件 2.2.10**：Apache License 2.0，仅作构建工具使用。
- **Android SDK 构建/平台工具、JDK**：由开发者环境提供，不随仓库分发。
- **可选 `tests/check_apk.py` 的 Pillow 依赖**：仅本地运行个人图标检查时需要，不随项目分发；Pillow 使用 HPND（Historical Permission Notice and Disclaimer）许可，见 <https://python-pillow.org/>。
- **可选 Python/浏览器回归工具链**：Python 3、Playwright（Apache-2.0）以及由开发者自行安装的 Chrome 或 Edge 浏览器，仅用于本地测试，不随仓库或 APK 分发。

## 4. 完整许可文本

### 4.1 Apache License, Version 2.0

```text
Apache License
                           Version 2.0, January 2004
                        http://www.apache.org/licenses/

   TERMS AND CONDITIONS FOR USE, REPRODUCTION, AND DISTRIBUTION

   1. Definitions.

      "License" shall mean the terms and conditions for use, reproduction,
      and distribution as defined by Sections 1 through 9 of this document.

      "Licensor" shall mean the copyright owner or entity authorized by
      the copyright owner that is granting the License.

      "Legal Entity" shall mean the union of the acting entity and all
      other entities that control, are controlled by, or are under common
      control with that entity. For the purposes of this definition,
      "control" means (i) the power, direct or indirect, to cause the
      direction or management of such entity, whether by contract or
      otherwise, or (ii) ownership of fifty percent (50%) or more of the
      outstanding shares, or (iii) beneficial ownership of such entity.

      "You" (or "Your") shall mean an individual or Legal Entity
      exercising permissions granted by this License.

      "Source" form shall mean the preferred form for making modifications,
      including but not limited to software source code, documentation
      source, and configuration files.

      "Object" form shall mean any form resulting from mechanical
      transformation or translation of a Source form, including but
      not limited to compiled object code, generated documentation,
      and conversions to other media types.

      "Work" shall mean the work of authorship, whether in Source or
      Object form, made available under the License, as indicated by a
      copyright notice that is included in or attached to the work
      (an example is provided in the Appendix below).

      "Derivative Works" shall mean any work, whether in Source or Object
      form, that is based on (or derived from) the Work and for which the
      editorial revisions, annotations, elaborations, or other modifications
      represent, as a whole, an original work of authorship. For the purposes
      of this License, Derivative Works shall not include works that remain
      separable from, or merely link (or bind by name) to the interfaces of,
      the Work and Derivative Works thereof.

      "Contribution" shall mean any work of authorship, including
      the original version of the Work and any modifications or additions
      to that Work or Derivative Works thereof, that is intentionally
      submitted to Licensor for inclusion in the Work by the copyright owner
      or by an individual or Legal Entity authorized to submit on behalf of
      the copyright owner. For the purposes of this definition, "submitted"
      means any form of electronic, verbal, or written communication sent
      to the Licensor or its representatives, including but not limited to
      communication on electronic mailing lists, source code control systems,
      and issue tracking systems that are managed by, or on behalf of, the
      Licensor for the purpose of discussing and improving the Work, but
      excluding communication that is conspicuously marked or otherwise
      designated in writing by the copyright owner as "Not a Contribution."

      "Contributor" shall mean Licensor and any individual or Legal Entity
      on behalf of whom a Contribution has been received by Licensor and
      subsequently incorporated within the Work.

   2. Grant of Copyright License. Subject to the terms and conditions of
      this License, each Contributor hereby grants to You a perpetual,
      worldwide, non-exclusive, no-charge, royalty-free, irrevocable
      copyright license to reproduce, prepare Derivative Works of,
      publicly display, publicly perform, sublicense, and distribute the
      Work and such Derivative Works in Source or Object form.

   3. Grant of Patent License. Subject to the terms and conditions of
      this License, each Contributor hereby grants to You a perpetual,
      worldwide, non-exclusive, no-charge, royalty-free, irrevocable
      (except as stated in this section) patent license to make, have made,
      use, offer to sell, sell, import, and otherwise transfer the Work,
      where such license applies only to those patent claims licensable
      by such Contributor that are necessarily infringed by their
      Contribution(s) alone or by combination of their Contribution(s)
      with the Work to which such Contribution(s) was submitted. If You
      institute patent litigation against any entity (including a
      cross-claim or counterclaim in a lawsuit) alleging that the Work
      or a Contribution incorporated within the Work constitutes direct
      or contributory patent infringement, then any patent licenses
      granted to You under this License for that Work shall terminate
      as of the date such litigation is filed.

   4. Redistribution. You may reproduce and distribute copies of the
      Work or Derivative Works thereof in any medium, with or without
      modifications, and in Source or Object form, provided that You
      meet the following conditions:

      (a) You must give any other recipients of the Work or
          Derivative Works a copy of this License; and

      (b) You must cause any modified files to carry prominent notices
          stating that You changed the files; and

      (c) You must retain, in the Source form of any Derivative Works
          that You distribute, all copyright, patent, trademark, and
          attribution notices from the Source form of the Work,
          excluding those notices that do not pertain to any part of
          the Derivative Works; and

      (d) If the Work includes a "NOTICE" text file as part of its
          distribution, then any Derivative Works that You distribute must
          include a readable copy of the attribution notices contained
          within such NOTICE file, excluding those notices that do not
          pertain to any part of the Derivative Works, in at least one
          of the following places: within a NOTICE text file distributed
          as part of the Derivative Works; within the Source form or
          documentation, if provided along with the Derivative Works; or,
          within a display generated by the Derivative Works, if and
          wherever such third-party notices normally appear. The contents
          of the NOTICE file are for informational purposes only and
          do not modify the License. You may add Your own attribution
          notices within Derivative Works that You distribute, alongside
          or as an addendum to the NOTICE text from the Work, provided
          that such additional attribution notices cannot be construed
          as modifying the License.

      You may add Your own copyright statement to Your modifications and
      may provide additional or different license terms and conditions
      for use, reproduction, or distribution of Your modifications, or
      for any such Derivative Works as a whole, provided Your use,
      reproduction, and distribution of the Work otherwise complies with
      the conditions stated in this License.

   5. Submission of Contributions. Unless You explicitly state otherwise,
      any Contribution intentionally submitted for inclusion in the Work
      by You to the Licensor shall be under the terms and conditions of
      this License, without any additional terms or conditions.
      Notwithstanding the above, nothing herein shall supersede or modify
      the terms of any separate license agreement you may have executed
      with Licensor regarding such Contributions.

   6. Trademarks. This License does not grant permission to use the trade
      names, trademarks, service marks, or product names of the Licensor,
      except as required for reasonable and customary use in describing the
      origin of the Work and reproducing the content of the NOTICE file.

   7. Disclaimer of Warranty. Unless required by applicable law or
      agreed to in writing, Licensor provides the Work (and each
      Contributor provides its Contributions) on an "AS IS" BASIS,
      WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or
      implied, including, without limitation, any warranties or conditions
      of TITLE, NON-INFRINGEMENT, MERCHANTABILITY, or FITNESS FOR A
      PARTICULAR PURPOSE. You are solely responsible for determining the
      appropriateness of using or redistributing the Work and assume any
      risks associated with Your exercise of permissions under this License.

   8. Limitation of Liability. In no event and under no legal theory,
      whether in tort (including negligence), contract, or otherwise,
      unless required by applicable law (such as deliberate and grossly
      negligent acts) or agreed to in writing, shall any Contributor be
      liable to You for damages, including any direct, indirect, special,
      incidental, or consequential damages of any character arising as a
      result of this License or out of the use or inability to use the
      Work (including but not limited to damages for loss of goodwill,
      work stoppage, computer failure or malfunction, or any and all
      other commercial damages or losses), even if such Contributor
      has been advised of the possibility of such damages.

   9. Accepting Warranty or Additional Liability. While redistributing
      the Work or Derivative Works thereof, You may choose to offer,
      and charge a fee for, acceptance of support, warranty, indemnity,
      or other liability obligations and/or rights consistent with this
      License. However, in accepting such obligations, You may act only
      on Your own behalf and on Your sole responsibility, not on behalf
      of any other Contributor, and only if You agree to indemnify,
      defend, and hold each Contributor harmless for any liability
      incurred by, or claims asserted against, such Contributor by reason
      of your accepting any such warranty or additional liability.

   END OF TERMS AND CONDITIONS

   APPENDIX: How to apply the Apache License to your work.

      To apply the Apache License to your work, attach the following
      boilerplate notice, with the fields enclosed by brackets "[]"
      replaced with your own identifying information. (Don't include
      the brackets!)  The text should be enclosed in the appropriate
      comment syntax for the file format. We also recommend that a
      file or class name and description of purpose be included on the
      same "printed page" as the copyright notice for easier
      identification within third-party archives.

   Copyright [yyyy] [name of copyright owner]

   Licensed under the Apache License, Version 2.0 (the "License");
   you may not use this file except in compliance with the License.
   You may obtain a copy of the License at

       http://www.apache.org/licenses/LICENSE-2.0

   Unless required by applicable law or agreed to in writing, software
   distributed under the License is distributed on an "AS IS" BASIS,
   WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
   See the License for the specific language governing permissions and
   limitations under the License.
```

### 4.2 MIT License — Foliate JS

```text
MIT License

Copyright (c) 2022 John Factotum

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

### 4.3 BSD 3-Clause License — zip.js

```text
BSD 3-Clause License

Copyright (c) 2023, Gildas Lormeau

Redistribution and use in source and binary forms, with or without
modification, are permitted provided that the following conditions are met:

1. Redistributions of source code must retain the above copyright notice, this
   list of conditions and the following disclaimer.

2. Redistributions in binary form must reproduce the above copyright notice,
   this list of conditions and the following disclaimer in the documentation
   and/or other materials provided with the distribution.

3. Neither the name of the copyright holder nor the names of its
   contributors may be used to endorse or promote products derived from
   this software without specific prior written permission.

THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE
DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE LIABLE
FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL
DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR
SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER
CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY,
OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE
OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
```

### 4.4 SIL Open Font License, Version 1.1 — Noto CJK and optional fonts

```text
This Font Software is licensed under the SIL Open Font License,
Version 1.1.

This license is copied below, and is also available with a FAQ at:
http://scripts.sil.org/OFL

-----------------------------------------------------------
SIL OPEN FONT LICENSE Version 1.1 - 26 February 2007
-----------------------------------------------------------

PREAMBLE
The goals of the Open Font License (OFL) are to stimulate worldwide
development of collaborative font projects, to support the font
creation efforts of academic and linguistic communities, and to
provide a free and open framework in which fonts may be shared and
improved in partnership with others.

The OFL allows the licensed fonts to be used, studied, modified and
redistributed freely as long as they are not sold by themselves. The
fonts, including any derivative works, can be bundled, embedded,
redistributed and/or sold with any software provided that any reserved
names are not used by derivative works. The fonts and derivatives,
however, cannot be released under any other type of license. The
requirement for fonts to remain under this license does not apply to
any document created using the fonts or their derivatives.

DEFINITIONS
"Font Software" refers to the set of files released by the Copyright
Holder(s) under this license and clearly marked as such. This may
include source files, build scripts and documentation.

"Reserved Font Name" refers to any names specified as such after the
copyright statement(s).

"Original Version" refers to the collection of Font Software
components as distributed by the Copyright Holder(s).

"Modified Version" refers to any derivative made by adding to,
deleting, or substituting -- in part or in whole -- any of the
components of the Original Version, by changing formats or by porting
the Font Software to a new environment.

"Author" refers to any designer, engineer, programmer, technical
writer or other person who contributed to the Font Software.

PERMISSION & CONDITIONS
Permission is hereby granted, free of charge, to any person obtaining
a copy of the Font Software, to use, study, copy, merge, embed,
modify, redistribute, and sell modified and unmodified copies of the
Font Software, subject to the following conditions:

1) Neither the Font Software nor any of its individual components, in
Original or Modified Versions, may be sold by itself.

2) Original or Modified Versions of the Font Software may be bundled,
redistributed and/or sold with any software, provided that each copy
contains the above copyright notice and this license. These can be
included either as stand-alone text files, human-readable headers or
in the appropriate machine-readable metadata fields within text or
binary files as long as those fields can be easily viewed by the user.

3) No Modified Version of the Font Software may use the Reserved Font
Name(s) unless explicit written permission is granted by the
corresponding Copyright Holder. This restriction only applies to the
primary font name as presented to the users.

4) The name(s) of the Copyright Holder(s) or the Author(s) of the Font
Software shall not be used to promote, endorse or advertise any
Modified Version, except to acknowledge the contribution(s) of the
Copyright Holder(s) and the Author(s) or with their explicit written
permission.

5) The Font Software, modified or unmodified, in part or in whole,
must be distributed entirely under this license, and must not be
distributed under any other license. The requirement for fonts to
remain under this license does not apply to any document created using
the Font Software.

TERMINATION
This license becomes null and void if any of the above conditions are
not met.

DISCLAIMER
THE FONT SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND,
EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO ANY WARRANTIES OF
MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT
OF COPYRIGHT, PATENT, TRADEMARK, OR OTHER RIGHT. IN NO EVENT SHALL THE
COPYRIGHT HOLDER BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
INCLUDING ANY GENERAL, SPECIAL, INDIRECT, INCIDENTAL, OR CONSEQUENTIAL
DAMAGES, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING
FROM, OUT OF THE USE OR INABILITY TO USE THE FONT SOFTWARE OR FROM
OTHER DEALINGS IN THE FONT SOFTWARE.
```

### 4.5 Test-only EPL and Public Domain notices

JUnit 4.13.2 is test-only and is not included in the release APK; its EPL-1.0 license is available at the upstream URL in section 3. The BSD-3-Clause text in section 4.3 applies to zip.js and, with its own copyright notice, to the test-only Hamcrest Core 1.3. The test-only org.json 20240303 artifact is identified by its upstream Maven POM as Public Domain.
