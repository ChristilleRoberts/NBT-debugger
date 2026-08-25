# DevelopLog

## 1.0.12 — 当前测试版本

状态：**待用户实机验证。**

### 本轮唯一问题

- 1.0.11 已将命令源和完成 Piece 的包围盒写入世界 SavedData。
- 退出世界会按既定规则清空 `/place template` 登记和三棵运行时调试树。
- 重进后点击旧 Piece 内的 Jigsaw，`findNaturalSource` 因没有运行时 Piece 而返回空，`JigsawBlockEntityMixin` 将请求模式降级为 `GAME_DEFAULT`。
- 游戏默认生成入口不读取 `PersistentCollisionData`，所以 SavedData 中的盒虽然仍在，后续房屋生成却绕过了它们。

### 针对性修复

- `PersistentCollisionData.smallestContaining` 按 Jigsaw 世界坐标查找体积最小的永久盒。
- `findNaturalSource` 只在本次会话登记和三树 Piece 都找不到时使用永久盒，并确认盒内仍存在本次点击的 Jigsaw。
- 找到后保持 effective mode 为 `SIMULATE_NATURAL`，重建本次根 Piece；`createNaturalFreeSpace` 继续扣除该维度全部永久盒。
- 旧盒没有模板 ID 时，从盒内实际 Jigsaw pool 判断是否需要村庄 expansion hack。
- SavedData 编码未变化；1.0.11 已保存的盒无需迁移。

### 保持不变

- 重进世界仍创建新日志并清空三树调试区域；旧树不会自动恢复，也不会写入新日志。
- 三个不同源 NBT 区域、实时日志、悬停/固定/母子显示和游戏默认模式均未修改。
- 只有玩家再次操作旧 Piece 内现存的 Jigsaw 时，才把该永久盒用作这一次模拟自然生成的根。

### 必须实测

1. 模拟自然生成街道后退出并重进同一世界。
2. 在旧街道 Piece 内操作仍保留的 Jigsaw，日志 MODE 应为 `SIMULATE_NATURAL`，理由为 `persisted_piece_source_rehydrated_after_world_reentry`。
3. 新房屋不得进入旧源或任一旧 Piece 的已保存包围盒。
4. 重进后的 HUD 仍为空，直到产生新的生成事件；新日志不得出现旧生成树内容。

## 1.0.11 — 当前测试版本

状态：**待用户实机验证。**

### 1.0.10 实机结论

- 模拟自然 source、child、terminator 悬停/固定及直接母子显示通过。
- 最多 3 个源 NBT 树区域和重进世界清空日志继续通过。
- fountain01 层数 3 生成接受 48 个 Piece，但没有 houses Piece；街道产生了大量 `building_entrance`。

### 根因与修改

- 原版 `village_plains` JigsawStructure 配置使用 `use_expansion_hack=true`。
- 1.0.10 的 `NaturalJigsawGenerator` 对所有来源硬编码 `false`，使浅层 `TERRAIN_MATCHING` street 的局部包围盒没有按可能连接的刚性房屋高度扩展，房屋候选被空间检查拒绝。
- 1.0.11 根据源模板 ID 判断：`minecraft:village/` 使用 `true`，其他来源保持 `false`。
- 模拟自然根过去把源 NBT 内全部 Jigsaw 返回给 Placer，所以一次点击会让所有根接口以相同最大层数开始扩展。1.0.11 改为根只返回本次操作的一个 Jigsaw；接受的 child 再走原版全部后续接口。
- 当前三棵调试树内的 child/terminator 可作为自然源；重叠包围盒优先选择体积更小、深度更大的 Piece。
- 命令源和完成 Piece 的包围盒按维度写入世界 SavedData，退出重进后继续加入共享碰撞空间，但不写入日志、不恢复 HUD 树。
- 曾考虑强制禁用原版 Piece-local 碰撞空间；用户认为限制过严，最终实现已撤销该方案，保留原版内部接口、terrain matching 与 expansion hack 语义。

### 持久化边界

- 永久数据只保存碰撞盒；`latest-jigsaw.log` 仍只记录当前进入世界后的生成事件。
- 子 Piece 作为可操作自然源依赖当前三棵快照；重进世界后不恢复旧可视树或自然源选择。

### 必须实测

- fountain01 模拟自然生成树出现房屋 Piece。
- 单击一个 street/house_entrance 只启动该根接口，后代按原版继续扩展。
- 当前 child 可作为自然源；重进后历史盒继续参与共享空间碰撞。
- 房屋与道路保留原版村庄局部空间、terrain matching、expansion hack 及碰撞结果。
- 非村庄模拟自然来源行为不变。

## 1.0.10 — 实机确认通过

