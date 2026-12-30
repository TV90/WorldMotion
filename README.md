# WorldMotion

**给 Minecraft Java 版的已有世界加一层可配置的动态场景。** 在 JSON 中把模型、动作、烟火、声音、屏幕和远景组合起来，指定出现的位置与条件。一个风机模型可以只做一次，在不同地点设置不同角度、转速和起始相位。也可以只做环境音、天空或远山，省去模型制作。

[快速开始](#安装与第一次运行) · [配置参考](examples/) · [大模型辅助开发](#用大模型做二次开发) · [构建](#从源码构建)

适用版本为 **WorldMotion 0.1.26 · Minecraft 1.20.1 · Forge 47.x · Java 17**。

| 想实现的效果 | 使用的能力 |
| --- | --- |
| 旋转风机、扫描天线、旗面飘动 | 模型局部变换、持续旋转、周期摆动、风动变形 |
| 远处飞机掠过、定时巡航 | 直线或时间关键帧路线、速度方向、单双尾迹、移动声源 |
| 烟囱、火焰、信号灯 | 风偏烟柱、喷射或体积火焰、脉冲光晕、间歇触发 |
| 拆掉底座后特效消失，修复后恢复 | 单点支撑、多方块匹配、多个实例共用同一组条件 |
| 平面屏、弧形广告屏 | 本地逐帧视频、独立音轨、可编辑横截面 |
| 视距外的山体、天际线、水面 | 离线远景网格、已渲染区块覆盖检测、雾层与水面反射 |
| 特定地点的天光、云层和街道反光 | 场景级色彩、太阳方向、风和路面材质筛选 |

常规效果由客户端绘制和播放。只使用这些效果时服务器无需安装，其他玩家要看到同样的场景，需自行安装模组及对应配置和资源。动态模型不提供实体碰撞、伤害、命中判定或载具操控，光晕不会改变世界亮度。远景不会增加区块请求、模拟距离或可交互范围。

**服务端光学遮挡查询**。使用 `OpticalTerrain.firstHit(level, from, to)` 的模组需要服务端也安装 WorldMotion，并在 `config/worldmotion/scenes/` 和 `horizon/` 放置对局场景 JSON 及对应的地形文件。按 `dimension` 选取 `atmosphere.terrain`，不同服务器地址的同维度记录必须指向同一文件。玩家登录、切换维度和首次查询会触发后台预热，最多保留四个地图索引，世界卸载时释放。服务端主线程查询仅检查真实区块缺失处的静态固体网格，忽略水面，不反映本局对建筑的破坏。调用方需另行检查真实区块，取较近的交点。返回 `null` 表示数据未知或尚未就绪，`Optional.empty()` 表示没有远景交点。

> **单人世界写入提示**　`panel` 可在集成服务器上连带拆除真实方块。只想控制显示时用 `binding`，省略 `panel`。`/worldmotion off` 只关闭显示和声音，不能当作停用连拆的开关。

## 安装与第一次运行

1. 安装 Forge 1.20.1，以及 **Simple Bedrock Model**（`2.6.0 ≤ 版本 < 3`）。整合包已经提供兼容版本时无需重复安装。
2. 将 WorldMotion JAR 放进当前实例的 `mods/`。从源码构建可见文末。
3. 在当前实例创建 `config/worldmotion/scenes/00_demo.json`。把 `MyWorld` 换成 `saves/` 下的真实文件夹名，注意大小写。
4. 进入对应单人世界的主世界，白天、关闭外部光影包时先观察天空和云层。编辑 JSON 后执行 `/worldmotion reload`，再用 `/worldmotion` 查看状态。

```json
{
  "save": "MyWorld",
  "dimension": "minecraft:overworld",
  "wind": [1.6, 0, -0.7],
  "atmosphere": {
    "horizon": "#B5CDDB",
    "cloud": "#E6EDF2",
    "sun": "#FFE4AE",
    "shade": 0.13
  },
  "presets": {},
  "instances": []
}
```

上例不依赖任何自制资源。状态里出现 `0 instances, 0 models, 0 screens` 是正常的。只配置大气或屏幕时也请保留 `presets` 和 `instances` 两项。

| 客户端命令 | 用途 |
| --- | --- |
| `/worldmotion` | 显示当前场景状态与数量 |
| `/worldmotion reload` | 重读场景 JSON 和绑定文件，重新匹配当前世界 |
| `/worldmotion off` | 停止绘制并静音 |
| `/worldmotion on` | 恢复场景 |

编辑贴图、模型、声音、屏幕文件或资源包内容后用 **F3 + T** 重载客户端资源。首次新增资源包目录时可重启客户端。原版 `/reload` 用于数据包。

## 文件、资源与匹配规则

```text
config/worldmotion/
├── scenes/00_demo.json
├── bindings/supports.json
├── horizon/terrain.gz
└── pack/
    ├── pack.mcmeta
    └── assets/demo/
        ├── models/rotor.json
        ├── textures/rotor.png
        ├── textures/effects.png
        ├── screens/sign.wms
        ├── sounds.json
        └── sounds/motor.ogg
```

只创建实际需要的文件。`pack/` 有 `pack.mcmeta` 时作为低优先级资源包接入，也可使用普通资源包。`demo:textures/rotor.png` 指向 `assets/demo/textures/rotor.png`。声音使用 `sounds.json` 中定义的事件 ID，如 `demo:motor`。场景根字段 `bindings` 和 `atmosphere.terrain` 则分别填 `supports.json` 和 `terrain.gz` 这类文件名，主名只用英文字母、数字、下划线和连字符。

- 单人按 `save` 匹配存档目录，多人按 `server` 匹配客户端使用的服务器地址，忽略地址大小写，显式端口也要写入，如 `play.example.org:25565`。两者至少填一项，可同时配置。
- `dimension` 必须与当前维度 ID 相同。同一地址和维度下的多个插件世界不能仅凭这两个条件区分。
- 仅读取 `scenes/` 顶层的 JSON，按文件名排序，**第一个匹配的场景生效**。多个文件不会叠加，资源激活失败也不会继续尝试下一份。需要多种效果时写进同一场景。
- [查看完整 JSON 示例目录](examples/) 可了解大型配置如何拆分。示例只含场景与绑定定义，不附地图、模型、贴图、音视频或远景数据。按需选取字段并替换资源，避免整目录直接覆盖现有配置。

## 做一台能旋转、能随底座拆除的风机

先准备以转轴为原点的转子模型、贴图和固定底座。以下是完整的场景文件，可替换第一次运行的示例。世界中 `(12, 70, 8)`、`(28, 70, 8)` 需有支撑方块。

```json
{
  "save": "MyWorld",
  "dimension": "minecraft:overworld",
  "models": {
    "rotor": {
      "file": "demo:models/rotor.json",
      "texture": "demo:textures/rotor.png",
      "scale": 1,
      "mipLevels": 3
    }
  },
  "presets": {
    "fan": {
      "model": "rotor",
      "distance": 160,
      "hysteresis": 12,
      "spin": [0, 0, 72]
    }
  },
  "instances": [
    {"type": "fan", "pos": [12.5, 71.5, 8.5], "support": [12, 70, 8]},
    {"type": "fan", "pos": [28.5, 71.5, 8.5], "support": [28, 70, 8], "rotate": [0, 90, 0], "rate": 0.8, "phase": 1.2}
  ]
}
```

**模型定义外观，预设定义行为，实例决定摆在哪里。** 坐标向量顺序为 XYZ，长度单位为格，时间单位为秒，角度单位为度，颜色使用 `#RRGGBB`。

| 层级 | 字段 | 作用 |
| --- | --- | --- |
| `models` | `file`、`texture`、`scale`、`offset`、`rotate` | Simple Bedrock Model 可读模型和纹理，正数缩放，校正局部原点与方向 |
| | `hide`、`flutter` | 隐藏指定骨骼，或用非负强度让旗面随风变形 |
| | `minLight`、`surfaceBias`、`mipLevels` | 最低渲染亮度 0–15，减轻贴面闪烁，多级纹理 0–10。图集留边以避免远处串色 |
| `presets` | `model`、`distance`、`hysteresis` | 模型可省略。显示距离必须为正，已显示后允许额外保留 0 到一倍显示距离，减少边界闪烁 |
| | `spin`、`swing`、`period` | 每秒旋转角，正弦摆动幅度，摆动周期须为正 |
| `instances` | `type`、`pos`、`rotate`、`outlet` | 预设名、世界坐标、实例朝向、烟气出口偏移 |
| | `rate`、`phase` | 正数速率和相位秒数。动画按游戏时间插值，实例时间为 `时间 × rate + phase` |
| | `support`、`binding` | 支撑点或一组方块条件。单点模式取所在格并检查非空气 |

模型以静态初始姿态烘焙和复用，支持立方体和 `poly_mesh` 三角形。需要底座静止、转子转动时，将运动部分拆成独立模型或用 `hide` 分层，再对齐实例原点。多级贴图可利用三线性过滤，设备支持时可使用最高 8 倍各向异性过滤。

### 区块与距离

启用 BFMC 区块热缓存时，WorldMotion 按区块列接收槽位变化，再根据实际可见网格交接远景。Embeddium 更新或删除网格时只标记对应列，未装 Embeddium 时保留轮询校验。

`anchorToChunk` 默认为 `true`，用于让近景跟随已加载区块及客户端有效视距，边缘预留一圈区块。支撑点还要考虑对应区段是否已编译。跨区飞行可设置 `anchorToChunk: false` 并省略固定支撑点。`distant: true` 适合视距外仍需显示的地标，绕过一般锚点限制，远端替代显示仍受支撑状态、绑定和面板条件约束。不要用它掩盖近处的错误坐标。

## 运动路线与特效

下面是一个单独的预设值，放在 `presets` 下并命名为 `flyby`。先在 `models` 定义 `aircraft`，场景根部添加 `"sprites": "demo:textures/effects.png"`。再在 `instances` 中放入 `{"type":"flyby","pos":[0,120,0]}`。

```json
{
  "model": "aircraft",
  "anchorToChunk": false,
  "distance": 500,
  "route": {
    "keys": [[0, 0, 0, 0], [4, 20, 15, 100], [9, 95, 36, 270]],
    "interval": 16
  },
  "trail": {
    "width": 0.8, "seconds": 4, "segments": 48,
    "separation": 4, "behind": 3, "opacity": 0.6,
    "mist": 0.15, "color": "#EEF3FF"
  }
}
```

- **匀速直线**可将 `route` 换成 `{"delta":[0,0,270],"speed":30,"interval":16}`，飞行时长为位移长度除以速度。
- **曲线**按 `[秒, 相对X, 相对Y, 相对Z]` 排列，首项四个零，至少两项，时间严格递增。逐轴 Hermite 插值会抑制拐点过冲。模型沿速度方向转向，按前方为 +Z 校正模型。`keys` 与 `delta`、`speed` 二选一。
- **循环**的 `route.interval` 至少要容纳行程和尾迹存留时间。上例飞行 9 秒，尾迹最多再留 4 秒，第 16 秒开始下一轮。静止预设可直接设 `interval` 和 `duration`，满足 `0 < duration ≤ interval`，烟柱存留时间不得超过持续时间。

### 烟、火、灯与尾迹

这四类效果共用场景根字段 `sprites` 指定的 2∶1 透明图集，左半放烟雾，右半放中心明亮、边缘渐隐的光斑。各效果可在同一预设中组合。根字段 `wind` 控制风向与漂移，云层取水平方向。

| 预设字段 | 参数与约束 |
| --- | --- |
| `trail` | 必须有路线。`width`、`seconds` 为正，`segments` 为 2–256，`opacity` 大于 0 且不超过 1，`mist` 为 0–1，`color` 为颜色。`separation` 为零时单条，否则双条，`behind` 控制后移 |
| `plume` | 正数 `height`、`width`、`seconds`，`count` 为 1–512，`opacity` 大于 0 且不超过 1。用 `color` 和 `endColor` 渐变，`baseWidth` 从 0 到 `width`，`spread` 控制散开，`bend` 为 0–1，`windScale` 非负 |
| `fire` | 正数 `radius`、`height`，`count` 为 1–128，`color` 指定色调。`jet` 切换喷射，`volume` 启用切片式体积表现 |
| `light` | `offset` 为灯位偏移，`color` 为光色，`period`、`radius` 为正。`duty` 大于 0 且不超过 1，`minimum` 为 0–1 |

### 给设备加声音

将 `"sound": {"id":"demo:motor","range":48,"volume":0.7,"pitch":1,"doppler":0.4}` 加进预设。位置音效建议使用单声道 OGG，检查主音量与环境音量。`range` 为正，`volume`、`doppler` 均为 0–1，`pitch` 为正。`relative: true` 用于相对听者播放的环境声。普通位置音按距离衰减，声源可跟随移动，不要求出现在画面内。场景级 `maxVoices` 默认 10，可设 0–64，按优先级控制实例音源数量，屏幕声音单独处理。

## 对真实方块作出反应

在场景根部加入 `"bindings": "supports.json"`，需要联动的实例或屏幕加入 `"binding": "motor_base"`。下面的内容保存到 `config/worldmotion/bindings/supports.json`。

```json
{
  "motor_base": {
    "removeOn": "any",
    "parts": [
      {"from": [12, 69, 8], "to": [12, 70, 8], "block": "minecraft:iron_block"}
    ]
  }
}
```

`any` 表示任一格不匹配就隐藏，`all` 表示全部不匹配才隐藏。恢复方块后重新判断。坐标为整数，范围含两端，省略 `to` 即单格。每组最多 65,536 格，组内不能重叠，使用已注册的非空气方块 ID，不匹配朝向等属性。系统按区块与坐标建立索引，监听变更并按 40 个游戏刻分批复核。未加载区域保留最后已知状态。

**可选的单人连拆**在实例内定义 `panel`，用 `from`、`to` 描述固定 X 或 Z 的竖直平面，`rows` 从下至上每行填一个方块 ID。每轴最多 32 格，面板不能重叠，`support` 必须在面板内。未绑定或使用 `any` 时，成功破坏或爆炸后会在游戏刻结束时移除其余已加载且相符的面板方块。`all` 模式允许逐格拆除。首次配置建议使用测试世界验证。

## 本地平面屏与曲面屏

在场景根部的 `screens` 数组中添加以下对象。屏幕使用专用逐帧文件和独立的声音事件，需要自行准备匹配时长的素材。

```json
{
  "file": "demo:screens/sign.wms",
  "sound": "demo:sign",
  "block": "minecraft:iron_block",
  "support": [0, 70, 0],
  "pos": [0.5, 74, 1.05],
  "yaw": 0, "width": 16, "height": 9,
  "profile": [0, 0.35, 0.5, 0.35, 0],
  "distance": 96, "range": 32, "volume": 0.65
}
```

`pos` 是屏幕中心，`yaw` 为 0 时朝 +Z，90 度朝 +X。`profile` 是从一侧到另一侧等间隔的局部深度，允许 2–1,025 项，默认 `[0,0]` 为平面。宽高比应与素材一致，误差容限约 0.1%。支撑格需要加载并匹配 `block`，也可指定 `binding` 接管匹配。满足 `distance ≥ range > 0`，音量为 0–1。背面不显示画面，声音减至 12%。

<details>
<summary>制作 WMS1 视频文件</summary>

按大端序依次写入 ASCII 标记 `WMS1`、宽、高、帧率、帧数，后四项均为 32 位整数。随后写入 `帧数 + 1` 个 32 位整数偏移和顺序拼接的 JPEG 帧。偏移以 JPEG 区起点为零，严格递增，末项等于数据区总字节数。每帧尺寸须与文件头一致。

上限为 1920 × 1080、60 FPS、36,000 帧、128 MiB JPEG 数据。压缩数据常驻内存，后台线程按需解码当前帧，音画按播放起点与暂停状态同步。不能把 MP4 直接改扩展名使用。

</details>

## 天空、云层、远景和反射

`atmosphere` 中的 `horizon`、`cloud`、`sun` 三种颜色必填，`shade` 为 0–0.65。可在第一次运行的示例上逐步加入以下选项。

| 字段 | 用途 |
| --- | --- |
| `sunDirection` | 固定太阳方向，Y 必须大于 0 |
| `shaderProfile` | `default` 或 `harbour`，后者走独立渲染路径 |
| `terrain` | `horizon/` 中预制的远景网格文件名。修改地形后需重新制作相应数据 |
| `terrainOnly` | 抑制通常的日间大气处理。使用固定太阳方向时仍要考虑对应天空路径 |
| `seamless`、`mistFloor` | 默认渲染路径可依据已编译区段衔接近远景，后者控制低处雾层边界 |
| `highPrecision` | 可选。默认着色路径且启用 `seamless` 时，先用独立的线性深度缓冲绘制远景，再合成到世界，缓解远山表面闪烁。会多占用一组与窗口等大的颜色和深度缓冲 |
| `fieldWaterY` | 可选。高于或等于此世界坐标 Y 的远景水面按梯田处理。近处保留真实水面，接近视距边缘时再渐显远景。默认值 32768，通常不会选中水面 |
| `water`、`reflectionBounds` | 水色与反射采样范围 `[最小X, 最小Z, 正数边长]`。反射使用 1024 × 1024 高度近似 |
| `pavement`、`streetMinY`、`streetMaxY` | 用方块 ID 数组和闭合高度区间筛选露天路面，最小值不能超过最大值。配合远景与固定太阳方向，在相机附近 89 × 89 区域处理 |

**如何设置近远水面过渡**　先测量远景网格中的江面和最低梯田水面。例如江面为 64、梯田从 68 开始，可以将 `fieldWaterY` 设为 `64.5`。该筛选按高度生效，同高度的池塘也会被选中。两类水面高度重叠时不宜使用。以 32 区块有效视距为例，已加载区域内在 472 至 498 格间渐显，尚未加载的远处区块可先显示远景水面。使用默认着色路径测试，保留低处江面的原有反射。

**制作远景数据**　先从地图导出地表高度、材质和水位。陡崖、屋面和洞口需要额外几何，单张高度图无法表达悬空的洞顶。相邻网格应共享边界点，洞内外分别检查可见面。编写导出器时，依照 [Horizon.java](src/main/java/top/tv90/worldmotion/Horizon.java) 的读取顺序、版本、坐标和顶点格式生成文件，先用一小片地形验证，再扩大范围。为了兼容已有配置，加载 `silk_road.gz` 或 `silk_road_local_140.gz` 时，默认着色路径下的 `seamless` 模式会自动启用高精度合成。

远景结合画面深度和区块编译状态进行合成，无法随真实地形编辑自动更新，不依赖 Distant Horizons。启用可检测的 Iris/Oculus 光影包时会跳过阴影通道并调整合成阶段，保留外部天空和雾效。不同光影包的深度与颜色处理可能改变结果，调试时先关闭外部光影。

[远景着色工具说明](tools/horizon/README.md) 介绍如何利用匹配的世界给已有固定色远景重新着色。工具需要 JDK 17、Python、NumPy、OpenCV 和 Pillow，仅提供着色步骤，不包含从零生成全部网格的流程。

## 排查与性能

| 现象 | 检查顺序 |
| --- | --- |
| `Idle`、`Off`、`No matching scene` | 确认已经进入世界、模组已开启，再看实例目录、文件名排序、存档名或服务器地址与维度 |
| `Invalid scene` 或 `keeping previous configuration` | 查看 `logs/latest.log`。重载会校验全部配置，其他世界的坏文件也会导致沿用旧配置 |
| `Scene not activated` | 解析通过后的资源加载仍可能失败。检查资源路径、贴图、骨骼名、声音和远景文件，修复后重载 |
| 模型消失或闪动 | 先核对 `support`、`binding`、实际区块与 `distance`，再调整 `hysteresis` 和贴面偏移 |
| 屏幕不亮或 `Disabling screen` | 检查正面方向、支撑状态、宽高比、WMS1 帧表和音轨 |
| 帧率或内存吃紧 | 先减小显示半径、烟火数量、尾迹段数、屏幕分辨率与帧数。复用模型，避免将大量近景对象设为常驻远景 |

## 用大模型做二次开发

可以把 WorldMotion 的源码和一份精简配置交给能读代码的模型，先让它判断需求属于配置、资源、离线生成工具还是运行时。使用大模型是开发方法，玩家运行模组无需接入模型服务。

### 准备上下文

1. 新建工作分支并记录基线。提供 Minecraft、Forge、模组版本，说明是否开启外部光影。给出要改变的画面，最好配一组固定机位的截图、坐标、偏航角、俯仰角和视距。
2. 先提供 [Scene.java](src/main/java/top/tv90/worldmotion/Scene.java) 的字段和 `validate()`、[WorldMotion.java](src/main/java/top/tv90/worldmotion/WorldMotion.java) 的加载入口，再选与需求直接相关的文件。要改烟雾就加 `Effects.java`，要改运动就加 `Actor.java`、`Stage.java`，要排查远景就加 `Horizon.java`、`ChunkCoverage.java` 和对应着色器。
3. 从[参考配置](examples/config/worldmotion/)抽取一个完整实例，连同它的预设、模型、绑定组和实际资源清单一起提供。大批同类实例只给两三个样本和坐标表，让模型生成可重复执行的转换脚本。不要上传账号令牌、启动参数、私有服务器地址和整个存档。

### 可复制的任务示例

**给现有场景添加可破坏的旋转部件**

```text
你正在维护 Forge 1.20.1 的 WorldMotion。先检查当前提交的 Scene.validate、
Binding、Actor 和资源加载逻辑。我要给已有场景加一台可拆的风机。
我提供了叶片模型、贴图、轮毂坐标、局部转轴、机舱方块及方块 ID。
先列出还缺的信息并标明单位。只用已实现的字段，保留其他实例。
给出最小 JSON 补丁、资源路径和验证步骤。不要把模型轨迹当成实体碰撞。
验收时转一整圈检查穿模，拆掉机舱检查叶片消失，再复原并重载场景。
```

**添加一项原版配置尚未提供的能力**

```text
给运动预设增加一个可选的启动延迟，单位为秒。先从代码确认 phase、rate、
interval、游戏时间、声音和尾迹的现有语义，判断能否用现有配置实现。
需要扩展时先解释字段放在哪一层以及为何，默认值必须保持旧场景行为。
先写能重现问题的测试，再做最小修改。验证零值、负值、正值、循环边界、
暂停、重载和切换世界。同步更新字段说明和一份可运行示例。
输出改动文件、构建结果、实测记录及尚未验证的部分，不自动发布。
```

**定位接缝或闪烁**

```text
固定镜头和时间，对比开关远景、不同视距、短距离平移的截图。
先区分真实方块、烘焙网格、区块完成状态和 GPU 深度精度。
逐项说明证据。先验证一项修改，再检查洞内向外、山边、透明水面、
高空和已拆除物体。保留对照图与复现坐标，不用浓雾或缩短视距掩盖问题。
```

### 合并前检查

- 配置改动要解析 JSON，核对选择器、字段、枚举、坐标和资源依赖。未知字段可能被忽略，JSON 能解析并不保证功能会生效。用 `/worldmotion` 确认命中了预期场景。
- 代码改动要查看 `git diff --check` 与实际差异，执行 Gradle 构建，检查最终 JAR 包含模组元数据、Mixin 映射和新增着色器。Gradle 显示 `test NO-SOURCE` 时没有运行单元测试。
- 在独立测试世界中复拍相同视角，分别验收近景、远景、卸载再载入、场景切换和旧配置。让模型记录可复现步骤、前后差异、帧时间与仍不确定之处，人工查看关键画面再合并。

## 从源码构建

工程使用 Java 17、Forge 47.4.13 和 Gradle 8.8。在仓库根目录使用自带的 Gradle Wrapper，Windows 运行 `.\gradlew.bat build`，Linux 或 macOS 使用 `./gradlew build`。首次构建需要联网解析依赖，输出位于 `build/libs/worldmotion-1.20.1-0.1.26.jar`。

模组元数据声明为 `All Rights Reserved`。分发自制场景前请确认每份资源的使用权限。
