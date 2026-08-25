# NBT-debugger（Minecraft 26.2 / Fabric Loader 0.19.3）

当前源码版本：**1.0.12（待实机验证）**

NBT-debugger 记录 Jigsaw 生成过程，并提供 Alt+J 世界内 NBT 调试。日志路径继续保持为：

```text
.minecraft/logs/jigsaw/latest-jigsaw.log
```

## 世界内调试

- `Alt+J` 开启或关闭；关闭时立即清除全部发光、名称和固定状态。
- 十字准心命中 NBT 包围盒时显示白色荧光和模板名。
- 左键固定为黄色，并显示蓝色直接母 NBT、绿色直接子 NBT。
- 固定后左键空处取消固定。
- 红色只表示真实 Piece 母子 Jigsaw 连接；没有固定 NBT 时不显示。

## 单一生成方式按钮

HUD 左上角只有一个按钮，文字为“当前：游戏默认”或“当前：模拟自然”。调试开启后按住 `Alt` 释放鼠标，点击一次切换一次状态，并立即关闭按钮鼠标状态、恢复准心。默认是游戏默认。

1.0.8 保留单按钮交互。准心跨最多 3 个不同源 NBT 的生成树选择；同一射线命中多个包围盒时优先体积更小的 NBT，再以距离打破平局，减少大型 source 对 child/terminator 的遮挡。

## 游戏默认

完整保留原版 Jigsaw 方块 Generate 行为。

原版 `getRandomNamedJigsaw` 只按 name 选择根模板的定位点，不要求它与手动源 Jigsaw 相邻、方向相对或通过 `JigsawBlock.canAttach`。旋转在选择前已经确定；`TERRAIN_MATCHING` 后续还可能垂直移动根 Piece。这个 named start 也不会从根 Piece 的 Jigsaw 列表中移除，所以同一个 Jigsaw 随后仍可能连接真正的子 Piece。

named start 仅记录为日志诊断数据，不显示为源 NBT → 根 NBT 红色连接。1.0.7 在原版实际执行 `pieces.add(child)` 时捕获真实父子关系，并利用双方 reciprocal junction 与 `JigsawBlock.canAttach` 锁定接口；因此固定模板时两端红框来自原版真实接受事件，而不是事后距离猜测。

## 模拟自然

使用最近由 `/place template` 登记且包含被操作 Jigsaw 的 NBT 作为真实根 Piece：

- 将起始 NBT 的完整包围盒从原版可用空间中扣除。
- 只把玩家本次操作的 Jigsaw 作为根接口交给原版 `JigsawPlacement.Placer`；接受的子 Piece 再按原版扩展自身接口。
- 模板池、旋转、joint、name/target、优先级、深度与碰撞继续由原版处理。
- 起始 NBT 本身进入生成树，不虚构额外源 → 根连接。
- 只放置新增子 Piece，不覆盖已放置的起始 NBT。
- `addPieces` 返回后用完整 Piece 列表补全调试快照，避免只剩起始 NBT。
- 根 Piece 只提供本次操作的一个 Jigsaw；它生成出的子 Piece 再按原版继续扩展自身 Jigsaw。
- 当前三棵调试树中的 child/terminator 也可作为新的模拟自然源。

找不到已登记源 NBT 时安全回退游戏默认。当前模式状态面向单人游戏/集成服务端，独立客户端与独立服务端尚无状态同步。

1.0.12 增加重进世界后的持久源定位：若本次会话没有旧 Piece 的调试快照，但被点击 Jigsaw 位于世界 SavedData 保存的 Piece 包围盒内，模组会用体积最小的包含盒重建本次模拟自然根。这样不会降级到绕过历史碰撞盒的游戏默认路径。旧树和旧日志仍不恢复。

## 三个源 NBT 生成树区域

- 游戏内最多检测 3 个不同源 NBT 的生成树区域。
- 同一源 NBT 再生成更新原区域；第 4 个不同源 NBT 淘汰最旧内存区域。
- 每个区域可独立悬停、固定及查看直接母子和配对；不会跨树串联相同 Piece ID。
- 区域仅存在于本次进入的世界内，退出世界即清空。

