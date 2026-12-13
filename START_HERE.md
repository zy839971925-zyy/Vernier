# Vernier 7.0 — 工程入口 (`START_HERE.md`)

> **7.0 历史文档。** 当前 7.1.0 候选交付是完整源码 ZIP，不包含旧 Git bundle，发版只看 [RELEASE_HANDOFF.md](RELEASE_HANDOFF.md)。请勿执行以下旧恢复或发布步骤。

**Vernier（游标）7.0** 是双端原生气象仪器工程升级版本（基线提交 `0a1580f`），完整保留机械 120 刻度转盘、时间轴直联、点阵天气引擎与扁平发丝线仪表设计语言，不附带 APK/IPA 构建产物、局部缓存或真实凭据。

## 版本标识

| 平台 | 版本名 | 构建号 | 关键入口 |
| --- | --- | --- | --- |
| Android (`app/`) | `7.0.0-Vernier` | `versionCode = 27` | [app/build.gradle.kts](app/build.gradle.kts) |
| iOS / iPadOS (`ios/`) | `7.0.0` | `CURRENT_PROJECT_VERSION = 10` | [ios/project.yml](ios/project.yml) |

## 从交付压缩包恢复工作区

### 1. 使用 `Vernier-7.0-GitHub-Repository.zip`（推荐，保留完整 Git 历史）

```bash
unzip Vernier-7.0-GitHub-Repository.zip -d Vernier-7.0-repo-bundle
cd Vernier-7.0-repo-bundle
git clone vernier-7.0.bundle Vernier
cd Vernier
git checkout main
python3 -B scripts/verify_project.py --stage preflight --no-env
```

如需推送到新的或授权的 GitHub 仓库：

```bash
git remote set-url origin <your-authorized-github-repo-url>
git push origin main
```

> 仓库内不预置任何个人 GitHub Token、签名证书或和风天气私钥/API Key。

### 2. 使用 `Vernier-7.0-Full-Source.zip`（纯净源码目录）

```bash
mkdir Vernier-7.0-src && unzip Vernier-7.0-Full-Source.zip -d Vernier-7.0-src
cd Vernier-7.0-src
python3 -B scripts/verify_project.py --stage preflight --no-env
```

## 阅读顺序（避免重复跳转）

1. [AGENTS.md](AGENTS.md) —— 仓库开发规范与非伪造气象数据约束
2. [HANDOFF.md](HANDOFF.md) —— 7.0 架构决策、风险提示、WidgetKit 暂存说明与四级验证矩阵
3. [CHANGELOG.md](CHANGELOG.md) —— Vernier 7.0 真实工程变更记录
4. [BUILD_AGENT_PROMPT.md](BUILD_AGENT_PROMPT.md) —— 下一位云端构建 / 验收 / 发版 Agent 执行提示词
5. [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)、[docs/BUILD.md](docs/BUILD.md)、[docs/QA.md](docs/QA.md) —— 双端架构与 CI 构建说明
