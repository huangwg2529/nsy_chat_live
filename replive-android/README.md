# Replive Android 离线阅读器

本工程可单独开发、构建和安装。应用通过 Android 文件夹选择器读取用户提供的 `sqlite.db` 和 `media/`，不依赖 Go 后端、Web 前端或登录接口。最低支持 Android 8.0（API 26），编译和目标 API 均为 35。

## 开发

| 路径 | 用途 |
| --- | --- |
| `replay/AndroidManifest.xml` | 应用组件、权限和最低 Android 版本 |
| `replay/src/local/replive/replay/` | Java 应用代码。聊天入口为 `ReplayActivity`，Prime Chat 为 `ReplayPrimeActivity` |
| `replay/src/local/replive/replay/SourceSnapshot.java` | 从归档数据库生成应用私有重放库 |
| `replay/res/` | Android 资源 |
| `replay/test/` | JVM 检查和 Android 设备测试 |
| `scripts/` | Windows PowerShell 构建和 SDK 安装脚本 |

从工程根目录打开编辑器即可。修改 Java 或资源后运行下方构建脚本。脚本用 `javac` 编译 Java 8 目标字节码，运行 JVM 检查，再用 Android SDK 的 D8、AAPT2 和签名工具生成 APK。

## 构建

在 Windows PowerShell 中进入本目录。准备 JDK 21，然后设置 `JAVA_HOME` 为 JDK 安装目录。首次构建需安装 Android SDK Platform 35 和 Build Tools 35.0.0，脚本会把所需组件安装到本工程的 `tools/`。

```powershell
$env:JAVA_HOME = 'C:\path\to\jdk-21'
& .\scripts\setup-android-tools.ps1
& .\scripts\build-offline.ps1
& .\scripts\build-offline.ps1 -DebugBuild
```

也可以用 `-JavaHome` 指定 JDK，或给两个脚本传同一个 `-ToolsRoot` 来复用按安装脚本布局准备的 SDK。构建结果包括：

| 文件 | 用途 |
| --- | --- |
| `output/Replive-offline.apk` | 正式安装包，包名 `local.replive.replay` |
| `output/Replive-offline-debug.apk` | 测试安装包，包名 `local.replive.replay.debug`，可与正式版共存 |

构建会运行时钟、归档转换和日期格式的 JVM 检查，验证 APK 签名与对齐，并输出 SHA-256。第一次构建会在 `build/` 生成本地签名密钥及密码。保留 `offline-signing.p12` 和 `offline-signing.password` 才能用同一包名覆盖安装已有版本。这两个文件均应在 Git 之外保管。

## 在设备上验证

从 Android SDK Platform-Tools 安装 `adb`，连接已启用调试的设备或模拟器。多设备时给 `adb` 加上 `-s <设备序列号>`。

```powershell
adb devices
adb install --no-incremental -r .\output\Replive-offline-debug.apk
adb shell am instrument -w local.replive.replay.debug/local.replive.replay.ReplayInstrumentTests
```

设备标准测试会输出 `Replay Android: … checks passed`。手动验证时，打开测试版，在目录选择器里选中同时包含以下两项的普通子目录，例如 `Download/RepliveData`。

```text
RepliveData/
├── sqlite.db
└── media/
```

使用已合并 WAL 的 SQLite 完整快照，原样保留媒体的相对路径。源库至少提供 `chat_rooms` 和 `chat_messages`，`prime_chat_messages` 为可选。应用只读源文件，在私有目录中生成重放缓存。实际归档、APK、构建输出和工具不属于源码提交。第三方代码及资源说明见 [THIRD_PARTY.md](replay/THIRD_PARTY.md)。公开发布前需确认来自原 APK 的资源可再分发。