状态：**用户已确认本节列出的实机行为。**

### 已确认并保持不变

- 最多 3 个不同源 NBT 生成树区域已实机通过。
- 1.0.9 每次重进世界截断日志、清空旧区域已实机通过。
- 本轮不修改上述生命周期、容量、生成或日志追加路径。

### 新日志定位的唯一根因

- `latest-jigsaw(5).log` 中 accepted child、Piece 与接口数据持续产生，证明原版自然 Placer 及捕获逻辑正常。
- 每次 accepted child 后都出现 `SNAPSHOT ERROR`；`latest.log` 堆栈固定指向 `buildDebugSnapshot` 的 `debugParentId` 计算。
- 模拟自然根应当使用调试 ID `0` 且没有父节点。旧条件表达式混合 primitive `int` 与 nullable `Integer`，Java 在选择 `null` 分支时仍尝试 `Integer.intValue()`，导致整份快照发布失败。
- 客户端因此保留生成前的源 NBT 预览；不是原版生成结束后删除碰撞箱。Piece 包围盒已经由 `ensurePiece` 复制，只是没有成功发布到客户端。

### 针对性修改

- 只把根 `debugParentId` 改为显式 `if/else`：默认模式根可指向起始模板 ID `0`；模拟自然根明确保持 `null`；普通子 Piece 继续映射真实父 ID。
- 不改 `NaturalJigsawGenerator`、碰撞可用空间、accepted child 捕获、三树容量或世界日志重置。
- 预期结果：首次 accepted child 后即可发布含 source/child 的完整快照；固定 source 显示直接 child，准心可命中 child/terminator。

### 必须实测

- 模拟自然固定 source 后生成，source 保持黄色、直接 child 显示绿色。
- 取消固定后，准心可分别使 child 与 terminator 白色发光并可左键固定。
- 新的 `latest.log` / `latest-jigsaw.log` 不再出现 `SNAPSHOT ERROR` 或 `Integer.intValue()`。

## 1.0.9 — 当前测试版本

状态：**历史测试版本。**

### 1.0.8 实机证据

- 三个不同源 NBT 生成树区域及其容量逻辑已确认通过。
- 模拟自然事件 #1、#4 均实时记录了 12–15 个 accepted child 及真实配对，但之后没有 `FINALIZE`/完整 `JIGSAW GENERATE #` 段。
- 调试画面仍只使用 `/place template` 发布的源 NBT 预览：固定源不显示 child，准心不能选择其他 Piece。
- 游戏默认事件 #2、#3 能正常写完整 `INTERNAL PIECE TRACE`。

### 根因

1. 1.0.8 只在模组 `onInitialize` 时截断日志；退出单人世界再进入只重建 IntegratedServer，不会重新初始化模组，所以旧世界事件继续保留。
2. 模拟自然渲染快照与完整 `end` 汇总耦合。日志证明 Piece 接受链成功，但结束阶段没有完成，因此接受数据没有替换源 NBT 预览快照。
3. 源 NBT 预览使用调试 Piece ID `0`，模拟自然根内部 trace 使用 `#1`；快照即使替换，生成前固定的 `sourceKey+0` 也会失效。
4. `INTERNAL PIECE TRACE (v1.0.2)` 中的版本号是旧日志段格式标签，不是模组版本，容易被误认为旧世界数据。

### 针对性修改

1. 新增 `MinecraftServerMixin`：`loadLevel` 开始时重建世界会话日志、清空登记/树/计数器；`stopServer` 开始时清空内存区域。
2. `recordPlacedTemplate` 与 `begin` 保留 server 身份兜底，确保生命周期 Mixin 异常时首个相关事件仍初始化正确世界。
3. `captureAcceptedChild` 每接受一个 Piece 就安全发布当前快照；`captureCompletedNaturalGeneration` 补全后再发布一次，不再依赖完整汇总成功。
4. 模拟自然内部 root trace `#1` 映射为稳定调试 ID `0`，子节点 parent/connection 同步映射，生成前固定选择得以保留。
5. `end` 在世界扫描前先发布一次快照，并写 `FINALIZE BEGIN`；汇总异常被记录为 `FINALIZE ERROR`，不会再打断生成或丢弃已捕获树。
6. 完整日志标题改为 `GENERATION TREE` / `INTERNAL PIECE TRACE`，移除遗留的 `v1.0.2` 标签。

### 必须实测

- 退出世界再进入同一存档后，日志只含新的 1.0.9 世界会话头；三个区域为空。
- 模拟自然生成前固定 source，生成后仍为黄色且直接 child 为绿色。
- 准心可分别悬停并固定 child/terminator；固定后直接母子和两端红框正确。
- 模拟自然日志出现 `FINALIZE BEGIN`；若出现 `FINALIZE ERROR`，需附完整日志以继续定位非渲染汇总故障。

