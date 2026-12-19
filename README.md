# Mio米欧 · 让电脑走出屏幕，让 AI 来到身边

【PICO Space Program 参赛作品】Spatial 空间应用创作 · Kotlin / Compose / PICO Spatial SDK

戴着头显核对一张表时，你可以把电脑主屏放在面前，指向不懂的地方，让云鳐米欧陪你一起看。选中目标和确认点击可以分别交给两只手。遇到需要操作电脑的步骤，你可以先看计划，确认后再执行，也可以随时按 Esc 中断待确认动作。

![Windows 云鳐伙伴界面预览](windows/mio/Mio-11.png)

## 三分钟体验

1. 用 Android SDK 35、JDK 21 和本仓库 Gradle Wrapper 运行 `gradlew.bat :app:assembleDebug`。将 app/build/outputs/apk/debug/app-debug.apk 安装到支持对应 Spatial SDK 的 PICO 设备。头显端版本 0.5.7。
2. Windows 电脑与头显连接同一可信局域网。设置 JAVA_HOME 指向 JDK 21，双击 [共享主屏](windows/stream/StartDesktop.cmd)。打开头显「空间桌面」，按电脑提示输入地址和连接码，核对两端数字后允许共享。默认只读，操作需另行授权。结束时停止共享。
3. 先试「工具 → 精点」，短捏单击，长捏微调。进入「空间手势」并同意追踪，右手食指平移瞄准，金环表示位置锁定，左手张开等绿点后握拳。初始为本地预演，开启「控制电脑」后才发送动作。手势识别为实验功能，受遮挡与设备追踪状态影响。
4. Windows 10/11 安装 Node.js 24 与 .NET Framework 4.x，启动 [米欧云鳐 1.1 预览版](windows/mio/StartMio.cmd)。在串流画面里输入「记事本和计算器左右分屏」，查看计划，先按 Esc 取消，再试逐步确认。已执行步骤不会因取消而撤销。
5. 另可启动 [工作台](windows/mio/StartDemo.cmd)，打开试用文件「书店销量.csv」制图、换位、预览并确认保存。头显样例文件模式使用 [Start.cmd](windows/mio/Start.cmd) 显示的独立配对信息。

## 运行边界

头显通过串流操作 Windows 伙伴，需将伙伴窗口放在共享主屏上。语音使用电脑麦克风与 Windows 中文语音组件。对话和局部识屏可选用本机 Ollama 的 qwen3-8b:latest 和 qwen3-vl:4b，模型不随仓库分发。可选的 Codex 在线识屏需要单独登录和确认发送。请先关闭敏感窗口和通知，只在可信网络及试用文件上演示。
