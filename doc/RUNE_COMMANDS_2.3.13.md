# Translex 2.3.13 符文指令整改与录制优化

`2.3.13-for26.3` 在保留 `2.3.12` 全部符文过滤、装饰追踪、性能优化与近战/Mage Beam 武器击杀修复的基础上，重点整改了 `/translex runes` 命令体系与录制他人的体验。

## 1. `/translex runes` 五分组命令树

将原来的 22 个平级子命令收敛为 5 个清晰分组，日常只需记 `/translex runes`（直接打开 3D 试衣间）与 `/translex runes record`（一键录制面板）：

| 入口 | 说明 | 子命令 |
| --- | --- | --- |
| `/translex runes` | 直接打开 3D 试衣间 | 无参直进 |
| `/translex runes help` | 查看符文速查与聊天栏快捷按钮 | — |
| `/translex runes record` | 录制、回放、保存、导入与历史列表（无参弹出录制面板） | `self` · `target` · `others` · `player <玩家名>` · `capture ...` · `stop` · `cancel` · `replay [motion]` · `save [<部位> <名称>]` · `import <部位> <文件> <名称>` · `list` |
| `/translex runes filter` | 自己与他人的原符文屏蔽开关、状态与设置（无参看状态） | `config` · `hide` · `show` · `self show\|bound\|all` · `others [show\|all\|selected\|clear\|only\|add\|remove ...]` |
| `/translex runes look` | 试衣间、单件绑定、叠加、默认、试看、收藏库与工作室 | `wardrobe [部位]` · `set` · `add` · `remove` · `unbind` · `default` · `off` · `preview [off\|...]` · `library` · `studio [edit\|reload <ID>]` |
| `/translex runes debug` | 状态查看、5 秒采样检查与自定义规则热重载 | `status` · `inspect` · `reload` |

`/translex` 主帮助中的符文部分同步精简为 4 行，中英文提示文案、游戏内悬停提示与 WebUI 速查卡片均已同步。

## 2. 录制他人体验修复

- **按玩家名精准录制**：新增 `/translex runes record player <玩家名>` 与 `/translex runes record capture player <玩家名> <部位> <名称>`，忽略大小写并按 Tab 自动补全 16 格内可见真实玩家。
- **排除 Hypixel UUID v2 NPC**：`record others`（12 格内）、`record target`（12 格内）与 `record player`（16 格内）均跳过 UUID v2 功能 NPC；`RuneFocus` 旁人竞争检查同样排除 NPC，避免目标站在 Hub NPC 旁时特效被误判拒掉。
- **明确目标反馈与快捷按钮**：`record others`、`record player` 与 `record target` 均明确输出锁定的玩家名，所有录制开始提示都附带可点击 `[提前保存]` 与 `[取消]` 按钮；`record self` 明确标出「【自己】」。
- **非 SkyBlock 大厅自动适配**：在 Hypixel 主大厅等非 SkyBlock 场景下，所有录制命令自动切换大厅模式，无需再额外输入 `lobby`。
- **宽半径已知专属模型放行**：`record target` 对已识别的 SkyBlock 专属展示模型（如 `PRANCING_PUMPKIN` 旋舞南瓜 `pumpkin_1..3_tintable`）允许在目标 3.8 格包络内采集（仍保留严格旁人竞争校验）。

## 3. 验证记录

- `runTranslexConfigCommandTest`：PASSED（校验 `/translex runes` 根下仅暴露 `help` / `record` / `filter` / `look` / `debug` 五个分组及全部子命令行为）
- `runRuneFilterTest`：PASSED（70 local appearances, 70 built-in rune IDs，含 `RuneFocus.inModelEnvelope` 断言）
- `node --test tests/web/config.test.cjs`：28/28 PASSED
- 独立客户端 `runClientGameTest`（`RuneGameTest` 全量回归）：PASSED（含 NPC 跳过、大厅自动切换、`record player` 锁定、NPC 旁不误拦与 2.8 格旋舞南瓜保留）
