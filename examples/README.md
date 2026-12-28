# 场景配置参考

目录保留客户端 `config/worldmotion` 的层次。下列 JSON 用于阅读字段、改写选择器及复用配置结构。宿主存档、远景缓存、外部模型、材质、音效和媒体文件需要开发者自行准备。

| 示例 | 入口 | 对照文件 | 适合研究 |
| --- | --- | --- | --- |
| 破晓行动 | [场景](config/worldmotion/scenes/dawnbreaker_local_140.json) | [绑定](config/worldmotion/bindings/dawnbreaker_local_140.json) | 城市天光、路面、模型贴附、可破坏招牌 |
| 水坝风云 | [场景](config/worldmotion/scenes/lancang_dam_local_140.json) | 无方块绑定 | 水面反射范围、低空雾层、远景衔接 |
| 火线风暴 | [场景](config/worldmotion/scenes/firestorm.json) | [绑定](config/worldmotion/bindings/firestorm.json) | 烟尘火焰组合、环境音与局部声源 |

建议从一个预设和一个实例开始。将 `save` 改成自己的存档文件夹名，按目标地图更换坐标和绑定方块。检查 `sprites`、`models`、`sound.id`、`atmosphere.terrain` 引用的资源。没有可用远景时先移除 `terrain`，没有对应模型或音效时移除相关预设及其实例。完整配置只适合匹配的资源和地图版本。
