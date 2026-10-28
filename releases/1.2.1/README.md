# 日记 1.2.1

2026-10-28，versionCode `5`，沿用原应用标识和签名，可直接覆盖安装 1.2.0 及更早版本。

- [安装 APK](diary-1.2.1.apk)：`7,158,744` 字节。
- SHA-256：`448bb097c88e3046c5a63dca49884125947d073903d9139051d4b42b5d4929f8`，另见 [SHA256SUMS](SHA256SUMS)。
- 编辑状态的标题和“无标题”提示改为居中、系统衬线字体，字号与正文同为 17sp；阅读页与首页保持原样。

本次为局部样式调整，仅运行 `assembleRelease --offline` 并在 API 35 模拟器、1.3 倍字号下目视核对已填写标题与空标题提示。使用相同中文作为标题和正文，确认字体有区别、字号相同且标题居中。首次检查发现输入框内部仍靠左，补充内部容器对齐后重新构建和复验通过；未重复单元测试或整套界面测试。

本机截图：`.local/verification/title-style-filled-final.png`、`title-style-empty-final.png`；构建记录：`.local/title-style-build-final.log`。手机实际显示待用户验收，变更仍未归档。