## 1.0.8 — 三树区域已确认，模拟自然问题转入 1.0.9

状态：**历史测试版本。**

### 1.0.7 实机反馈

- 模拟自然完成生成，但 `latest-jigsaw.log` 只有启动头。
- 模拟自然只能看到起始 NBT，十字准心不能悬停其他 Piece，固定起始 NBT也没有直接子模板。
- 需要同时调试多个不同源 NBT，但上一版全局只保存一个 `latestSnapshot`。

### 根因

1. 日志只在 `end` 一次性写完整事件；模拟自然入口若未建立/结束会话或中途失败，不留下 BEGIN 或接受进度。
2. `/place template` 和生成结束都覆盖同一个全局快照；后一次源预览可覆盖已有树，客户端也没有生成树身份。
3. 客户端用单个 Piece ID 表示悬停/固定，无法跨树区分相同 Piece ID。
4. 大源 NBT 包围盒在准心射线上可能先于小 child 命中，仍会遮挡生成 Piece。

### 本轮实现

1. `begin` 立即追加 BEGIN，记录请求生成类型、源 NBT/sourceKey 和源 Jigsaw 全部属性；模式解析追加 MODE。
2. 原版 `pieces.add(child)` 接受点立即追加父子 Piece 与配对 Jigsaw 两端；`end` 继续追加完整汇总，不改变本次运行内的追加历史。
3. `JigsawDebugState` 改为按 sourceKey 保存最多 3 个不同源 NBT 区域；同源更新，第 4 个淘汰最旧内存区域，日志不受影响。
4. 客户端以 `sourceKey + pieceId` 标识选择，跨 3 个区域射线检测；固定后只读取所属树的直接母/子和连接。
5. 同一射线命中多个 NBT 时优先更小体积，再比较距离，减少源大包围盒遮挡 child/terminator。
6. 日志明确配对坐标是旋转/平移和 Piece 级 terrain 高度处理后的规划世界坐标，早于最终 `place`/placement processors。

### 必须实测

- 模拟自然日志至少出现 BEGIN、MODE、ACCEPTED CHILD（有 child 时）和完整结束事件。
- 连续生成 3 个不同源 NBT 后都能悬停/固定；第 4 个只淘汰最旧区域，日志仍含前四次事件。
- 同一源 NBT 再生成只更新原区域。
- 模拟自然固定 source 显示直接 child；固定 child 显示 source 母节点，配对两端均有红框。

## 1.0.7 — 已实机发现问题

状态：**历史测试版本。**

### 1.0.6 实机反馈

- 模拟自然生成后，固定起始 NBT 看不到直接子模板。
- 十字准心只能使起始 NBT 发光，不能选择其他生成 Piece。
- 游戏默认模式下，固定 Piece 时部分真实子连接没有双端红框。
- 本次新日志只有启动头，没有生成事件；运行时 Piece 数量无法直接从日志复核，因此结合截图和 1.0.6 数据流定位。

### 根因

1. 玩家相机位于起始 NBT 大包围盒内时，旧射线命中距离恒为 0，起始 Piece 永远胜出，外部 Piece 无法悬停或固定。
2. 父子关系原先在 `tryPlacingChildren` RETURN 后按列表增量反推；这不是原版接受 child 的权威事件。
3. 接口坐标原先用最终 Piece Jigsaw 列表重新做严格“前方一格”匹配；`TERRAIN_MATCHING` 垂直投影或重建坐标差会使真实已接受连接变成零匹配，从而漏掉红框。
4. 模拟自然只依赖实时 Mixin 追踪，没有在自定义 `addPieces` 返回后用已持有的完整列表兜底，追踪缺口会让快照退化为起始 Piece。

### 本轮实现

1. 在原版 `List.add(child)` 调用点增加 `ModifyArg`，精确捕获 parent、child、depth。
2. 接受时读取 parent/child 最新 reciprocal `JigsawJunction`，以其 X/Z 锁定接口列，并用 `JigsawBlock.canAttach` 校验。
3. `NaturalJigsawGenerator` 在 `addPieces` 返回后调用 `captureCompletedNaturalGeneration`，补齐完整 Piece 列表中未被实时捕获的节点。
4. 射线选择忽略包含相机的大包围盒，优先选择射线命中的外部 Piece；无外部命中时再回退到包含相机的最小 Piece。
5. 红色连接继续只由固定 Piece 的真实直接母/子关系触发，并始终加入 source/target 两端。
6. 默认 named start 仍仅为诊断元数据，不进入连接快照。

### 必须实测

