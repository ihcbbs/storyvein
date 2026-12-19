# 阅读 AI（Legado AI Reader）

阅读 AI 是基于 [Luoyacheng/legado-E](https://github.com/Luoyacheng/legado-E) 的 GPL-3.0 Android 阅读应用修改版。它保留上游的书源、书架、本地阅读和朗读等功能，并新增一个可选、原生、用户自备模型密钥的 AI 阅读助手。

当前版本是 MVP。书源、书籍正文和模型服务均不由本项目提供；用户需要自行导入书源或本地书籍，并自行准备模型接口和 API Key。

<img src="docs/images/ai-summary.png" alt="AI 总结本章" width="320"> <img src="docs/images/select-more.png" alt="划词菜单中的 AI 解释与 AI 总结" width="320">

## 当前已实现

- 模型配置：兼容 OpenAI Chat Completions 的完整接口地址、模型名称和可选 API Key，支持连接测试。
- 章节摘要：在阅读页右上角菜单选择“AI 总结本章”，摘要和要点显示在可滚动、可选择的对话框中。
- 长章节处理：章节超过 12000 字时自动分段概括，再合并为整章摘要；超过 72000 字时会明确提示只分析开头部分。
- 划词解释与总结：选中文字后打开“更多”，选择“AI 解释”或“AI 总结”。
- 本机缓存：使用 Room 数据库缓存章节摘要和划词结果，可在设置中清除；可手动重新生成。
- 隐私与密钥：Android 6.0 及以上使用 Android Keystore 的 AES-GCM 加密保存 API Key；已移除 Firebase 统计和性能依赖。模型请求由手机直接发往用户填写的服务。
- 错误提示：覆盖常见的 API Key 无效、额度或频率限制、接口地址或模型不存在、网络超时等情况。

## 使用

1. 安装 debug APK，或在 Android Studio 中运行 `app` 配置。
2. 打开“我的”，点击“AI 阅读助手”。
3. 填写完整的接口地址，例如 `https://api.openai.com/v1/chat/completions`，再填写模型名称和 API Key。本地模型服务可留空 API Key。
4. 点击“测试连接”。成功后返回阅读页。
5. 在阅读页右上角菜单选择“AI 总结本章”，即可生成当前章节的摘要和要点。
6. 长按选中文字，打开“更多”，选择“AI 解释”或“AI 总结”。
7. 如果接口没有配置，应用会提示先完成配置。

## 构建

需要 JDK 17、Android SDK Platform 36 和 Android SDK Build-Tools 36.0.0。

```powershell
$env:JAVA_HOME = "C:\path\to\jdk-17"
$env:ANDROID_HOME = "C:\path\to\android-sdk"
.\gradlew.bat :app:assembleDebug
```

debug APK 位于 `app/build/outputs/apk/app/debug/`，文件名形如 `legado_app_3.xx.xxxxxxxx.apk`。

单元测试：

```powershell
.\gradlew.bat :app:testDebugUnitTest
```

## 验证记录

2026-12-19 在本机完成以下验证：

- `:app:assembleDebug` 构建成功，APK 使用 Android Debug 证书签名。
- `apksigner verify --verbose` 通过，APK Signature Scheme v1 和 v2 均有效。
- `:app:testDebugUnitTest` 的 21 个单元测试全部通过，其中 13 个是本轮新增的 AI 测试。
- Room 数据库版本 90 的 schema 已生成并随源码提交。
- 在 Android 16（API 36）x86_64 模拟器中安装 APK，并通过本机模拟模型服务完成以下实测：
  - AI 设置页可以打开，配置可以保存；重新读取后显示已配置模型。
  - 点击“测试连接”后，模拟服务收到带 Authorization 请求头的请求，界面显示连接成功。
  - API Key 所在偏好文件没有保存明文 Key，保存的是 `v1:` 开头的加密值。
  - 导入本地 TXT 后，“AI 总结本章”可以显示摘要和要点；再次打开同一章节显示“来自本地缓存”，且没有新增模型请求。
  - 点击“重新生成”会新增一次模型请求，并覆盖原缓存。
  - 长按选中文字后，菜单中显示“AI 解释”和“AI 总结”；“AI 解释”可以正常返回并显示结果。

## 项目结构

- `app/src/main/java/io/legado/app/ai/`：模型配置、密钥存储、协议处理、网络客户端、缓存键和业务仓库。
- `app/src/main/java/io/legado/app/ui/ai/`：AI 设置页和结果对话框。
- `app/src/main/java/io/legado/app/data/entities/AiCache.kt` 与对应 DAO：本机缓存表。
- `docs/ai.md`：MVP 的架构、数据边界和后续路线。
- `docs/images/`：模拟器验收截图。
- `docs/upstream-legado-E-README.md`：上游 legado-E 的 README 原文。

## 限制

- AI 功能需要 Android 6.0 或更高版本。Android 5.x 仍可使用上游的阅读功能，但不能在应用内保存加密的模型密钥。
- 当前只实现 OpenAI Chat Completions 兼容协议的文本模型，不包含原生 Claude、Gemini 协议或图片模型。
- 当前 AI 功能只处理当前章节和选中文字，不包含整书结构化记忆、自动追赶、人物关系图谱或自由对话。
- 模型输出可能错误或遗漏，不应把摘要当作原文。调用模型的费用由用户与服务商结算。
- 本次运行时验收使用本地模拟模型服务验证接口、界面和缓存链路，没有调用真实第三方模型；真实模型的输出质量和费用取决于用户选择的服务。

## 许可证与归属

本项目按 GPL-3.0 分发，详见 [LICENSE](LICENSE)。它继承自 Luoyacheng/legado-E，后者继承自 gedoor/legado；上游版权和许可声明保持不变。本项目相对上游的修改记录保存在 Git 提交历史和本文档中。

AI 功能范围参考了公开项目 [Maple0517/reader-next](https://github.com/Maple0517/reader-next) 所描述的能力方向，但没有复制该仓库的代码；该仓库没有许可证。本仓库中的 AI 实现和提示词均为独立编写。
