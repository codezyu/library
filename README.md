# 图书馆

Android 手机和平板的电子书客户端。应用 ID 为 `com.codezyu.library`，最低 Android 8.0，支持 arm64-v8a 和 x86_64。

## 下载 v0.1.6 开发预览版

[加速下载 APK（线路一）](https://gh-proxy.com/https://github.com/codezyu/library/releases/download/v0.1.6/Library-0.1.6-debug.apk) · [加速下载 APK（线路二）](https://gh-proxy.org/https://github.com/codezyu/library/releases/download/v0.1.6/Library-0.1.6-debug.apk) · [GitHub 直连](https://github.com/codezyu/library/releases/download/v0.1.6/Library-0.1.6-debug.apk) · [SHA-256 校验文件](https://github.com/codezyu/library/releases/download/v0.1.6/Library-0.1.6-debug.apk.sha256)

使用 v0.1.1 及以上版本的读者可以在「我的 → 应用更新」检查并安装。使用 v0.1.0 的读者请下载上面的 APK 覆盖安装一次，无需卸载。[查看版本说明](https://github.com/codezyu/library/releases/tag/v0.1.6)

## 应用内更新

从 v0.1.1 起，在「我的 → 应用更新 → 检查更新」手动检查 GitHub 的正式版和预发布版。可选「加速下载」或「GitHub 直连下载」。加速下载先走 gh-proxy.com，失败时依次尝试 gh-proxy.org 和 GitHub。两条第三方镜像只用于获取公开 APK，直连下载不经过镜像。

应用会按 GitHub 发布信息核对文件大小、SHA-256，再比对包名、版本和签名。点「安装更新」后按系统提示确认安装。首次安装更新时，Android 可能会要求允许「图书馆」安装应用。自行编译的 APK 需要使用同一签名才能覆盖升级。

## 本地阅读

默认打开书架。点右上角加号，选择本机 EPUB 或 PDF，可多选。应用复制文件到私有书库，按内容摘要去重。不同文件即使同名也单独保留位置、笔记和 AI 记录。按最近阅读排序时，最近打开的在读书目会显示「继续阅读」，可查看所在章节或 PDF 页码。长按书目可批量分类，更多菜单可分享、打开阅读助手或向 Kindle 发件。

EPUB 由 Readium 渲染，PDF 用 Android PdfRenderer 显示，用 PDFBox 提取文字。打开图书后默认全屏阅读，轻点页面中间显示或收起工具栏。屏幕边缘滑动可临时呼出系统栏。点按左、右侧分别向前后翻页，短暂显示翻页方向。工具栏可直接进入目录、进度、排版和助手，夜间阅读时工具栏也随之变暗。也可以滑动翻页、用目录或阅读进度跳转。流式 EPUB 可调整排版，固定版式保留原页。阅读设置可单独保存，也可设为本机或分类默认。

在流式 EPUB 的「纵向滚动」模式下，上下滑动时手指稍微偏向一侧不会换章。要换章，可以向左或向右滑动一段距离，也可以轻点页面两侧。

## 联网功能

- **找书**　「我的 → 账号与域名」选择已确认的站点。连通性测试不能证明站点归属。登录凭据按域名使用。在线书目字段和可用性取决于第三方服务。下载完成才解析文件，不为识别版式提前下载。
- **Kindle**　配置已获亚马逊认可的发件地址、SMTP 主机、端口、授权码及 Kindle 接收地址。测试邮件和实际投递均由用户主动发起。邮件服务接受请求后仍需到 Kindle 查看是否入库。
- **AI 阅读助手**　「我的 → AI 阅读助手」使用个人 OpenCode Go API Key 获取并选择模型。请先确认订阅适用范围及额度。主动提问会发送问题、近期对话和候选段落，总结可能分批提交全书可提取的文字。摘要和对话记录保留在本地。总结时可切换到其他应用，完成的每一段会保存。连接中断或应用被系统结束后，回到同一本书的「全书摘要」，点击「继续总结」或「继续汇总」。v0.1.2 及更早版本未落盘的分段无法恢复。图片、扫描页未进行 OCR 或多模态分析。
- 仅处理有权使用的图书。无需联网账号即可导入和阅读本地文件。

## 编辑 AI 提示词

在「我的 → AI 阅读助手 → 编辑提示词」或阅读器的「助手 → 提示词」打开同一份设置。提示词保存在本机，所有书共用，编辑后点「保存」生效。点「取消」会放弃本次修改，无需填写 API Key 即可编辑。

- **快捷提问**每行一个，点选后填入输入框，可再修改后发送。清空并保存即可隐藏。
- **系统提示**用于问答和总结。清空后不发送系统消息。
- **书籍问答**会附上书名、近期对话、编号原文和本次问题。若希望保留原文跳转，请在提示词里让模型用 [1] 这样的编号标明出处。
- **分段归纳、中间合并、全书汇总**分别控制摘要三个步骤。书中原文和各阶段的归纳结果会自动附上，无需手写占位符。

进行中的任务沿用启动时的提示词。中断后继续总结会保留已完成的分段，尚未完成的步骤使用再次启动时的设置。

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
