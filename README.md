# 日记

供个人安装使用的安卓本地日记 App，支持每天一篇、普通文字与图片交错编辑、自动保存、日期查找及图片预览。全部内容保存在手机上，应用没有 INTERNET 权限，不使用账号、云服务、统计或广告。

首版不提供备份恢复和应用锁。卸载、清除应用数据或设备损坏可能使日记永久丢失；请使用手机锁屏保护本机内容。

## 源码与构建

- `app/src/main/`：发布应用代码与资源。
- `app/src/test/`：数据持久化和自动保存回归测试。
- `app/src/androidTest/`：安卓界面、重建和代表数据集验收。
- `app/schemas/`：数据库 schema，后续升级必须保留数据，不使用破坏性迁移。
- `openspec/specs/`：已验收功能的正式需求规格，供后续开发参照。
- `openspec/changes/archive/2026-10-22-first-usable-android-diary/`：首版规划、设计与已完成任务的归档记录。
- [构建说明](docs/BUILD.md)：固定工具版本与本地构建方法。
- [验收记录](docs/VALIDATION.md)：自动测试、模拟器证据及用户手机验收确认。
- [1.0.0 交付说明](releases/1.0.0/README.md)：APK、哈希与版本对应关系。

所有开发工具和缓存集中在被 Git 忽略的 `.local/`，不属于 APK 运行依赖。功能通过必要验证后分别提交 Git，不自动 push。

## 发布签名

在本机首次运行 `scripts/create-release-key.ps1` 创建个人签名，再运行 `gradlew.bat assembleRelease`。脚本拒绝覆盖已有密钥。构建说明中的本机工具环境需要提前加载。

密钥及其密码配置保存在 `.local/signing/`，不进入 Git；请保留这两个文件并由项目持有人保管。后续版本沿用相同应用标识和签名并提高版本号；遗失签名后无法对现有安装直接覆盖升级。

使用 `scripts/verify-apk.ps1 -ApkPath <APK路径>` 核验发布包签名、权限、备份资源和对齐。
