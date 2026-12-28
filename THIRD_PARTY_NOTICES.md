# Third-Party Notices

**项目**：愿望魔方 / ModuleForge
**版本**：1.3.9（versionCode 78）
**生成日期**：2026-12-27
**适用产物**：源码仓库、`ModuleForge-1.3.9-release.apk`（SHA-256 `c861338ee9f999637782232c6c847631737af7cccc4f34d5a19db839feacbc19`）

本文件列出应用随包分发（runtime）与测试构建使用的第三方组件、许可证及归属声明。发布 APK 时请将本文件放在仓库根目录，并作为发行版附件一并提供。

## 1. 编制说明

| 项目 | 内容 |
| --- | --- |
| 依赖解析命令 | `./gradlew :app:dependencies --configuration releaseRuntimeClasspath --offline` |
| 测试依赖命令 | `./gradlew :app:dependencies --configuration debugUnitTestRuntimeClasspath --offline` |
| 构建工具 | Gradle 8.7、JDK 17、Android Gradle Plugin 8.5.2（离线缓存） |
| 说明 | 项目在缺少 release 签名配置时会拒绝任何含 release 的任务；本次仅为解析依赖，使用占位环境变量 `MF_SIGNING_*` 绕过守卫，未构建、未签名、未写入任何文件 |
| 许可证来源 | 本机 Gradle 缓存 `~/.gradle/caches/modules-2/files-2.1/**/*.pom` 的 `<licenses>`；缺失 POM 的组件从 Maven Central 拉取 POM/父 POM，并核对归档内 LICENSE 文件（见第 9 节） |
| 核实日期 | 2026-12-27 |
| 本次依赖复核 | 与上一版（1.3.3）相比，`app/build.gradle.kts` 的依赖声明未改动，未新增、未移除、未升级任何组件；82 个 runtime 坐标在 `releaseRuntimeClasspath` 离线解析中全部命中，无新增许可证 |
| 运行时坐标数 | 82（`releaseRuntimeClasspath`，去重后） |
| 测试坐标数 | 140（`debugUnitTestRuntimeClasspath`，去重后；含与 runtime 重叠的 81 个） |
| 归档扫描 | 对 82 个 runtime 坐标的 jar/aar 逐项扫描 `META-INF/NOTICE`、`META-INF/LICENSE`、`META-INF/COPYING` 及归档内任意同名文件 |
| 仓库公开地址 | https://gitee.com/tommycaiyi/moduleforge；https://github.com/TommyCaiyi/ModuleForge |

## 2. 运行时组件（随 APK 分发，82 个）

以下组件全部为 **Apache License 2.0**；`com.squareup.okhttp3:okhttp` 另内嵌一份适用 MPL-2.0 的 Public Suffix List 数据文件，见第 3.2 节。