- 模拟自然：固定 source 显示直接 child；固定 child 显示 source 母节点。
- 玩家在 source 包围盒内部时仍能悬停、固定外部 Piece 和 terminator。
- 游戏默认：每条直接真实连接的两个 Jigsaw 均为红框。
- named start 无红框；未固定 NBT 时无红框。

## 1.0.6 — 已实机发现问题

状态：**历史测试版本。**

### 1.0.5 实机反馈与证据

- HUD 应为一个状态切换按钮，而不是两个独立按钮。
- 模拟自然时可悬停发光，但左键无法固定。
- 新日志中源 Jigsaw 为 `west_up @ (-5981,-6,-20370)`，原版选中的根 Jigsaw 为 `north_up @ (-5982,-7,-20370)`；它们不在同一水平面，方向也不相对。
- 同一个根 Jigsaw 随后又和 `south_up @ (-5982,-7,-20371)` 的子 Piece Jigsaw 形成真实连接。

### 原因

1. 模式选择打开时，1.0.5 无条件吞掉左键；状态未及时关闭便无法执行 NBT 固定。
2. 原版 `getRandomNamedJigsaw` 使用已经确定的根旋转，只比较 name；`TERRAIN_MATCHING` 后续还可垂直移动根 Piece。
3. named start 只是根模板定位点，不是 `canAttach` 配对，也不会从根 Piece 的 Jigsaw 列表移除，所以 Placer 后续仍可使用它连接子 Piece。

### 本轮实现

1. 模组名称改为 NBT-debugger，版本 1.0.6。
2. 两个模式按钮合并为一个按钮，点击切换状态并立即关闭按钮鼠标状态。
3. 按钮外左键先清理残留模式状态，再继续固定已经发光的 NBT。
4. 固定使用上一渲染帧的 `hoveredPieceId`，避免释放/抓取鼠标期间重算丢失。
5. named start 只保留为日志诊断，不再创建红色连接；真实 Piece 连接保持相邻 + `canAttach`。

### 必须实测

- 单按钮每次点击只切换一次，并立即恢复准心。
- 模拟自然生成前后都能固定根 NBT，并显示直接母/子 NBT。
- 默认模式选择起始 NBT 或根 NBT 时不再显示伪造的源 → 根红框。
- 选择根 NBT 时仍显示它与真实子 Piece 的红色连接。

## 1.0.5 — 已实机发现问题

状态：**可运行；本轮反馈的问题已转入 1.0.6。**

### 输入证据

- 新日志表明原版普通 Piece 母子连接均为相邻坐标。
- 旧版源 NBT → depth=0 红框出现远距离配对，是距离评分把另一个同名/可连接候选误判为根入口；日志中可见较高的 `root_match_score`。
- 手动 Jigsaw Generate 只把抽中的根模板交给碰撞检测，命令放置的源 NBT 包围盒不在原版可用空间中，所以根/子模板可能侵入源结构。

### 本轮实现

1. 增加生成方式状态，默认游戏默认。
2. 增加不暂停游戏的 HUD 模式按钮；按住 Alt 释放鼠标后点击。
3. 默认模式继续调用原版 Generate，并在 `getRandomNamedJigsaw` 返回时捕获真实根入口。
4. 删除源 → 根远距离评分匹配，只允许捕获结果或同 X/Z 的严格兼容回退。
5. 模拟自然把 `/place template` 登记的 NBT 作为根 Piece，起始包围盒从可用 VoxelShape 扣除，再调用原版私有 `addPieces`。
6. 模拟自然只放置新增子 Piece，不重复覆盖源 NBT。
7. 红色 Jigsaw 显示条件改为“当前固定 NBT 是连接一端”；未固定或固定无关 Piece 时不显示。
8. 日志事件增加 `generation_mode`。

### 必须实测

- 游戏默认：生成结果与 1.0.4/原版相同；根红框只显示实际选中接口。
- 模拟自然：源 NBT 进入树，子 Piece 不侵入源包围盒。
- 源 NBT、自然根、直接子、terminator 的固定/取消固定及名称颜色。
- 未固定任何 NBT 时没有红色源 Jigsaw 常驻。
- 模板旋转/镜像与 keep jigsaws 开/关。

## 1.0.4 — 用户确认可编译运行，行为问题重开

- 起始 NBT 可在生成前选择。
- 生成后可观察起始 NBT 与根 Piece。
- 已知问题：源 → 根接口由启发式猜测，可能误配远处 Jigsaw；源包围盒未参与碰撞；根连接红框会在无关固定状态常驻。

## 1.0.3

- GUI 改为 Alt+J 世界内调试，增加固定、母子模板和连接坐标渲染。

## 1.0.2 及更早

- 建立 Jigsaw 日志、实际模板/深度/Piece 连接与生成树追踪。
