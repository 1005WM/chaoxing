# Android 验证记录

更新：2026-11-17。后续 UI 与真实账号登录/会话恢复结果见 [ANDROID_UI_VALIDATION.md](ANDROID_UI_VALIDATION.md)；下文保留初次工具链验证边界。本轮仅修改本地工作区，未执行 commit、push、真实签到、签退或上传。iOS 的历史结果见 [VALIDATION.md](VALIDATION.md)，不能当作 Android 线上验证结果。

## 环境

- JDK 17.0.21（Zulu），Gradle 8.10.2，AGP 8.7.3，Kotlin 2.0.21。
- Android SDK Platform 35、Build Tools 35.0.0、Platform Tools、Emulator 37.2.13。
- Pixel 7 配置的独立 ARM64 Google APIs / Android 15（API 35）模拟器。
- JDK 与 Gradle 归档已核对供应商 SHA-256。Gradle Wrapper 由 Gradle 8.10.2 生成，配置包含分发包 SHA-256。
- SDK 与系统镜像许可经用户确认后接受。未修改全局 Java、Xcode 或签名配置。

## 已修复的问题

1. `ChaoxingCookiePolicy` 在内联 lambda 中使用 `continue`，导致当前 Kotlin 配置编译失败；改为普通条件分支，保留过期 Cookie 的剔除行为。
2. `CxFlowRow` 对外暴露实验性的 `FlowRowScope`，导致多处 UI 调用无法编译；外部接收者改为稳定的 `RowScope`，实验 API 仅在包装器内部使用。
3. 课程刷新收到认证错误后，重试解析失败会再次登录；现在单次刷新最多重新认证一次。MockWebServer 回归先复现了两次登录，再验证修复后一次登录、两次课程请求。
4. 切换学校 FID 未清空云盘令牌缓存；现在同时失效旧令牌，新增回归先失败后通过。
5. 应用层测试辅助类无法访问外层样例方法，导致测试不能编译；改为内部类。损坏文件保护测试以正常恢复后的保存次数为基准，验证进入阻断状态后不再写入。
6. 补齐 Gradle Wrapper，忽略 Kotlin 本地构建缓存。补充 Android 云备份与设备迁移规则，排除 `files/caochaoxing/` 内的状态和恢复副本；保留 `allowBackup=false`。配置依据 [Android Auto Backup 文档](https://developer.android.com/identity/data/autobackup)，未实际执行云备份或设备迁移验收。

## 已执行验证

本轮使用独立安装的 Gradle 8.10.2，在 `android/` 目录执行：

```sh
gradle --no-daemon --console=plain --continue \
  :core:test :app:testDebugUnitTest :app:assembleDebug \
  :app:lintDebug :app:connectedDebugAndroidTest
```

另执行 `gradle --no-daemon --console=plain :app:assembleRelease`，结果通过。

执行时通过命令级 `JAVA_HOME` 和 `ANDROID_HOME` 指向上述工具链；仪器测试指定专用模拟器。仓库可复现入口为 `./android/gradlew -p android` 加上相同任务参数。

| 检查 | 结果 | 范围 |
| --- | --- | --- |
| `:core:test` | 59 项通过，0 失败 | 网络/Cookie、认证、课程、群聊、活动与签到协议、解析、加密及持久化；使用合成账号和 MockWebServer |
| `:app:testDebugUnitTest` | 15 项通过，0 失败 | 应用状态、会话切换/旧响应、验证码队列、存储保护与工具函数；无真实服务写入 |
| `:app:assembleDebug` | 通过，exit 0 | 编译、DEX、资源与开发签名 APK 打包 |
| `:app:lintDebug` | 0 error，54 warning | 42 条依赖/插件版本提示，另有参数顺序、WebView、资源配置和 Locale 等提示；不是零警告 |
| `:app:assembleRelease` | 通过，exit 0 | R8 压缩与资源裁剪完成；未签名，未安装运行 |
| `:app:connectedDebugAndroidTest` | 3 项通过，0 失败、0 跳过 | 在 API 35 ARM 模拟器实际执行，见下文 |

仪器测试通过真实 `AndroidKeyStore` 和 Android 文件系统验证：

- 加密后重新创建存储实例可读回；重复保存使用不同 IV；篡改密文后读取和覆盖均失败，原始坏文件保持不变，显式恢复保留原始字节副本。
- 旧明文状态可迁移为加密文件并删除旧文件，重新读取一致。
- 未登录状态接收合成活动深链接、Activity 重建后仍无账号与签到记录，Activity 回到 RESUMED。此测试不提交签到，也不代表已登录详情页完整验收。

仪器测试仅在独立临时目录写入合成数据，不读写真实账号。已有账号的设备会跳过未登录生命周期测试，因此建议使用专用测试模拟器。

## 实际启动与产物

Debug APK 已使用 `adb install -r` 安装并启动。取得了模拟器真实登录页截图，账号/密码输入框、空输入时禁用的登录按钮、客户端设置及备份入口正常绘制；启动日志未见 `AndroidRuntime` 崩溃。多次 `am start -W` 冷启动计时约 2.3～26 秒，最后一次约 16.3 秒；模拟器存在图形上下文告警，尚不能将这些数据归因为应用性能问题，也不能据此宣称启动性能已达标。仪器测试结束会清理安装，之后已重新安装 Debug 包用于后续测试。

- Debug：`android/app/build/outputs/apk/debug/app-debug.apk`，应用 ID `com.caochaoxing.android.debug`。
- Release：`android/app/build/outputs/apk/release/app-release-unsigned.apk`，仅验证构建，不能直接作为已签名发布包安装。
- 本节功能验证时的 Debug APK SHA-256：`4284d8cf62989ecb65300138ea45d1961558d751792554e23f56b270e5d40b1d`。
- 日志、测试报告副本、源码哈希清单、截图和独立 APK 副本保留在仓库外，不纳入 Git。
- REA MCP 进程未找到新安装的 adb；通过已安装 REA CLI、仅为该命令指定 `REA_ADB_PATH` 成功获取一帧截图。没有修改 MCP 配置。桌面 UI 控制工具尚不能识别 Android 模拟器窗口。

## 验收边界

- **未完成 Android 真实账号登录、课程/群聊线上读取与完整页面交互验收**。上述协议测试为受控测试，不能证明当前线上接口全部可用。
- 按用户要求，没有执行真实签到、签退、照片上传或验证码验证。已签到/过期/权限拒绝等服务响应仅用合成样本测试。
- 尚未覆盖 Android 真机、API 26 最低版本、相机/定位权限、真实地图网络、横屏/大字号/无障碍全量验收、厂商备份迁移差异。
- GitHub Actions 仅有配置，没有远程 CI 运行证据。当前 APK 为开发测试包，不能作为已发布稳定版本。

## 后续图标资源更新

本文前述记录对应当时测试的构建。当前的彩色人物图标及生成方法见[启动图标说明](artwork/ANDROID_ICON.md)，最新一次验证结果见 [README](../README.md#验证状态)。

## Android 二维码签到详情降级

- `:core:test` 通过 92 项，包含缺少活动类型、服务端错误文案和独立扫码入口验证。`:app:testDebugUnitTest` 通过 47 项，包含部分结果保留、请求顺序和取消检查。`:app:assembleDebug` 通过。
- 模拟器 `SimulatedActivityNavigationTest` 通过。通过课程列表打开合成二维码活动，模拟预签到和详情都失败，核对两条错误、重载入口、相机扫码、相册识图和手工输入。重载返回的详情缺活动类型时仍显示扫码面板。已签到与已截止活动只显示对应状态。
- 测试不提交签到。真实活动的预签到页面格式和扫码后的服务端结果仍需实测。

## v1.6.22 地图、AI 重试与拍照签到

- Android 版本为 1.6.22，构建号为 37。`:core:test` 104 项、`:app:testDebugUnitTest` 61 项全部通过。Debug APK 与测试 APK 构建通过，Lint 无错误。
- `LocationMapTest` 4 项、`LocationPresetMapTest` 1 项和 `AiRetryTest` 2 项在模拟器通过。覆盖瓦片失败重载、晚到恢复、拖动选点、取消与确认、地点保存、AI 失败分类、答案编辑保留、重复点击及停止后重试。
- 模拟签到服务覆盖准备失败、照片 ID 复用、环境异常最多补交一次、此前已签、截止和验证码分流。准备失败不会调用照片上传或签到提交。
- 使用 `apksigner verify --print-certs` 核对本版与 GitHub v1.6.21 APK。两者签名证书 SHA-256 均为 `4849bdcd0b284812d9b38fc4ab22e918131bef7ce4d3ea9b246a839faa2836cb`。本版包名仍为 `com.caochaoxing.android.debug`，模拟器覆盖安装成功。
- 地图底图仍依赖在线 OSM 瓦片。网络不可用时可操作本地坐标网格。本轮没有执行真实课堂签到、验证码或照片上传，没有验收真机及 Apple 两端。

## v1.6.23 章节 AI 进度与待办日期

- 全量核心单元测试 108 项、Android 单元测试 63 项通过。APK 与测试 APK 构建通过，Lint 无错误。
- `AiFollowStudyTest` 4 项与 `AssessmentTodoSwipeTest` 2 项在模拟器通过。覆盖章节真实入口参数、途中开启、补齐配置、课程隔离、视频完成时补读、进度显示、停止与继续，以及无截止任务和半年以前作业的显示、数量和完成撤销。
- 章节测验链接按[官方模块](https://mooc1.chaoxing.com/ananas/modules/work/index.html)的学生入口补齐。学校前缀与章节校验信息来自本次章节响应，没有构造或绕过校验参数。模拟测试不调用真实模型，也不提交作业或考试。
- 半年按本地日期的六个自然月计算。先看截止日期，没有则看发布日期；刚好半年和无有效日期都保留。只过滤作业待办及对应数量，原始课程记录和考试历史不删除。
- AI 进度现位于课程详情“看课”的“进行中的任务”列表，与视频使用相同的卡片和绿色进度条。完整课程详情的界面测试通过，覆盖同区显示、视频结束后 AI 卡片保留、停止和继续；原有 AI 设置及草稿界面测试也通过。APK 和测试 APK 构建通过，Lint 无错误。
- 已查看模拟器中完整课程详情的 AI/视频进度截图与待办截图。使用模拟章节和模型，未请求真实模型服务。截图所示真实课程尚未读取验证，不能保证该课程特有的页面格式和线上校验已经验收。

- 发布包为 v1.6.23，构建号 38，包名 `com.caochaoxing.android.debug`。与 v1.6.22 的证书 SHA256 一致，模拟器覆盖安装通过。最终安装包 SHA256 为 `c865496afcac0c174e25f378efdfd24cea28bf523e507ca1d50b2d572cccaa3c`。

## v1.6.24 拍照签到表单提交

- 照片签到从无来源 GET 改为 POST 表单，带预签到页来源、AJAX 标记及 UTF-8 表单类型。环境恢复后的补交使用同样的格式，并复用上传后的照片 ID。
- 新增完整的模拟链路：预签到、两段准备、云盘上传、照片提交。旧代码在此用例中复现“签到环境异常”，修复后通过。核对了页面 Cookie 保留、中文姓名与特殊字符编码，以及表单中的活动和账号。
- `ServicesAndSignExecutorTest` 24 项与 `AndroidAppStateTest` 15 项通过。覆盖补交上限、此前已签、已截止、准备失败、设备限制及验证码参数。准备失败不会上传或提交，服务器拒绝仍显示失败。
- Debug APK 构建通过，Lint 无错误。
- APK 使用原 Debug 签名，模拟器覆盖安装通过。本轮没有使用真实账号提交课堂签到，具体课程的线上结果仍需现场验证。

- v1.6.24 发布构建号为 39，包名 `com.caochaoxing.android.debug`。完整核心测试 109 项、Android 单元测试 63 项通过。最终 APK 与 v1.6.23 签名一致，模拟器覆盖安装通过。APK SHA256 为 `af46133dd30ac7fcc3c7f2fe9070216ac86ea7fa852b1ddcf93f7e380ea2fa81`。

## v1.6.25 考试网页与设备切换

- 手机版改为沿用当前客户端标识，保留浏览器内核信息。弹出窗口沿用主窗口标识与视口。修正原先手机版仍使用普通浏览器标识的问题。
- 考试加入电脑版切换目标。保留原手机考试链接；缺少电脑版单项地址时，从电脑版课程页打开“考试”标签，读取页面生成的链接。切回手机保留原考试和校验参数，不将考试编号互相猜测转换。
- `AssessmentWebUrlTest` 15 项通过，覆盖手机标识、考试路径、CPI 和已有作业映射。`AssessmentWebNavigationTest` 3 项在模拟器通过，覆盖受限手机页的标识识别、弹出窗口、刷新、电脑考试列表及返回手机，还有原有作业白页与滚动回归。
- APK、测试 APK 构建通过，Lint 无错误。已查看模拟手机和电脑版考试截图。测试使用本地网页，没有登录用户截图中的实际课程或开始真实考试；真实学校的原生鉴权与监考能力仍需现场核对。

## v1.6.25 在线地图来源

- 地图从本地文件页改为本地 HTTPS 页面，固定资源由 APK 拦截提供。瓦片请求带正常页面来源，保留应用标识、图片缓存与现有 WGS-84 坐标逻辑，没有新增依赖或放开文件权限。
- 用同一瓦片对比真实请求：缺少来源时收到“Access blocked”PNG，带来源时返回正常地图；两种响应都可能为 HTTP 200。测试机旧 WebView 也曾加载正常底图，不能据此判断用户运营商网络可达。
- 真实网络检查 `realOnlineTilesHavePageRefererAndRender` 通过，报告确认 `Referer=https://appassets.androidplatform.net/`，加载 12 张真实瓦片。已查看正常道路、地名与中心选点截图。
- 5 项模拟地图测试和 1 项预设地点表单测试通过，覆盖来源、失败重试、移动后失败、超时后晚到恢复、拖动及确认保存。APK 和测试 APK 构建通过，Lint 无错误。
- 用户目前只验证过手机流量失败，尚未核对 Wi-Fi。测试环境实际底图已正常显示，用户手机流量仍需安装修复包确认；没有执行真实签到。

- v1.6.25 发布构建号为 40，包名 `com.caochaoxing.android.debug`。核心 109 项与 Android 65 项单元测试通过。最终 APK 与 v1.6.24 签名一致，模拟器覆盖安装通过。APK SHA256 为 `6f12c397537de4a4fd2d47606bc6a59d31b2bfb55862a5fa8686e467377f3814`。
