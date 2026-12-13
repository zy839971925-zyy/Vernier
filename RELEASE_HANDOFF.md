# Vernier 7.1.0 · 构建与发版交接

**这是完整候选源码，不是安装包，也不是已发布的分支。** 仓库 [zy839971925-zyy/Vernier](https://github.com/zy839971925-zyy/Vernier)，双端都在 `main`。不切换旧 `ios` 分支。候选版本以代码中的版本号为准。

| 核对项 | 本包内容 |
|---|---|
| 上游基线 | [baaa0899f9c8d5229223c821c3bf47b9643dce7c](https://github.com/zy839971925-zyy/Vernier/commit/baaa0899f9c8d5229223c821c3bf47b9643dce7c)，此前的 v7.0.0 指向 57653000d37d661c614f3260eefc1d4e50c05b9d |
| 本地实现提交 | 5dfd3770236572d5653fe44bf083bb97565fd9ba；其父提交 12b4c46aa98c63404794939a3a49fc50be7f3ce9 整合此前五项修复。随后的交接提交只动说明和验收材料。ZIP 注释保存最终本地提交号，可用 `unzip -z` 查。远端没有这些本地对象。 |
| Android | `7.1.0-Vernier` / 28，包名 `com.vernierweather.app`；最低 API 26，target 35。 |
| iOS / iPadOS | `7.1.0` / 11，主应用 `com.vernierweather.app`；最低 iOS 17。小组件扩展仍未接入生成工程，不能宣称已交付。 |
| 发版边界 | **没有**推送、打 tag、签名或发 Release。候选 `v7.1.0` 未预留。历史 7.0 恢复指令和旧提示词只供查证，不要克隆旧 bundle 或复用旧标签。 |

## 1. 同步，避免覆盖新提交

1. 在隔离目录核对交付的 ZIP SHA-256，解压后根为 `Vernier-main/`。包含隐藏的 `.github/`；无 `.git`。不要在解压目录创建没有历史的分支再覆盖 GitHub。
2. 新克隆目标仓库、核对 owner/repo 和当前帐号权限，fetch 最新分支和标签。确认上方基线是 `origin/main` 的祖先。**先在基线新建临时分支**，将本包内容（包括点文件）复制到这个干净工作树，保留克隆的 `.git`。本包没有删除任何基线文件。核对 `git diff --check`、新增文件和二进制差异，再提交导入。
3. 从最新 `origin/main` 建候选分支，cherry-pick 导入提交；远端有增量时逐处合并并保留上游。不要以旧副本整树覆盖新 main。遇到历史重写、来源不符、无法安全解决的冲突或签名身份变化，应停在候选分支说明原因。
4. 复查 Git tags、GitHub Releases（含草稿）、已有包和构建号。如果 7.1.0 已占用、已变旧或两个构建号之一不再递增，选下一个未占用且高于现存版本的正式版本，同时更新 Android、iOS 两处版本、相应文档和发布文件名，再重跑检查。绝不删改旧 tag、Release 或资产。

## 2. 构建前复核

在根目录运行下列只读检查。第二条可追加 `--svg /tmp/vernier-atlas.svg` 写出**新的**点阵检查图；它不是设备截图。

~~~sh
python3 -I scripts/verify_project.py --stage preflight
python3 -I scripts/check_motion.py
~~~

- Android：JDK 17、SDK Platform 35 / Build Tools 35.0.0，使用仓库自带 Wrapper；`./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease`。确认 release 开启压缩后的冷启动、字体、序列化和数据源。检查 `gradlew` 可执行位；解压器若丢掉权限，按上游恢复，勿把本机路径、凭据、日志或构建产物加入 Git。
- iOS：macOS + Xcode 26 或更新、XcodeGen ≥ 2.42。在 `ios/` 运行 `xcodegen generate`，用 `xcrun simctl list devices available` 选择实际可用的 iPhone 和 iPad 模拟器，分别执行下式。再按照 `.github/workflows/build-ios.yml` 归档或生成 unsigned 设备包。必须让 Swift 类型检查、MSL 编译、资源加载及 XCTest 真正通过，不能只做 `-list` 或仅生成工程。

~~~sh
xcodebuild test -project Vernier.xcodeproj -scheme Vernier -configuration Debug -destination "platform=iOS Simulator,id=$SIM_UDID"
~~~

**关键门槛：** 用 [设备验收卡](docs/motion/DEVICE.md) 和 [离线用例](docs/motion/fixture.json) 对照上版。夹具是调试输入合同，不是业务数据，也不能接入正式包。至少检查：

- 23:00→00:00→23:00、松手后 40–80 ms 反抓、边界长按、快速反向。指针、分钟刻度和时间带不能各自跳转。预测拨动最多额外一格；雷达无惯性跳帧。取消不触发额外选中。
- 西风转东风时检查云和雨尾连续、雨雪过渡与点阵 9.375 s 循环接缝。减少动态、减弱闪烁或关闭雷电后检查天空和点阵，前后台及省电恢复无积压追帧。
- iPad 横窗 600 pt 高，按有效宽 750→719→721→702→719→725→740 pt 试，预期双/双/双/单/单/单/双。中等横窗冷启 720，进入 736、退出 704；留意安全边距、260 pt 右栏底线、辅助字号及竖屏。非当前时刻选择不能丢失。iPhone 横竖切换另测。
- 签名设备在相同场景分别有/无 Debug 参数 `-VernierForceSDR`，记录屏幕余量与同曝光高光对比。用 Instruments / Perfetto 对比空闲和暴雨、快速拨动、发热时的超时帧及恢复。没有设备不能把效果或帧率写成已实测；缺测项记入验收单，观察到闪烁、崩溃或跳选则先修复并重测。
- 默认 Open-Meteo；和风 BYOK 只用已授权的测试条件，核对归属原文在各端点、缓存、失败回退后的显示与来源。旧警报不能冒充实时警报。雷达瓦片失败≠零降水，网格缺单元或错时不能合成一片晴空。仅观测、仅预报、混合、两路皆无分别测。核对 RainViewer、Esri/OSM 实际底图及授权；双来源提示不是逐瓦片证据。保留 LICENSE、THIRD_PARTY_NOTICES 和字体许可，勿带真实密钥或个人位置。

## 3. 推送与发布

- 获得用户对目标仓库的发布授权后，先完成可执行的本地预检，再通过允许的候选分支、手动 Actions 或受保护的合并流程执行双端 CI。若签名只在 Actions 中可用，不要导出密钥到本地。main 更新必须快进或经仓库要求的 PR，禁止强推。两条现有工作流只构建并上传 Actions 产物，不会自动创建正式 Release。合并后核对两个绿色 run **均属于最终同一个提交**，不是先前的候选 SHA。
- Android 只允许通过正式证书指纹校验的签名 APK。核对签名步骤 `signed=true`、`apksigner verify --verbose --print-certs`、包名、版本、升级兼容性和对应签名校验和。debug、未签名或证书漂移一律不能提升为 Release。
- iOS 导出先统一到 `Vernier.ipa`，检查归档后按真实模式命名。签名标记不是验签，需检查 `codesign --verify --deep --strict`、团队、配置描述、分发渠道及有效期。当前 development 签名仅供内部验证，不能公开当成分发签名。延续上一版的 unsigned 路径时明确命名 `Vernier-7.1.0-unsigned.ipa`，说明需重签、不能直接安装。不得上传带有内部 profile、设备标识或密钥的文件。
- 只有双端构建和测试成功、Android 签名通过、iOS 模式及可分享范围核清后，才从最终 SHA 创建未被使用的新 tag 和 Release。按最终文件名生成 SHA256SUMS，复核下载内容。源码归档以合并后提交为准，不直接把此次交接包当作发布资产。回传 Release URL、tag / SHA、两条 CI 链接、各资产状态与 SHA-256、真机未测项。遇到失败回传具体步骤，不要把失败包装成发布成功。

## 本次已做与未做

- Linux 下 JDK 21、Kotlin 2.1.0（JVM target 17）直接编译应用 Kotlin 源和四组 JUnit。Android 35 类库、Compose / serialization 插件，临时资源 ID 和版本常量，JVM 使用 Desktop runtime 1.7.3。**54/54 通过**，含 5 个在上一整合版本先失败的手势/点阵回归。仅剩原有两条触觉开关弃用警告。不是 Gradle、AAPT、ART 或安装包验证。
- 引擎重新导出 12 态 × 885 点 × 240 动帧 + 静态帧的 VMA1；复读全部帧、检查水平映射和低亮度点阵预览。循环边界前 1 微秒与边界的最大归一化亮度差约 0.000024，来自标量复核。虚拟脉冲 60/90/120/144 Hz、255 ms 0→8 格吸附分别 16/23/31/37 次更新，无相邻位置重复。这些数字均不表示真机 FPS。
- 仓库静态预检通过；36 个 Swift 文件（含测试、扩展）语法解析未报错；Android 19 个着色器参数与写入名一致，Swift/Metal 9 个向量字段顺序一致。中等窗口 4,815 组宽高/历史状态做过公式检查。对 C++ 单精度中性灰复刻的 Metal 色调函数做了四档 × 400,001 点单调性检查，不是 GPU 实测。
- **未完成**：本环境没有完整 Android SDK 或 Xcode。未做正式 Gradle 构建、XCTest、MSL/AGSL 设备编译、签名、真机窗口/触觉/帧率/发热/EDR、在线付费 API、真实 Actions 或发布。以上各项在后续环境核验。
