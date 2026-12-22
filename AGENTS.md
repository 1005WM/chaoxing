# 模块路径

- `android/core` 包含 Kotlin 模型、网络协议、AI 服务、版本比较和更新源解析。
- `android/core/src/main/kotlin/com/caochaoxing/core` 中，`network/ChaoxingSignRoute.kt` 管理签到线路，`signer/ChaoxingSignExecutor.kt` 处理预签到和提交。
- `android/app` 包含 Compose 界面、状态控制器、加密存储、APK 下载及系统安装入口。
- `android/app/src/main/kotlin/com/caochaoxing/android/ui/components/LocationMap*` 包含签到与预设地点共用的地图组件。`android/app/src/main/assets/leaflet_picker.html` 包含在线底图、离线网格及拖动选点，`assets/leaflet/streets.js` 绘制备用街道底图，同目录保存 Leaflet、矢量解码器和许可证。
- `android/app/src/main/kotlin/com/caochaoxing/android/state/AiQuestion*` 包含题目页面读取、公式及题图处理、单题截图。`ui/screens/AiQuestionPreview.kt` 显示识别内容。
- `Sources/ChaoxingCore` 包含 Apple 两端共用的协议、模型、设计组件和更新检查。
- `Sources/CaochaoxingIOS` 和 `Sources/CaochaoxingMac` 分别包含 iOS 和 macOS 界面。
- `Tests` 和各 Android 模块的 `src/test`、`src/androidTest` 包含测试。
- `docs` 包含验收记录。开始修改前先阅读 `HANDOFF.md` 的相关部分。
