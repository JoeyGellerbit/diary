# 日记 1.2.5

2026-10-28，versionCode `9`，沿用原应用标识和签名，可覆盖安装现有版本。

- [安装 APK](diary-1.2.5.apk)：8,722,660 字节。
- SHA-256：`6ea82011b1d1ee2b31c9d8b0564c4d31e7450c7f3790a7ee3fa4fb6a4659cbcd`，另见 [SHA256SUMS](SHA256SUMS)。
- 标题改用用户原压缩包中的方正黑体简体 `FZHTJW.TTF`（字体名称 `FZHei-B01S`），字号为 20sp，编辑及阅读状态保持居中。
- 正文仍为 17sp，首页样式保持原样；字体来源见 [FONTS.md](../../docs/FONTS.md)。

按用户要求仅构建签名 APK，跳过 Lint，未运行单元测试、界面测试、模拟器或安装验证。现有测试预期已同步但未执行。构建记录为 `.local/title-heiti-build.log`。
