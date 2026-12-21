# 符文工作室

在任意已进入的世界输入 `/translex runes studio`。左边是可编辑的 JSON，右边是独立的试衣间。可以先改示例的 `color`、`spin` 或 `radius`，按 **Ctrl + Enter** 看变化。预览不会移动角色、修改装备或发送粒子包。右上角「本刻」显示这一刻发射的粒子数和 72 个的共享上限。已发射的粒子有自己的寿命，因此某一刻用量为零时画面里仍可能有粒子。

## 从粘贴到佩戴

1. 点「粘贴」替换整段并预览，或把一个本地 UTF-8 `.json` 文件拖入窗口。文本框里可以用 Ctrl + A、Ctrl + C 复制整个设计。
2. 在编辑区修改内容，点「应用预览」或按 Ctrl + Enter。写错时下方提示字段路径，例如 `$.emitters[0].color`，右侧继续播放上一次有效的设计。可以暂停、单步、重播、切换动作、拖动旋转、滚轮缩放和双击重置视角。
3. 点「收藏」才会写入本地库。新建时若同名，先改 `name`。继续修改刚保存的作品时，点「更新收藏」会保留其绑定。载入另一份 JSON 会回到新建模式。
4. 在 SkyBlock 里输入 `/translex runes library`，点击「试看」或「叠加」。例如穿着有 UUID 的胸甲时，用 `/translex runes stack chest saved.chest.orbit` 叠加示例，用 `/translex runes remove chest saved.chest.orbit` 移除这一层。只收藏不会改动现有绑定。
5. 从收藏点「编辑」重新打开，或用 `/translex runes studio edit saved.chest.orbit`。换名字或部位可另存为新作品。在外部编辑器里改好文件后，点「重载」或运行 `/translex runes studio reload saved.chest.orbit`，无需重启。单个设计解析失败时，运行中的版本仍然保留。已触发的击杀动画按触发时的版本播完。游戏会在内存里保留最近 32 个有效设计，无法在重启后恢复磁盘上已经损坏的文件。

收藏保存在当前实例的 `config/translex/rune-library/saved.<slot>.<name>.effect.json`。文件名和 JSON 里的部位、名称要对应，命令使用小写 ID。也可把下方命名好的示例复制进该目录，用 `/translex runes reload` 重新扫描。原有录制收藏仍使用 `saved.<slot>.<name>.json`，两者共用同一套选择和绑定机制。如果手动放入同名文件，录制优先。分享时只需分享自己的设计文件。

## 可拖入的示例

| 文件 | 效果 | 建议先试 |
| --- | --- | --- |
| [Orbit](saved.chest.Orbit.effect.json) | 胸甲周围的渐变星环 | 把第二层的 `spin` 改为负数，看白点反向绕行 |
| [FrostStep](saved.boots.FrostStep.effect.json) | 移动时的冰霜脚印 | 切换站立、行走和疾跑，检查粒子间距 |
| [Nova](saved.weapon.Nova.effect.json) | 击杀位置的多阶段爆发 | 暂停后逐刻看不同发射器的启停 |

## JSON 格式

编辑器可将 [schema.json](schema.json) 关联到 `*.effect.json`。游戏内只接受下列字段，支持精确到字段的校验。文件上限 64 KiB，无脚本、网络资源或自定义命令。

```json
{
  "format": "translex:effect/1",
  "name": "星环",
  "slot": "chest",
  "duration": 40,
  "emitters": [
    {
      "shape": "ring",
      "particle": "minecraft:dust",
      "color": "#70DEFF",
      "offset": [0, 1.2, 0],
      "radius": 0.7,
      "count": 8,
      "spin": 9,
      "every": 2
    }
  ]
}
```

`format` 固定为 `translex:effect/1`。`name` 允许 1 到 32 个中英文字母等 Unicode 字母、数字、下划线或连字符。`duration` 是周期长度，默认 40 刻，可选 1 到 400 刻。`emitters` 包含 1 到 16 个同时工作的发射器。正常游戏速度下 20 刻约为 1 秒。

| `slot` | 锚点和播放方式 |
| --- | --- |
| `helmet`、`chest` | 从穿戴者脚底向上量，分别跟随头部和身体朝向，按周期循环 |
| `boots` | 从脚底量，移动时发射，传送路径不会补点 |
| `bow` | 以箭当前的位置为中心，沿飞行过程循环 |
| `axe` | 跟随投掷位置，砍伐触发时在事件位置播放 |
| `weapon`、`farming` | 在击杀或采收位置按事件独立播放一个周期 |

| 发射器字段 | 含义和范围 |
| --- | --- |
| `shape`、`particle` | 必填。形状见下表。粒子使用完整的 `minecraft:` 标识符，可选列表见 Schema |
| `offset`、`velocity` | 分别是相对锚点的偏移与初始速度参数，默认为 `[0,0,0]`。各轴绝对值分别不超过 8 和 1。原版粒子可能按自身规则处理速度 |
| `space` | 默认 `local`，跟随锚点的水平朝向。朝向 0° 时 +Z 向前，+Y 向上。`world` 固定世界轴。事件和投射物使用 0° 基准 |
| `angle`、`spin` | 绕 Y 轴的初始角度和每刻转速，均默认 0。包括偏移和速度一起转。角度 ±3600°，转速 ±360°/刻 |
| `start`、`end`、`every` | 默认从第 0 刻开始，至 `duration` 前结束，每 1 刻发射一次。`end` 不含在内，间隔为 1 到 400 刻，从 `start` 算起 |
| `count` | 每次发射 1 到 72 个。点默认 1 个，其余默认 8 个。同一设计一刻内合计最多 72 个。多件装备和事件共用每刻 72 个的总预算 |
| `radius`、`height` | 半径默认 0.5，范围 0 至 8。高度范围 ±8。只可用于下表列出的形状 |
| `color`、`toColor`、`scale` | `minecraft:dust` 需要 `color`，`minecraft:dust_color_transition` 另外需要 `toColor`。颜色为 `#RRGGBB`。粉尘大小默认 1，范围 0.01 至 4。其他粒子不接受这些字段 |

| 形状 | 几何 |
| --- | --- |
| `point` | 在 `offset` 发射，不使用半径或高度 |
| `ring` | 以 `offset` 为圆心、`radius` 为半径的水平圆环 |
| `line` | 从 `offset` 到 `offset + [radius, height, 0]` 均匀取点，默认高度 0 |
| `helix` | 绕一圈，沿 Y 轴升高 `height`，默认高度 1 |
| `burst` | 在半径为 `radius` 的球面上分布粒子，附加 0.08 的向外速度 |

试衣间用独立粒子池近似原版寿命和运动。实际颜色、速度和可见数量还会受到原版粒子行为、资源包以及同刻其他效果的影响。
