> **历史参考（已过期）**：本文件为 v6.0.7 首发交接指令，仅保留历史记录；当前以 `main`（Android 6.1.0 / iOS 1.2.0 in `ios/`）+ GitHub Actions 双 CI 为准，`ios` 分支已冻结，勿再按本文件重发 v6.0.7。

# 给负责 GitHub 发布的 Agent

目标是在用户指定的 GitHub 账户创建或更新 Vernier 仓库，并发布 `v6.0.7`。开始前读取 README、技术文档、第三方声明和本页。使用用户授权的账户及仓库名，位置有歧义时向用户确认。若目标仓库已有提交，先读取历史，再决定合并方式，避免覆盖现有分支或标签。

## 1. 发布前

- 解压后以 `Vernier/` 为仓库根目录，核对版本、包名、证书与 `release/SHA256SUMS`。
- 本包未替仓库所有者授予一个开源许可证。请确认所有者选定的许可及署名，再把正式文本写入根目录 `LICENSE`；对于有独立授权的字体、图标等素材，确认范围并保留各自声明。对可再许可的项目自有代码，MIT 是一个可选方案。没有明确授权时，可先完成本地提交和发布准备。
- 根 README 的 Release 入口可在确定仓库 URL 后链接至 `https://github.com/OWNER/REPO/releases/tag/v6.0.7`。
- 只需进行包体校验和常规构建检查；无需额外搭建模拟器。

## 2. 推送源码与发布

1. 将 `release/` 的三个文件复制到仓库外临时目录。APK 与 SHA 清单作为 Release 资产，仓库源码提交应排除这两个文件。Release 说明可并入 `CHANGELOG.md`。
2. 审查 Git staged 文件，确保不含签名私钥、密码、本地路径配置、缓存和历史二进制。提交并推送到用户指定仓库的默认分支。
3. 使用原版 `Vernier-6.0.7-release.apk` 和 `SHA256SUMS`，从对应源码提交创建 `v6.0.7`。示例命令：

```sh
gh release create v6.0.7 "$ASSETS/Vernier-6.0.7-release.apk" "$ASSETS/SHA256SUMS" \
  --repo OWNER/REPO --target COMMIT_SHA --title "Vernier 6.0.7" \
  --notes-file "$ASSETS/RELEASE_NOTES.md"
```

## 3. 完成时

核对 GitHub 默认分支、tag、Release 与资产下载链接。下载 APK 比对 SHA-256。返回仓库主页、Release 页和 APK 下载链接。若对 APK 有任何疑问，以包内原版及已记录证书为准。
