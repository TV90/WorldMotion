# 远景植被取色

本工具在客户端打包前运行一次。输入必须是原始固定色远景和生成该远景的同一版地图。请留存原始远景，重复处理已经着色的文件会再次改变草地亮度。每个实例复用对应模板的成品，游戏时无需读取存档或下载额外区块。

## 生成

使用 JDK 17 和 1.20.1 的 Forge 开发类路径（含可读映射的 Minecraft、NBT 及运行依赖）。Python 需要 NumPy、OpenCV 和 Pillow。在本目录执行下面的 PowerShell 命令。示例中的 `$cp` 是开发类路径，`$clientJar` 是含原版纹理和群系 JSON 的游戏 JAR，`$region` 为该地图的 region 目录。

```powershell
javac -cp $cp Surface.java
$files = (Get-ChildItem -LiteralPath $region -Filter 'r.*.*.mca').FullName
java -cp ".;$cp" Surface columns.gz @files
python tint.py original.gz columns.gz tinted.gz $clientJar biomes.json
```

`Surface` 只读 1.20.1 的 zlib 区域文件，按原始地表提取方式读取地表和树冠各自高度的群系单元。保留临时索引 `columns.gz.biomes` 直到着色结束。随附的 `biomes.json` 仅摘取当前地图数据包的草色和叶色覆盖值。数据包更新时从对应的 `data/<命名空间>/worldgen/biome/*.json` 同步这些字段。常规群系使用游戏内的降水、温度与颜色表。

工具复用原始网格的植被材质键和光照系数。草地在缩小前按半径 2 格混色。纯草地保留原网格明暗，其他地表按草方块的面积贡献修正。叶片按原始树种区分，云杉、白桦、红树和杜鹃使用各自固定色或原纹理。简化后的树冠按面中心采样，群系交界处与游戏逐方块渲染可能略有差别。

## 发布前校验

将成品与原件解压对比，只有地面和树叶的 RGB 可以改变。顶点、面顺序、材质类别、水面、建筑与立面图案必须保持一致。用同一机位查看林地、草地和岸线，并检查飞行与地面视角的昼夜交接。通过后才将成品放入更新器的 `config/worldmotion/horizon`，沿用原文件名。
