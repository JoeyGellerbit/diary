# 日记 1.2.6

2026-10-28，versionCode `10`，沿用原应用标识和签名，可覆盖安装现有版本。

- [安装 APK](diary-1.2.6.apk)：9,033,660 字节。
- SHA-256：`b07b1a6e65a11d6dd41a884d7f89d3c3bfd72d5f09665919206e2e35a2d7f7c0`，另见 [SHA256SUMS](SHA256SUMS)。
- 标题使用用户原压缩包中的方正小标宋简体 `FZXBSJW.TTF`，字号为 20sp，界面采用 Bold 字重加粗，编辑及阅读状态均保持居中。原始 Regular 字体文件未修改。
- 正文仍为 17sp，首页样式保持原样；字体来源见 [FONTS.md](../../docs/FONTS.md)。

按用户要求仅构建签名 APK，跳过 Lint，未运行单元测试、界面测试、模拟器或安装验证。现有测试预期已同步但未执行。构建记录为 `.local/title-bold-xiaobiaosong-build.log`。

2026-10-28，用户明确反馈“ok了，归档吧”，据此记录本版用户验收通过。该结论来自用户反馈，未新增开发侧测试或真机日志。`add-diary-titles` 的最终规格已同步，变更归档于 [2026-10-28-add-diary-titles](../../openspec/changes/archive/2026-10-28-add-diary-titles/)。
