# 0.4.0 回归复现

## 环境

Android 16，API 36，仅打包 arm64-v8a。使用独立的无个人数据的测试设备。模拟器型号 PDFReader_API36_qa，Android 36 Google APIs x86_64 系统镜像，ARM64 转译。不要在日常设备运行全套仪器测试，测试会更改应用设置、剪贴板和临时签名，并创建和移除专用样本。

1. 在项目根目录执行 README 所列的 check-project.ps1 和 package-test.ps1。连接一台测试设备，确认 adb devices 列表中只有该设备，或显式设置 ANDROID_SERIAL。
2. 安装 app-debug.apk 和 app-debug-androidTest.apk。准备一个全新的 Download/ReaderQA03 目录，内含 Destination 子目录和由 navigation.pdf 复制的 Seed.pdf。将 long.pdf 作为 Long-check.pdf 放在 Destination。请勿在这个位置存放个人文件。
3. 在阅读器中点“全部文件”，通过系统选择器选择 ReaderQA03 并允许访问。选“扫描子目录”，检查两个 PDF，按大小排序后 Long-check.pdf 在前，输入 Seed 后只剩 Seed.pdf。打开 Seed.pdf 以保留授权。确认本机安装了可离线工作的英语 TTS 语音。
4. 在 PowerShell 中运行下方命令。Android 测试会在专用目录下操作随机命名的临时副本。无该目录权限或离线语音时相应服务用例跳过，必须检查 TestRunner 日志。关闭全部阅读记录会释放文件夹权限，复跑前需重新授权。

```powershell
adb shell am instrument -w app.local.pdf.test/androidx.test.runner.AndroidJUnitRunner
adb logcat -d -s TestRunner:I
```

## 清单一致性

运行 tools/check-coverage.ps1，检查 129 个编号、功能名称、两份文档的状态、证据字段与翻译资源键。脚本只检查清单一致性，运行结果需结合测试日志判断。

## 本轮新增边界回归

- 运行时由 LargeRasterTest 在私有缓存内逐页写出 60 页 PDF，每页包含独立的 1200 × 1600 灰度像素流。图像数据共 115,200,000 字节，非稀疏，测试完成后清理。预留至少 200 MB 可用空间。这个样本用于检查文件偏移、渲染和搜索交错执行，不能代表相机扫描件的压缩和解码开销。
- tools/edge-fixtures.py 可重建 ratios.pdf、locked-layers.pdf 和 multipage-form.pdf。小样本已纳入源码，无需在构建时运行 Python。
- BoundaryTest 检查页面旋转和比例边界、锁定图层、链接坐标与附件输出、批注样式和合并、覆盖回滚、跨页表单、签名边缘约束、授权树、隔离数据库。隔离库清空测试只处理测试生成的 25 份文件。
- InteractionTest 增加界面颜色、页宽、末页定位及快速高亮像素断言。选区分享与外链测试在发给系统之前用 ActivityMonitor 拦截 Intent，避免把数据交给外部服务。
- 在已安装同版 Debug 和仪器包的专用设备上执行下列命令，脚本轮流改变阅读器本身的语言并还原先前选择，不修改系统语言。

```powershell
.\tools\test-locales.ps1 -Serial emulator-5580 -Sdk C:\Android\Sdk
```

## 如何核实结果

- AcceptanceTest 覆盖临时文件、数据库、书签合并、Unicode、千页搜索并发、数字和整份表单清空副本、签名、分享载荷与打印范围。
- EngineTest 和 WorkflowTest 对 PDFium 位图、口令、导出、图层、评论、原件覆盖、签名加密和 AcroForm 回读做断言。按钮用例会比较勾选框和单选组修改前后的渲染像素。
- InteractionTest 和 ReaderUiTest 运行真实 Compose 界面。搜索除文本和数量外还读取屏幕图像中的两种高亮色。触控测试检查全屏切换、缩放倍率和翻页。它们不测物理屏幕刷新率。
- ServicesTest 使用系统提供方创建副本，测试读取、改名、移动、删除和分享 Intent。英语离线语音合成到临时文件，检查有效载荷并清理。不要将合成结果解读为扬声器音质测试。
- 生产优化路径另安装 pdf-reader-arm64-test.apk。它与调试包共享签名及包名。请勿在安装优化包后直接运行调试版的仪器测试。

## 人工验收

在有服务提供方的授权设备上，以相同底稿分别验证 Drive、Dropbox、OneDrive 的文件选择器可见性、下载、另存、远端重新打开、离线错误与重试。记录服务提供方版本及权限。应用自身没有云端凭据，不执行自动上传。仅出现分享目标不能证明提供方能在 SAF 中读写。

逐项核对 CHECKLIST.md 的边界。保留 ARM64 真机、16 KiB 内核、折叠屏、不同刷新率和功耗试验记录。需要真实文件时使用经授权的脱敏样本。

