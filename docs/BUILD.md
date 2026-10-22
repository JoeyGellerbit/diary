# 开发与构建

目标手机为荣耀 500 Pro、MagicOS 10（用户提供）；手机未连接电脑，最终真机安装验收由用户进行。

## 固定基线

| 工具 | 版本 |
| --- | --- |
| JDK | 17 |
| Gradle | 8.11.1 |
| Android Gradle Plugin | 8.9.2 |
| Kotlin / Compose 编译插件 | 2.1.20 |
| KSP | 2.1.20-1.0.32 |
| Compose BOM | 2025.04.01 |
| Room | 2.7.1 |
| 最低 / 编译 / 目标 API | 26 / 35 / 35 |

设置 `JAVA_HOME` 指向 JDK 17，设置 `ANDROID_HOME` 或本机 `local.properties` 指向 SDK。安装 `platforms;android-35`、`build-tools;35.0.0`、`platform-tools`。本机工具链及缓存可放在被 Git 忽略的 `.local/` 下。

```powershell
. .\scripts\use-local-tools.ps1 # 使用本项目 .local 内的工具链时执行
.\gradlew.bat assembleDebug
.\gradlew.bat testDebugUnitTest
```

构建下载依赖需要网络；安装后的应用运行完全离线。

源码、规格和构建配置纳入 Git；功能完成并通过对应检查后单独提交，不自动 push。密钥、本机路径、构建缓存、APK 和用户日记不纳入 Git。

工具兼容性依据：[AGP 8.9](https://developer.android.com/build/releases/agp-8-9-0-release-notes)、[Kotlin 2.1.20](https://kotlinlang.org/docs/whatsnew2120.html)。
