# Translex 2.3.12-for26.3　通用装饰屏蔽、热路径优化与近战/地牢光束击杀

## 使用

退出游戏后用新版 JAR 替换 `mods` 目录中的旧版，确保只启用一份 Translex。启动后输入 `/translex runes status` 核对版本与识别统计。已有单件 UUID 绑定、本地收藏与其他玩家设置无需重建。

- `/translex runes hide bound` 只隐藏已绑定单件外观的原符文。
- `/translex runes hide self` 隐藏自己所有可识别的原符文，`/translex runes show self` 恢复显示。
- 武器击杀支持近战直接砍怪、地牢法师左键光束（Mage Beam）以及地牢人形 NPC（UUID v2）。如遇到特定武器未触发，可在战斗后执行 `/translex runes status` 查看底部 `Weapon kills` 统计行。

## 屏蔽范围与算法优化

1. **统一装饰载体追踪（`DecorationTracker`）**
   - 将原先只用于 `BLOOMING` 的载体识别与矩阵位移检测推广到全部材质符文，统一覆盖 `ItemDisplay`、`BlockDisplay`、`FallingBlockEntity`、隐身 `ArmorStand` 和受控 `ItemEntity`。
   - 修复护甲装饰硬编码白名单漏项，统一支持 `SUPER_PUMPKIN`、`PEAFOWL`、`TURKEY`、`GRAND_FREEZING`、`GOLDEN_CARPET`、`ICE_SKATES`、`GRAND_LEAFING`、`PRANCING_PUMPKIN` 与 `BLOOMING`，并统一接入未知近邻玩家保守否决。
   - 接入瞬时事件载体：`GOLDEN` 弓轨迹旁不可拾取无主金锭、`JERRY` 击杀村民刷怪蛋、`AXE_SHATTER` 飞散/下落原木以及 `AXE_SOUL_SLICE` 飞斧旁旋转头颅。地面已落地物品、可拾取掉落物、带丢弃者的普通抛出物以及持久场景摆设（`tickCount > 32`）保持可见。
2. **补齐 Wiki 核查出的粒子与几何边界**
   - `PRIMAL_FEAR` 与 `SPELLBOUND` 补充 `FIREWORK`；`GRAND_FREEZING` 补充 `WHITE_SMOKE`、`SMOKE`；`ZOMBIE_SLAYER` 补充 `UNDERWATER`；`FLOWER_CARPET`、`GOLDEN_CARPET`、`TURKEY`、`GRAND_GARDENING`、`ORNAMENTAL`（含 `FIREWORK`）、`BLAZING_SUN`、`ANTLERS`、`HEARTSPLOSION`（含 `FIREWORK`）补充 `DUST_COLOR_TRANSITION`。
   - 胸甲实时与历史脚印粒子下限放宽到 `dy >= -0.10`，覆盖贴地脚边特效，同时修正 `ArmorTrail` 对 `BLOOMING` 历史脚印 1.21–1.65 格的水平裁剪。
   - 保留 `CRIT`、`DAMAGE_INDICATOR`、`SWEEP_ATTACK`、`EXPLOSION`、`FISHING` 永不屏蔽红线。
3. **渲染与粒子热路径加速**
   - 实体过滤增加同游戏刻缓存（校验游戏刻、状态代次、实体状态位及渲染位置）与最多 10 刻（不超存活上限）短归属记忆，消除高帧率重复扫描并防止装饰实体停顿闪烁；脱装或切换开关当刻立即失效恢复。
   - 粒子过滤在 `Gear` 维护联合水平包围盒（4 次寄存器 `double` 比较预剪枝）、消除单槽位重复 `matches(particle)` 调用、独立维护 `materialWearers` 索引与快路径门控。

## 近战砍怪与地牢 Mage Beam 击杀修复

- **Mage Beam 触发入口**：主手持已绑定本地击杀外观的近战/法系武器对空左键（或左键被怪物头顶隐身血条 `ArmorStand` 挡住）时，建立沿准星方向 48 格的窄光束走廊（`Kind.BEAM`），配合该怪的受伤与死亡/秒杀移除触发。
- **近战窗口与协议兼容**：`MELEE` 与 `BEAM` 判定窗口放宽至 12 刻（600ms）；放行无攻击者 ID（`cause == -1`）的 `PLAYER_ATTACK` 伤害包不再误 `veto`；对明确左键锁定的目标及光束线目标，收到受伤 + 死亡（或 2 刻内秒杀移除）即可触发，不再强依赖 ActionBar 刷出 `+Combat` XP。
- **地牢多人与人形怪**：将近战与 Beam 的队友竞态否决半径由 6.5 格收窄至 3.0 格，支持追踪地牢人形 NPC（UUID v2），并排除 NPC 怪彼此互相干扰。无受伤纯挥刀、侧偏光束线、他人补刀、他人投射物及 3 格内贴脸队友仍保守否决。

## 独立客户端回归与微基准对照

Minecraft 26.3、Fabric Loader 0.20.1、Java 25，加载打包后的 `Translex-2.3.12-for26.3.jar`。

| 微基准场景（`RunePerformance`） | 2.3.11 基线 | 2.3.12（第 1 轮 / 第 2 轮） | 变化 |
| --- | ---: | ---: | --- |
| 96 人大厅 · 混合粒子 | 726.0 ns (0 B) | 215.0 / 197.1 ns (0 B) | 提速约 70%–73%，命中 140 → 142 |
| 96 人大厅 · 条带粒子 | 904.1 ns (0 B) | 332.7 / 308.9 ns (0 B) | 提速约 63%–66%，命中 246 → 291 |
| 32 人大厅 · 条带粒子 | 304.1 ns (0 B) | 311.6 / 144.2 ns (0 B) | 命中 227 → 253 |
| 96 人大厅 · 每刻刷新 | 15,398 ns | 14,762 / 15,370 ns | 基本持平略优 |

- **通用装饰实机回归（`DecorationLab`）**：覆盖 `SUPER_PUMPKIN` 方块展示与非物理掉落、停顿防闪烁、脱装即时恢复、`PEAFOWL` 羽毛、`PRIMAL_FEAR`/`SPELLBOUND` 烟花、`GRAND_LEAFING` 贴地粒子与玫瑰展示、`GOLDEN` 弓落金、`JERRY` 村民蛋、`AXE_SHATTER` 原木、`AXE_SOUL_SLICE` 飞斧头颅及多人竞态放行；演示对照 108 次移动南瓜与 108 次火焰均按开关切换，18 次静态摆设保持可见。
- **战斗实机回归（`WeaponLab`）**：通过 11 次明确归属、11 次推断归属（含高延迟无 XP 近战、匿名 `PLAYER_ATTACK` 秒杀移除、16 格 Mage Beam 与 UUID v2 地牢人形怪）及 25 项防误播反例。
- **全量回归**：离线 `RuneFilterTest`、WebUI 28 项配置测试、`BloomingLab` 及完整 `RuneGameTest` 全部通过。

## 限制

所有自动化用例均在独立单人客户端使用合成实体与模拟入站包执行，未连接 Hypixel 实服。微基准不包含渲染、网络与构包开销。若实服中某些特殊武器、地牢怪或自定义资源包模型出现差异，可通过 `/translex runes status` 与 `/translex runes record self` 采样核对。