| 组件（groupId:artifactId:version） | 许可证 | 来源 |
| --- | --- | --- |
| `org.jetbrains.kotlin:kotlin-stdlib:1.9.24` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://repo1.maven.org/maven2/org/jetbrains/kotlin/kotlin-stdlib/1.9.24/kotlin-stdlib-1.9.24.pom) |
| `androidx.core:core-ktx:1.13.1` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/core/core-ktx/1.13.1/core-ktx-1.13.1.pom) |
| `androidx.annotation:annotation-jvm:1.8.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/annotation/annotation-jvm/1.8.0/annotation-jvm-1.8.0.pom) |
| `androidx.core:core:1.13.1` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/core/core/1.13.1/core-1.13.1.pom) |
| `androidx.annotation:annotation-experimental:1.4.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/annotation/annotation-experimental/1.4.0/annotation-experimental-1.4.0.pom) |
| `androidx.collection:collection-jvm:1.4.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/collection/collection-jvm/1.4.0/collection-jvm-1.4.0.pom) |
| `com.google.guava:listenablefuture:1.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://repo1.maven.org/maven2/com/google/guava/listenablefuture/1.0/listenablefuture-1.0.pom) |
| `androidx.interpolator:interpolator:1.0.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/interpolator/interpolator/1.0.0/interpolator-1.0.0.pom) |
| `androidx.lifecycle:lifecycle-runtime-android:2.8.2` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/lifecycle/lifecycle-runtime-android/2.8.2/lifecycle-runtime-android-2.8.2.pom) |
| `androidx.annotation:annotation:1.8.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/annotation/annotation/1.8.0/annotation-1.8.0.pom) |
| `androidx.arch.core:core-common:2.2.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/arch/core/core-common/2.2.0/core-common-2.2.0.pom) |
| `androidx.arch.core:core-runtime:2.2.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/arch/core/core-runtime/2.2.0/core-runtime-2.2.0.pom) |
| `androidx.lifecycle:lifecycle-common:2.8.2` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/lifecycle/lifecycle-common/2.8.2/lifecycle-common-2.8.2.pom) |
| `androidx.lifecycle:lifecycle-common-jvm:2.8.2` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/lifecycle/lifecycle-common-jvm/2.8.2/lifecycle-common-jvm-2.8.2.pom) |
| `org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:1.8.1` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://repo1.maven.org/maven2/org/jetbrains/kotlinx/kotlinx-coroutines-core-jvm/1.8.1/kotlinx-coroutines-core-jvm-1.8.1.pom) |
| `org.jetbrains:annotations:23.0.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://repo1.maven.org/maven2/org/jetbrains/annotations/23.0.0/annotations-23.0.0.pom) |
| `org.jetbrains.kotlinx:kotlinx-coroutines-bom:1.8.1` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://repo1.maven.org/maven2/org/jetbrains/kotlinx/kotlinx-coroutines-bom/1.8.1/kotlinx-coroutines-bom-1.8.1.pom) |
| `androidx.profileinstaller:profileinstaller:1.3.1` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/profileinstaller/profileinstaller/1.3.1/profileinstaller-1.3.1.pom) |
| `androidx.concurrent:concurrent-futures:1.1.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/concurrent/concurrent-futures/1.1.0/concurrent-futures-1.1.0.pom) |
| `androidx.startup:startup-runtime:1.1.1` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/startup/startup-runtime/1.1.1/startup-runtime-1.1.1.pom) |
| `androidx.tracing:tracing:1.0.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/tracing/tracing/1.0.0/tracing-1.0.0.pom) |
| `org.jetbrains.kotlinx:kotlinx-coroutines-core:1.8.1` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://repo1.maven.org/maven2/org/jetbrains/kotlinx/kotlinx-coroutines-core/1.8.1/kotlinx-coroutines-core-1.8.1.pom) |
| `androidx.versionedparcelable:versionedparcelable:1.1.1` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/versionedparcelable/versionedparcelable/1.1.1/versionedparcelable-1.1.1.pom) |
| `androidx.activity:activity-compose:1.9.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/activity/activity-compose/1.9.0/activity-compose-1.9.0.pom) |
| `androidx.activity:activity-ktx:1.9.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/activity/activity-ktx/1.9.0/activity-ktx-1.9.0.pom) |
| `androidx.activity:activity:1.9.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/activity/activity/1.9.0/activity-1.9.0.pom) |
| `androidx.lifecycle:lifecycle-viewmodel-android:2.8.2` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/lifecycle/lifecycle-viewmodel-android/2.8.2/lifecycle-viewmodel-android-2.8.2.pom) |
| `androidx.lifecycle:lifecycle-livedata-core:2.8.2` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/lifecycle/lifecycle-livedata-core/2.8.2/lifecycle-livedata-core-2.8.2.pom) |
| `androidx.lifecycle:lifecycle-viewmodel:2.8.2` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/lifecycle/lifecycle-viewmodel/2.8.2/lifecycle-viewmodel-2.8.2.pom) |
| `androidx.savedstate:savedstate:1.2.1` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/savedstate/savedstate/1.2.1/savedstate-1.2.1.pom) |
| `androidx.lifecycle:lifecycle-runtime-ktx-android:2.8.2` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/lifecycle/lifecycle-runtime-ktx-android/2.8.2/lifecycle-runtime-ktx-android-2.8.2.pom) |
| `androidx.lifecycle:lifecycle-runtime:2.8.2` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/lifecycle/lifecycle-runtime/2.8.2/lifecycle-runtime-2.8.2.pom) |
| `androidx.savedstate:savedstate-ktx:1.2.1` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/savedstate/savedstate-ktx/1.2.1/savedstate-ktx-1.2.1.pom) |
| `androidx.compose.runtime:runtime-android:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/compose/runtime/runtime-android/1.6.8/runtime-android-1.6.8.pom) |
| `androidx.collection:collection:1.4.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/collection/collection/1.4.0/collection-1.4.0.pom) |
| `androidx.compose.runtime:runtime-saveable-android:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/compose/runtime/runtime-saveable-android/1.6.8/runtime-saveable-android-1.6.8.pom) |
| `androidx.compose.runtime:runtime:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/compose/runtime/runtime/1.6.8/runtime-1.6.8.pom) |
| `androidx.compose.ui:ui-android:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/compose/ui/ui-android/1.6.8/ui-android-1.6.8.pom) |
| `androidx.autofill:autofill:1.0.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/autofill/autofill/1.0.0/autofill-1.0.0.pom) |
| `androidx.compose.runtime:runtime-saveable:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/compose/runtime/runtime-saveable/1.6.8/runtime-saveable-1.6.8.pom) |
| `androidx.compose.ui:ui-geometry:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/compose/ui/ui-geometry/1.6.8/ui-geometry-1.6.8.pom) |
| `androidx.compose.ui:ui-geometry-android:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/compose/ui/ui-geometry-android/1.6.8/ui-geometry-android-1.6.8.pom) |
| `androidx.compose.ui:ui-util:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/compose/ui/ui-util/1.6.8/ui-util-1.6.8.pom) |
| `androidx.compose.ui:ui-util-android:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/compose/ui/ui-util-android/1.6.8/ui-util-android-1.6.8.pom) |
| `androidx.compose.ui:ui-graphics:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/compose/ui/ui-graphics/1.6.8/ui-graphics-1.6.8.pom) |
| `androidx.compose.ui:ui-graphics-android:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/compose/ui/ui-graphics-android/1.6.8/ui-graphics-android-1.6.8.pom) |
| `androidx.compose.ui:ui-unit:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/compose/ui/ui-unit/1.6.8/ui-unit-1.6.8.pom) |
| `androidx.compose.ui:ui-unit-android:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/compose/ui/ui-unit-android/1.6.8/ui-unit-android-1.6.8.pom) |
| `androidx.compose.ui:ui-text:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/compose/ui/ui-text/1.6.8/ui-text-1.6.8.pom) |
| `androidx.compose.ui:ui-text-android:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/compose/ui/ui-text-android/1.6.8/ui-text-android-1.6.8.pom) |
| `androidx.customview:customview-poolingcontainer:1.0.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/customview/customview-poolingcontainer/1.0.0/customview-poolingcontainer-1.0.0.pom) |
| `androidx.lifecycle:lifecycle-runtime-ktx:2.8.2` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/lifecycle/lifecycle-runtime-ktx/2.8.2/lifecycle-runtime-ktx-2.8.2.pom) |
| `androidx.lifecycle:lifecycle-viewmodel-compose:2.8.2` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/lifecycle/lifecycle-viewmodel-compose/2.8.2/lifecycle-viewmodel-compose-2.8.2.pom) |
| `androidx.lifecycle:lifecycle-viewmodel-compose-android:2.8.2` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/lifecycle/lifecycle-viewmodel-compose-android/2.8.2/lifecycle-viewmodel-compose-android-2.8.2.pom) |
| `androidx.lifecycle:lifecycle-viewmodel-savedstate:2.8.2` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/lifecycle/lifecycle-viewmodel-savedstate/2.8.2/lifecycle-viewmodel-savedstate-2.8.2.pom) |
| `androidx.compose:compose-bom:2024.06.00` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/compose/compose-bom/2024.06.00/compose-bom-2024.06.00.pom) |
| `androidx.compose.ui:ui-tooling-preview-android:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/compose/ui/ui-tooling-preview-android/1.6.8/ui-tooling-preview-android-1.6.8.pom) |
| `androidx.compose.material3:material3-android:1.2.1` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/compose/material3/material3-android/1.2.1/material3-android-1.2.1.pom) |
| `androidx.compose.animation:animation-core-android:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/compose/animation/animation-core-android/1.6.8/animation-core-android-1.6.8.pom) |
| `androidx.compose.ui:ui:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/compose/ui/ui/1.6.8/ui-1.6.8.pom) |
| `androidx.compose.foundation:foundation-android:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/compose/foundation/foundation-android/1.6.8/foundation-android-1.6.8.pom) |
| `androidx.compose.animation:animation:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/compose/animation/animation/1.6.8/animation-1.6.8.pom) |
| `androidx.compose.animation:animation-android:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/compose/animation/animation-android/1.6.8/animation-android-1.6.8.pom) |
| `androidx.compose.animation:animation-core:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/compose/animation/animation-core/1.6.8/animation-core-1.6.8.pom) |
| `androidx.compose.foundation:foundation-layout:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/compose/foundation/foundation-layout/1.6.8/foundation-layout-1.6.8.pom) |
| `androidx.compose.foundation:foundation-layout-android:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/compose/foundation/foundation-layout-android/1.6.8/foundation-layout-android-1.6.8.pom) |
| `androidx.emoji2:emoji2:1.3.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/emoji2/emoji2/1.3.0/emoji2-1.3.0.pom) |
| `androidx.compose.material:material-icons-core-android:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/compose/material/material-icons-core-android/1.6.8/material-icons-core-android-1.6.8.pom) |
| `androidx.compose.material:material-ripple-android:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/compose/material/material-ripple-android/1.6.8/material-ripple-android-1.6.8.pom) |
| `androidx.compose.foundation:foundation:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/compose/foundation/foundation/1.6.8/foundation-1.6.8.pom) |
| `androidx.compose.material:material-icons-extended-android:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/compose/material/material-icons-extended-android/1.6.8/material-icons-extended-android-1.6.8.pom) |
| `androidx.compose.material:material-icons-core:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/compose/material/material-icons-core/1.6.8/material-icons-core-1.6.8.pom) |
| `androidx.webkit:webkit:1.11.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/webkit/webkit/1.11.0/webkit-1.11.0.pom) |
| `androidx.security:security-crypto:1.1.0-alpha06` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://dl.google.com/dl/android/maven2/androidx/security/security-crypto/1.1.0-alpha06/security-crypto-1.1.0-alpha06.pom) |
| `com.google.crypto.tink:tink-android:1.8.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://repo1.maven.org/maven2/com/google/crypto/tink/tink-android/1.8.0/tink-android-1.8.0.pom) |
| `com.google.code.gson:gson:2.8.9` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://repo1.maven.org/maven2/com/google/code/gson/gson/2.8.9/gson-2.8.9.pom) |
| `com.squareup.okhttp3:okhttp:4.12.0` | Apache-2.0（含 MPL-2.0 数据文件） | [POM](https://repo1.maven.org/maven2/com/squareup/okhttp3/okhttp/4.12.0/okhttp-4.12.0.pom) |
| `com.squareup.okio:okio:3.6.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://repo1.maven.org/maven2/com/squareup/okio/okio/3.6.0/okio-3.6.0.pom) |
| `com.squareup.okio:okio-jvm:3.6.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://repo1.maven.org/maven2/com/squareup/okio/okio-jvm/3.6.0/okio-jvm-3.6.0.pom) |
| `org.jetbrains.kotlin:kotlin-stdlib-jdk8:1.9.10` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://repo1.maven.org/maven2/org/jetbrains/kotlin/kotlin-stdlib-jdk8/1.9.10/kotlin-stdlib-jdk8-1.9.10.pom) |
| `org.jetbrains.kotlin:kotlin-stdlib-jdk7:1.9.10` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://repo1.maven.org/maven2/org/jetbrains/kotlin/kotlin-stdlib-jdk7/1.9.10/kotlin-stdlib-jdk7-1.9.10.pom) |
| `org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [POM](https://repo1.maven.org/maven2/org/jetbrains/kotlinx/kotlinx-coroutines-android/1.8.1/kotlinx-coroutines-android-1.8.1.pom) |

## 3. 许可证分组与义务

### 3.1 Apache License 2.0

- 覆盖第 2 节全部 82 个组件（OkHttp 的 MPL 数据文件除外，见 3.2）。
- 分发义务：随分发提供 Apache-2.0 许可证文本；保留版权、专利、商标与归属声明；若组件自带 `NOTICE`，需保留其内容；修改过的文件需注明修改（本项目未修改任何依赖源码）。
- 归档扫描结果：82 个坐标的 jar/aar（含 AAR 内的 `classes.jar`）中**均未发现** `META-INF/NOTICE` 或 `META-INF/LICENSE`，因此不存在需要并入的额外 NOTICE；唯一命中的 NOTICE 是 OkHttp 的 Public Suffix List 声明（见 3.2）。
- Apache-2.0 全文见第 8 节。

### 3.2 MPL-2.0：OkHttp / Public Suffix List

`com.squareup.okhttp3:okhttp:4.12.0` 内含 `okhttp3/internal/publicsuffix/NOTICE`，原文如下：

```text
Note that publicsuffixes.gz is compiled from The Public Suffix List:
https://publicsuffix.org/list/public_suffix_list.dat

It is subject to the terms of the Mozilla Public License, v. 2.0:
https://mozilla.org/MPL/2.0/
```

- 适用对象：仅 `publicsuffixes.gz` 数据文件，不改变项目其余代码的 MIT 许可；
- 获取源码：数据由 https://publicsuffix.org/list/public_suffix_list.dat 编译而来，列表公开可下载；本项目未修改该数据；
- MPL-2.0 全文：https://mozilla.org/MPL/2.0/ ；
- 该 NOTICE 已包含在 APK 内，发行版同时提供本文件。

## 4. 图标与素材

| 文件 | Material Icons 源路径 | 源文件 | 比对结果 | 许可 |
| --- | --- | --- | --- | --- |
| `ic_run_back.xml` | `navigation/arrow_back` | [源 SVG](https://raw.githubusercontent.com/google/material-design-icons/master/src/navigation/arrow_back/materialicons/24px.svg) | 几何一致（max deviation 0.000） | Apache-2.0 |
| `ic_run_close.xml` | `navigation/close` | [源 SVG](https://raw.githubusercontent.com/google/material-design-icons/master/src/navigation/close/materialicons/24px.svg) | 几何一致（max deviation 0.000） | Apache-2.0 |
| `ic_run_code.xml` | `action/code` | [源 SVG](https://raw.githubusercontent.com/google/material-design-icons/master/src/action/code/materialicons/24px.svg) | 几何一致（max deviation 0.000） | Apache-2.0 |
| `ic_run_logs.xml` | `communication/list_alt` | [源 SVG](https://raw.githubusercontent.com/google/material-design-icons/master/src/communication/list_alt/materialicons/24px.svg) | 几何一致（max deviation 0.000） | Apache-2.0 |
| `ic_run_menu.xml` | `navigation/menu` | [源 SVG](https://raw.githubusercontent.com/google/material-design-icons/master/src/navigation/menu/materialicons/24px.svg) | 几何一致（max deviation 0.000） | Apache-2.0 |
| `ic_run_refresh.xml` | `navigation/refresh` | [源 SVG](https://raw.githubusercontent.com/google/material-design-icons/master/src/navigation/refresh/materialicons/24px.svg) | 几何一致（max deviation 0.000） | Apache-2.0 |
| `ic_run_reload.xml` | `action/autorenew` | [源 SVG](https://raw.githubusercontent.com/google/material-design-icons/master/src/action/autorenew/materialicons/24px.svg) | 几何一致（max deviation 0.000） | Apache-2.0 |

**比对方法**：从 `google/material-design-icons` 仓库 `master` 分支下载对应 `materialicons/24px.svg`（2026-12-23 抓取），解析 SVG `path` 的 `d` 属性与本地 VectorDrawable 的 `android:pathData`，将相对/绝对命令、H/V 简写与贝塞尔曲线统一换算为绝对坐标并按每段 24 个采样点展开，双向计算最近点距离；7 个图标的双向最大偏差均为 **0.000**（视口 24×24），判定为同一字形。因此按 Apache-2.0 署名。

- 图标版权：Copyright Google LLC，Material Design Icons，Apache License 2.0，源仓库 https://github.com/google/material-design-icons 。
- `ic_launcher_foreground.xml`、`ic_launcher_background.xml` 为项目自绘的几何图形（矩形色块），不在上述比对范围内，按项目自有资源处理。
- `app/src/main/assets`、`res/font`、`res/raw` 不存在；应用不含第三方字体、图片、音效或示例模块。

## 5. 项目自身许可

- 本项目以 **MIT License** 发布，版权人 `Copyright (c) 2026 Tommy`，全文见仓库根目录 `LICENSE`。
- MIT 许可证仅授予著作权层面的使用、修改与分发权利，**不授予商标权**；“愿望魔方 / ModuleForge”名称、应用图标与标识不随 MIT 授权，二次分发时请勿暗示官方背书。
- 仓库公开地址：https://github.com/TommyCaiyi/ModuleForge 。

## 6. 测试组件附录（不随 APK 分发）

以下 140 个坐标来自 `debugUnitTestRuntimeClasspath`，仅用于单元测试与 Robolectric 测试构建，**不会进入发布 APK**。其中 81 个与 runtime 重叠，列在此处是为了完整披露测试链路的许可证。

| 组件（groupId:artifactId:version） | 许可证 |
| --- | --- |
| `junit:junit:4.13.2` | [EPL-1.0](https://www.eclipse.org/legal/epl-v10.html) |
| `org.hamcrest:hamcrest-core:1.3` | [BSD-3-Clause](https://opensource.org/licenses/BSD-3-Clause) |
| `org.json:json:20240303` | [Public Domain](https://creativecommons.org/publicdomain/mark/1.0/) |
| `com.squareup.okhttp3:mockwebserver:4.12.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `com.squareup.okhttp3:okhttp:4.12.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `com.squareup.okio:okio:3.6.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `com.squareup.okio:okio-jvm:3.6.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `org.jetbrains.kotlin:kotlin-stdlib-jdk8:1.9.10` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `org.jetbrains.kotlin:kotlin-stdlib-jdk7:1.9.10` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `org.jetbrains.kotlin:kotlin-stdlib:1.9.24` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.compose:compose-bom:2024.06.00` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.compose.ui:ui-test-junit4-android:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.annotation:annotation-jvm:1.8.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.collection:collection-jvm:1.4.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.annotation:annotation-experimental:1.4.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.interpolator:interpolator:1.0.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.lifecycle:lifecycle-runtime-android:2.8.2` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.annotation:annotation:1.8.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.arch.core:core-common:2.2.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.arch.core:core-runtime:2.2.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.lifecycle:lifecycle-common:2.8.2` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.lifecycle:lifecycle-common-jvm:2.8.2` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:1.8.1` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `org.jetbrains:annotations:23.0.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `org.jetbrains.kotlinx:kotlinx-coroutines-bom:1.8.1` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.profileinstaller:profileinstaller:1.3.1` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.concurrent:concurrent-futures:1.1.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.startup:startup-runtime:1.1.1` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.tracing:tracing:1.0.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `org.jetbrains.kotlinx:kotlinx-coroutines-core:1.8.1` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.versionedparcelable:versionedparcelable:1.1.1` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.lifecycle:lifecycle-viewmodel-android:2.8.2` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.core:core:1.13.1` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.lifecycle:lifecycle-livedata-core:2.8.2` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.lifecycle:lifecycle-viewmodel:2.8.2` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.savedstate:savedstate:1.2.1` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.activity:activity-ktx:1.9.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.activity:activity:1.9.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.lifecycle:lifecycle-runtime-ktx-android:2.8.2` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.lifecycle:lifecycle-runtime:2.8.2` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.savedstate:savedstate-ktx:1.2.1` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.compose.runtime:runtime-android:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.collection:collection:1.4.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.compose.runtime:runtime-saveable-android:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.compose.runtime:runtime:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.compose.ui:ui-android:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.autofill:autofill:1.0.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.compose.runtime:runtime-saveable:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.compose.ui:ui-geometry:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.compose.ui:ui-geometry-android:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.compose.ui:ui-util:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.compose.ui:ui-util-android:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.compose.ui:ui-graphics:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.compose.ui:ui-graphics-android:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.compose.ui:ui-unit:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.compose.ui:ui-unit-android:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.compose.ui:ui-text:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.compose.ui:ui-text-android:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.customview:customview-poolingcontainer:1.0.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.compose.ui:ui-test:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.compose.ui:ui-test-android:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.compose.ui:ui:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.test:monitor:1.6.1` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.test:annotation:1.0.1` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.test.espresso:espresso-core:3.5.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.test:core:1.5.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.test.services:storage:1.4.2` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.test:runner:1.5.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `com.squareup:javawriter:2.1.1` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `javax.inject:javax.inject:1` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `org.hamcrest:hamcrest-library:1.3` | [BSD-3-Clause](https://opensource.org/licenses/BSD-3-Clause) |
| `org.hamcrest:hamcrest-integration:1.3` | [BSD-3-Clause](https://opensource.org/licenses/BSD-3-Clause) |
| `org.jetbrains.kotlinx:kotlinx-coroutines-test-jvm:1.8.1` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.test.ext:junit:1.1.5` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `org.robolectric:robolectric:4.12.2` | [MIT](https://opensource.org/licenses/MIT) |
| `org.conscrypt:conscrypt-openjdk-uber:2.5.2` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.test.espresso:espresso-idling-resource:3.5.1` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `org.robolectric:annotations:4.12.2` | [MIT](https://opensource.org/licenses/MIT) |
| `org.robolectric:junit:4.12.2` | [MIT](https://opensource.org/licenses/MIT) |
| `org.robolectric:sandbox:4.12.2` | [MIT](https://opensource.org/licenses/MIT) |
| `org.robolectric:utils:4.12.2` | [MIT](https://opensource.org/licenses/MIT) |
| `org.robolectric:pluginapi:4.12.2` | [MIT](https://opensource.org/licenses/MIT) |
| `com.google.guava:guava:31.1-jre` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `com.google.guava:failureaccess:1.0.1` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `com.google.guava:listenablefuture:9999.0-empty-to-avoid-conflict-with-guava` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `com.google.code.findbugs:jsr305:3.0.2` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `org.checkerframework:checker-qual:3.12.0` | [MIT](https://opensource.org/licenses/MIT) |
| `com.google.errorprone:error_prone_annotations:2.11.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `com.google.j2objc:j2objc-annotations:1.3` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `javax.annotation:javax.annotation-api:1.3.2` | [CDDL-1.1 + GPLv2 with Classpath Exception](https://opensource.org/licenses/CDDL-1.1) |
| `com.google.errorprone:error_prone_annotation:2.19.1` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `org.robolectric:shadowapi:4.12.2` | [MIT](https://opensource.org/licenses/MIT) |
| `org.robolectric:utils-reflector:4.12.2` | [MIT](https://opensource.org/licenses/MIT) |
| `org.ow2.asm:asm:9.7` | [BSD-3-Clause](https://opensource.org/licenses/BSD-3-Clause) |
| `org.ow2.asm:asm-commons:9.7` | [BSD-3-Clause](https://opensource.org/licenses/BSD-3-Clause) |
| `org.ow2.asm:asm-tree:9.7` | [BSD-3-Clause](https://opensource.org/licenses/BSD-3-Clause) |
| `org.ow2.asm:asm-util:9.7` | [BSD-3-Clause](https://opensource.org/licenses/BSD-3-Clause) |
| `org.ow2.asm:asm-analysis:9.7` | [BSD-3-Clause](https://opensource.org/licenses/BSD-3-Clause) |
| `org.robolectric:resources:4.12.2` | [MIT](https://opensource.org/licenses/MIT) |
| `com.google.auto.value:auto-value-annotations:1.10.4` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `org.robolectric:plugins-maven-dependency-resolver:4.12.2` | [MIT](https://opensource.org/licenses/MIT) |
| `org.robolectric:shadows-framework:4.12.2` | [MIT](https://opensource.org/licenses/MIT) |
| `org.robolectric:nativeruntime:4.12.2` | [MIT](https://opensource.org/licenses/MIT) |
| `org.robolectric:nativeruntime-dist-compat:1.0.10` | [MIT](https://opensource.org/licenses/MIT) |
| `org.robolectric:shadows-versioning:4.12.2` | [MIT](https://opensource.org/licenses/MIT) |
| `com.almworks.sqlite4java:sqlite4java:1.0.392` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `com.ibm.icu:icu4j:74.2` | [Unicode/ICU License](https://github.com/unicode-org/icu/blob/main/LICENSE) |
| `org.bouncycastle:bcprov-jdk18on:1.77` | [Bouncy Castle Licence](https://www.bouncycastle.org/licence.html) |
| `androidx.compose.ui:ui-tooling-android:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.compose.animation:animation:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.compose.animation:animation-android:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.compose.animation:animation-core:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.compose.animation:animation-core-android:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.compose.foundation:foundation-layout:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.compose.foundation:foundation-layout-android:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.compose.material:material-android:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.compose.foundation:foundation:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.compose.foundation:foundation-android:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.emoji2:emoji2:1.3.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.compose.material:material-icons-core:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.compose.material:material-icons-core-android:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.compose.material:material-ripple:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.compose.material:material-ripple-android:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.compose.ui:ui-tooling-data:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.compose.ui:ui-tooling-data-android:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.compose.ui:ui-tooling-preview:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.compose.ui:ui-tooling-preview-android:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.core:core-ktx:1.13.1` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.activity:activity-compose:1.9.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.lifecycle:lifecycle-runtime-ktx:2.8.2` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.lifecycle:lifecycle-viewmodel-compose:2.8.2` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.lifecycle:lifecycle-viewmodel-compose-android:2.8.2` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.lifecycle:lifecycle-viewmodel-savedstate:2.8.2` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.compose.material3:material3-android:1.2.1` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.compose.material:material-icons-extended-android:1.6.8` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.webkit:webkit:1.11.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.security:security-crypto:1.1.0-alpha06` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `com.google.crypto.tink:tink-android:1.8.0` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `com.google.code.gson:gson:2.8.9` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1` | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |

> 测试链路包含 EPL-1.0（JUnit）、CDDL-1.1 + GPLv2 with Classpath Exception（`javax.annotation-api`，Robolectric 传递依赖）等弱 copyleft 组件；它们只在测试编译/运行期存在，不随应用分发。

## 7. 其他许可证文本与链接

| 许可证 | 链接 |
| --- | --- |
| MIT | https://opensource.org/licenses/MIT |
| Apache-2.0 | https://www.apache.org/licenses/LICENSE-2.0 |
| MPL-2.0 | https://mozilla.org/MPL/2.0/ |
| EPL-1.0 | https://www.eclipse.org/legal/epl-v10.html |
| CDDL-1.1 | https://opensource.org/licenses/CDDL-1.1 |
| BSD-3-Clause | https://opensource.org/licenses/BSD-3-Clause |
| Unicode/ICU License | https://github.com/unicode-org/icu/blob/main/LICENSE |
| Bouncy Castle Licence | https://www.bouncycastle.org/licence.html |
| Public Domain（CC0 1.0 通用标识） | https://creativecommons.org/publicdomain/mark/1.0/ |

## 8. Apache License 2.0 全文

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

## 9. 缺失 POM 组件的核实记录

| 组件 | 本地证据 | 远程核实（2026-12-23） | 结论 |
| --- | --- | --- | --- |
| `com.google.guava:guava:31.1-jre` | jar 内无 LICENSE 文件 | Maven Central 父 POM `com.google.guava:guava-parent:31.1-jre` 的 `<licenses>` 为 Apache License 2.0；官方仓库 LICENSE 首行为 Apache License 2.0 | Apache-2.0（仅测试） |
| `com.ibm.icu:icu4j:74.2` | jar 内 `LICENSE` 首行 “UNICODE LICENSE V3” | Maven Central 父 POM `com.ibm.icu:icu4j-root:74.2` 声明 “Unicode/ICU License” | Unicode/ICU License（仅测试） |
| `org.hamcrest:hamcrest-core/library/integration:1.3` | 三个 jar 内均含 `LICENSE.txt`，首行 “BSD License” | Maven Central 父 POM `org.hamcrest:hamcrest-parent:1.3` 声明 “New BSD License” | BSD-3-Clause（仅测试） |
| `com.google.auto.value:auto-value-annotations:1.10.4` | jar 内无 LICENSE 文件 | Maven Central 父 POM `com.google.auto.value:auto-value-parent:1.10.4` 声明 “Apache 2.0”；官方仓库 LICENSE 首行为 Apache License 2.0 | Apache-2.0（仅测试） |
| `com.google.guava:listenablefuture:1.0` | jar 内无 LICENSE 文件 | Maven Central POM 的父级 `com.google.guava:guava-parent:26.0-android` 声明 “The Apache Software License, Version 2.0” | Apache-2.0（runtime） |

## 10. 变更记录

| 日期 | 版本 | 说明 |
| --- | --- | --- |
| 2026-12-23 | 1.3.3（72） | 正式版：覆盖 `releaseRuntimeClasspath` 全部 82 个坐标；补齐 5 个缺失 POM 的核实记录；并入 OkHttp Public Suffix List 的 MPL-2.0 NOTICE；7 个图标完成与 Material Icons 源文件的几何比对并按 Apache-2.0 署名；测试坐标 140 个单列附录。 |

## 11. 维护约定

- 依赖升级或新增组件后，重新执行第 1 节的两条命令并更新本文件；
- 新增字体、图片、音效或示例代码时，在此登记来源与许可证；
- 本文件是技术性合规材料，不构成法律意见。