最多三树、重进世界日志清空以及 1.0.10 模拟自然子 NBT 定位均已通过实机确认；1.0.12 保留这些实现。

## 实时追加日志

Generate 开始立即写 BEGIN 与请求生成类型、sourceKey、源 Jigsaw 位置和全部属性；实际模式解析写 MODE；每个原版接受的 child 立即写配对；结束再写完整树与生成前后变化。内存树淘汰不会覆盖本次运行的日志历史。

配对红框/日志坐标是经过模板旋转、Piece 平移和 Piece 级 terrain 高度计算的规划世界坐标，捕获时仍早于最终 `place` 与 placement processors，因此可能与最终被处理器改变的方块坐标不同。

## 1.0.9 世界会话与模拟自然修复

- 每个 MinecraftServer 世界 `loadLevel` 都会重新建立 `latest-jigsaw.log`，不会继承上次进入世界的事件、放置登记或生成树区域。
- 世界中此前已经存在的 NBT 不会自动加入调试树；只记录进入后新执行的放置与生成。
- 模拟自然在每个原版 accepted child 到达时直接发布渲染快照，不再等待完整结束汇总。
- 放置预览 source 与模拟自然 root 共用稳定调试 ID 0，生成前固定 source 后，生成完成仍保持选择并显示直接 child。
- `INTERNAL PIECE TRACE` 是本次 Generate 的原版 Piece 诊断，不是扫描旧 NBT；标题已移除遗留的 `v1.0.2` 格式标签。

## 1.0.10 模拟自然子 NBT 定位修复

1.0.9 已经在每个 accepted child 到达时保存 Piece 世界包围盒，但快照导出根 Piece 时，`int` 与可空 `Integer` 混用的条件表达式会把根的合法 `null parentId` 隐式拆箱，产生 `NullPointerException`。该异常使整棵新快照发布失败，客户端只能继续看到 `/place template` 的源 NBT 预览。

1.0.10 改为显式分支保存根父编号：模拟自然根仍为调试 ID `0`，父编号保持 `null`；子 Piece 的父编号映射为 `0`。准心和固定选择使用捕获时复制的不可变 Piece 包围盒，不依赖原版生成后是否仍保留物理碰撞对象。

## 1.0.11 村庄 expansion hack

原版村庄结构配置使用 `use_expansion_hack=true`。1.0.11 在模拟自然来源模板属于 `minecraft:village/` 时恢复该参数，使浅层 `TERRAIN_MATCHING` 道路包围盒为 `building_entrance` 所连接的刚性房屋预留纵向空间；其他结构仍使用 `false`。

命令源 NBT 与所有完成 Piece 的碰撞箱按维度永久保存在世界 SavedData 中，不写入或恢复 `latest-jigsaw.log`。重进世界后旧盒只继续作为原版共享生成空间中的既有结构占用区，不恢复 HUD 树。当前三棵可视树内的子 NBT 可作为自然源；退出后可视树仍按既有协议清空。

模拟自然保留原版对 Piece-local 碰撞空间、terrain matching 与 expansion hack 的处理。它的目标是把已放置旧 NBT 当作尚未扩展的自然根，并从指定接口非侵入式接续；不会以“所有历史包围盒绝对不可进入”替换原版规则。

## 1.0.12 重进世界后的碰撞保护

1.0.11 已把源和完成 Piece 的六坐标盒写入世界 SavedData，但重进世界会按协议清空运行时树。旧实现随后无法解析被点击 Jigsaw 所属 Piece，因而把“模拟自然”降级为游戏默认；默认入口不读取永久盒，这就是房屋仍破坏旧结构的原因。

1.0.12 在无法从本次会话树定位时，按被点击 Jigsaw 坐标查找体积最小的永久盒，扫描盒内现存 Jigsaw 并重建本次生成根。生成仍扣除当前源盒和该维度全部永久盒。这个过程只服务于新生成，不恢复旧 HUD 树，不把旧事件写入新日志。

每轮只交付源码 ZIP，不交付 JAR。
