# Android 上游签到迁移

来源：[Pybsama/Caochaoxing d7e0bdd](https://github.com/Pybsama/Caochaoxing/commit/d7e0bdd6b93b416104f5757dfe5f3264fc5aa797)。目标基线：[1005WM/chaoxing a3bce7c](https://github.com/1005WM/chaoxing/commit/a3bce7cfe0ce8056d1e90f12f6c17c22269cd80b)。沿用原作者版权及 AGPL-3.0-only 许可证。

## 范围

迁移 Android 的普通/拍照、二维码、位置、手势、签到码及关联签退共用流程的上游改动，包括请求格式、会话恢复、人脸结果参数、滑块求解、相机扫码、动态码提交、批量结果和诊断。上游与目标共有且没有差异的签到组件继续沿用。保留目标的作业、AI、更新、地图与状态确认实现，不迁移上游的跨平台状态库或看课引擎重构。

## 合并取舍

- 所有签到请求统一 POST，并带当前活动预签到页 Referer 和 XMLHttpRequest 标识。
- 目标的 analysis/analysis2 准备失败仍阻止提交；上游将其视为尽力发送的行为未采用。
- 保留照片环境异常的有界补交；已有验证码凭据时不触发该补交。
- 保留缺少活动类型时其他详情字段和课程入口类型回退，独立扫码仍拒绝未知活动类型。加入字符串 ID/经纬度解析、已有课程映射和一次获取活动/详情的接口。
- 保留二维码外层经纬度及 location/locationResult，保留已确认的签到状态，避免使用列表 userStatus 推测当前账号已签。
- 保留目标的 Leaflet 本地资源、HTTPS 来源、离线网格及预设地点选点，不用上游旧地图覆盖。
- 扫到即签默认关闭，切号后关闭；启用后相机或相册识别有效内容且账号/必要地点就绪才提交，手工输入、粘贴及外部 Scheme 仅加载详情。动态码只跳过当前批次的错峰设置。
- 设备重复和人脸失败确认均有重试上限；只有服务端成功回执计为本次获接受。

## 验证

使用 JDK 21、Gradle 8.10.2 和 Android SDK 35，在云环境执行：

```sh
./android/gradlew -p android :core:test :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
```

2026-12-13 检查通过：核心 115 项、Android 应用 68 项单元测试全部通过，无跳过；Debug APK 构建通过；Lint 无错误（57 项警告）。未执行仪器或真机测试。测试 APK 使用当前云环境的调试证书，不代表原 Release 的签名或覆盖安装兼容性。测试采用合成账号、本地模拟 HTTP 服务或纯离线数据，没有进行真实账号登录或真实课堂签到。相机缩放/对焦、学校实际页面以及服务端最终签到/签退记录仍需在有权限的设备和测试环境验证。
