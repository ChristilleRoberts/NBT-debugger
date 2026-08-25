# dev/current — NBT-debugger 1.0.12

状态：**UNVERIFIED / 待用户实机验证**

## 本轮唯一目标

模拟自然已生成 Piece 的包围盒必须随世界存档持久化；退出并重进世界后，再从旧 Piece 的 Jigsaw 生成房屋时，全部旧盒仍参与碰撞排除。

## 根因证据

- `latest-jigsaw(6).log` 的首次会话以 `SIMULATE_NATURAL` 接受 fountain → street → terminator，并保存完成 Piece。
- `latest-jigsaw(7).log` 的重进会话从旧 street Jigsaw 生成时记录：`generation_type_requested = SIMULATE_NATURAL`，但 `generation_type_effective = GAME_DEFAULT`。
- 降级原因明确为旧 Jigsaw 不在本次会话的 `/place template` 或三树登记中。
- 1.0.11 的永久盒仍在 SavedData，但 `GAME_DEFAULT` 入口不调用 `NaturalJigsawGenerator.createNaturalFreeSpace`，因此完全绕过永久盒。

## 修改符号

| 符号 | 状态 | 内容 |
|---|---|---|
| `PersistentCollisionData.smallestContaining` | NEW | 按世界坐标返回体积最小的永久 Piece 包围盒 |
| `JigsawLogManager.findNaturalSource` | MODIFIED | 本次会话来源失败后，尝试用永久盒重建本次模拟自然根 |
| `JigsawLogManager.NaturalSource` | MODIFIED | 标记来源是否由永久盒恢复 |
| `JigsawBlockEntityMixin` | MODIFIED | 永久盒恢复成功时保持 `SIMULATE_NATURAL`，写入专用 MODE 理由 |
| `NaturalJigsawGenerator.isVanillaVillageSource` | MODIFIED | 无模板 ID 时从实际 Jigsaw pool 恢复村庄 expansion hack |

## 数据与生命周期

- `PersistentCollisionData` 的 Codec 和 SavedData ID 保持不变；1.0.11 已保存的六坐标盒可直接读取。
- `loadLevel/stopServer` 仍清空日志会话、放置登记和三树调试区域。
- 永久盒不会自动发布成 HUD 树，也不会写入新日志。
- 只有玩家在模拟自然模式下操作永久盒内仍存在的 Jigsaw，才为这次新事件重建根 Piece。

## 不回归项

- 游戏默认模式调用链不变。
- 最多三个不同源 NBT 区域不变。
- 实时 BEGIN/MODE/ACCEPTED CHILD/END 日志不变。
- 悬停、左键固定、直接母子和红色连接逻辑不变。
- 原版 Piece-local 碰撞、terrain matching 与 expansion hack 保留。

## 实机验收

1. 以模拟自然生成包含 street 的树并退出世界。
2. 重进同一世界，保持模拟自然，操作旧 street 内仍存在的 Jigsaw。
3. MODE 必须为 `SIMULATE_NATURAL`，理由为 `persisted_piece_source_rehydrated_after_world_reentry`。
4. 新房屋不得与退出前保存的 source/street/terminator Piece 包围盒重叠。
5. 重进后的新日志只包含本次 Generate；旧 HUD 树仍不自动出现。
