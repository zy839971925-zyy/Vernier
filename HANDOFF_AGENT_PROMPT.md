> **历史归档（已过期）**：本文件为 v6.0.7 首发交接指令，仅保留历史记录；当前以 `main`（Android 6.1.4 / iOS 1.3.1）与 [构建、签名与发布](docs/BUILD.md) 为准。不要按本文件重发版。

# 历史交接材料（归档）

- v6.0.7 的发布步骤、`release/RELEASE_NOTES.md` 与当时交接包背景保存在 [CHANGELOG.md](CHANGELOG.md) 的历史条目与 Git 历史中。
- 当前发版请走：代码 → CI 双绿 → 核对签名与 SHA256SUMS → tag + Release（只上传正式签名 APK 与 unsigned IPA）→ 更新 README 下载入口。
- 本文件不再维护；如需追溯，以 Git 历史（`git log --follow -- HANDOFF_AGENT_PROMPT.md`）为准。
