# Translex 2.3.13 for Minecraft 26.3

这是 Minecraft 26.3 的 Fabric 客户端源码快照，包含翻译功能、游戏内设置、内置 WebUI、符文工作室、测试和示例。该分支单独发布客户端，不包含独立云服务、开发历史、私人录制或服务器资源包。

## 构建

使用 Java 25 和仓库内的 Gradle Wrapper。首次构建需要下载依赖。Windows 下运行 `gradlew.bat build`，Linux 和 macOS 下运行 `bash ./gradlew build`。成品位于 `build/libs/Translex-2.3.13-for26.3.jar`。WebUI 测试使用 `node --test tests/web/config.test.cjs`。

## 使用

在 Minecraft 26.3 实例中安装 Fabric Loader、Fabric API 和 Fabric Language Kotlin，放入生成的 JAR。升级前移除旧版 Translex，保留现有配置。

- `/translex config` 打开配置，`/translex webui` 打开本地网页面板。
- `/translex runes` 直接打开 3D 符文试衣间，`/translex runes record` 打开录制面板（支持 `self` / `target` / `others` / `player <玩家名>`）。
- `/translex runes filter` 查看屏蔽状态与开关（`/translex runes filter self bound` 只替换已绑定的原符文），`/translex runes help` 查看全部 5 分组指令与快捷入口。
- `/translex runes look studio` 打开符文工作室，支持在游戏内导入、预览与重载 JSON。

详见[符文使用说明](doc/SKYBLOCK_RUNES.md)、[2.3.13 指令与录制说明](doc/RUNE_COMMANDS_2.3.13.md)、[2.3.12 符文过滤报告](doc/RUNE_FILTER_2.3.12.md)和[工作室示例](doc/rune-effects/README.md)。
