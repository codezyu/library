# 图书馆

Android 手机和平板的电子书客户端。应用 ID 为 `com.codezyu.library`，最低 Android 8.0。首个开发版本 0.1.0，支持 arm64-v8a 和 x86_64。

## 下载 v0.1.0 开发预览版

[加速下载 APK（线路一）](https://gh-proxy.com/https://github.com/codezyu/library/releases/download/v0.1.0/Library-0.1.0-debug.apk) · [加速下载 APK（线路二）](https://gh-proxy.org/https://github.com/codezyu/library/releases/download/v0.1.0/Library-0.1.0-debug.apk) · [GitHub 直连](https://github.com/codezyu/library/releases/download/v0.1.0/Library-0.1.0-debug.apk) · [SHA-256 校验文件](https://github.com/codezyu/library/releases/download/v0.1.0/Library-0.1.0-debug.apk.sha256)

两条加速线路分别由第三方 gh-proxy.com 和 gh-proxy.org 提供。下载异常时可改用 GitHub 直连。[查看版本说明](https://github.com/codezyu/library/releases/tag/v0.1.0)

## 本地阅读

默认打开书架。点右上角加号，选择本机 EPUB 或 PDF，可多选。应用复制文件到私有书库，按内容摘要去重。不同文件即使同名也单独保留位置、笔记和 AI 记录。长按书目可批量分类，更多菜单可分享、打开阅读助手或向 Kindle 发件。

EPUB 由 Readium 渲染，PDF 用 Android PdfRenderer 显示，用 PDFBox 提取文字。点正文中部可显示或收起阅读工具栏。滑动或使用目录换页，点进度跳转。流式 EPUB 可调整排版，固定版式保留原页。阅读设置可单独保存，也可设为本机或分类默认。

## 联网功能

- **找书**　「我的 → 账号与域名」选择已确认的站点。连通性测试不能证明站点归属。登录凭据按域名使用。在线书目字段和可用性取决于第三方服务。下载完成才解析文件，不为识别版式提前下载。
- **Kindle**　配置已获亚马逊认可的发件地址、SMTP 主机、端口、授权码及 Kindle 接收地址。测试邮件和实际投递均由用户主动发起。邮件服务接受请求后仍需到 Kindle 查看是否入库。
- **AI 阅读助手**　「我的 → AI 阅读助手」使用个人 OpenCode Go API Key 获取并选择模型。请先确认订阅适用范围及额度。主动提问会发送问题、近期对话和候选段落，总结可能分批提交全书可提取的文字。摘要和对话记录保留在本地。图片、扫描页未进行 OCR 或多模态分析。
- 仅处理有权使用的图书。无需联网账号即可导入和阅读本地文件。

## 构建

需要 JDK 17、Android SDK 35、NDK 27.3.13750724、Rust、Python 3。设置 `JAVA_HOME` 和 `ANDROID_HOME`。若 NDK 不在 SDK 的默认版本目录，另设 `ANDROID_NDK_HOME`。

```powershell
rustup target add aarch64-linux-android x86_64-linux-android
cargo test --locked --manifest-path core/Cargo.toml
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
```

Gradle 在构建前调用 [native.py](tools/native.py) 编译并打包 Rust 检索模块。默认 APK 输出为 `app/build/outputs/apk/debug/app-debug.apk`。可设置 `LIBRARY_BUILD_ROOT` 和 `CARGO_TARGET_DIR` 指定中间产物目录。

## 代码入口

- [书架与导航](app/src/main/java/com/codezyu/library/MainActivity.kt) · [本地文件和书目](app/src/main/java/com/codezyu/library/Library.kt)
- [阅读视图](app/src/main/java/com/codezyu/library/Reading.kt) · [目录、全文检索及阅读偏好](app/src/main/java/com/codezyu/library/ReaderPanel.kt)
- [找书与详情](app/src/main/java/com/codezyu/library/Search.kt) · [下载](app/src/main/java/com/codezyu/library/Downloads.kt) · [服务接口](app/src/main/java/com/codezyu/library/Services.kt)
- [账号、邮箱和模型设置](app/src/main/java/com/codezyu/library/Settings.kt) · [摘要与问答](app/src/main/java/com/codezyu/library/Assistant.kt) · [Rust 原文排序](core/src/lib.rs)

第三方组件包括 [Readium Kotlin](https://github.com/readium/kotlin-toolkit)、[PdfBox-Android](https://github.com/TomRoush/PdfBox-Android)、[JavaMail](https://github.com/javaee/javamail) 和 AndroidX。开发版本使用非公开书源接口，接口参考[芝士读书的 EAPI 记录](https://github.com/qgming/zlib-app/blob/v1.5.5/docs/EAPI.md)。模型服务参考 [OpenCode Go](https://opencode.ai/docs/console/go/)。
