# Sable Quota

Sable Quota 为 Minecraft 1.21.1 的 Sable 物理结构（Sub-Level）提供按玩家计数的配额、归属管理和装配限制。<br>
Sable Quota adds per-player quotas, ownership management, and assembly restrictions for Sable physics structures (sub-levels) on Minecraft 1.21.1.

## 安装 / Installation

- 从 [GitHub Releases](https://github.com/finkkk/Sable-Quota/releases) 下载模组 JAR，放入 `mods` 目录。<br>
  Download the mod JAR from [GitHub Releases](https://github.com/finkkk/Sable-Quota/releases) and place it in the `mods` folder.
- **联机时，服务端和所有客户端都需要安装同一版本的 Sable Quota。**<br>
  **For multiplayer, install the same version of Sable Quota on the server and every client.**
- 1.3.0 需要 **Minecraft 1.21.1、NeoForge 21.1.233+ 和 Sable 2.0.6 至 3.0.0 以下**，构建使用 NeoForge 21.1.268。<br>
  Version 1.3.0 requires **Minecraft 1.21.1, NeoForge 21.1.233+, and Sable 2.0.6 up to but excluding 3.0.0**. It is built against NeoForge 21.1.268.
- 搭配 Create Aeronautics 1.3.3 时，使用 NeoForge 21.1.247 或更新的 21.1.x 版本。<br>
  With Create Aeronautics 1.3.3, use NeoForge 21.1.247 or a later 21.1.x build.

## 物理结构终端 / Structure Terminal

![物理结构终端的管理员视图 / Operator view of the Structure Terminal](docs/images/structure-terminal.png)

右键使用物理结构终端（`sable_quota:quota_terminal`），即可查看个人配额、结构的加载状态和位置，并按玩家名、维度、坐标或 UUID 搜索。<br>
Right-click the Structure Terminal (`sable_quota:quota_terminal`) to view your quota, see each structure's load status and location, and search by player name, dimension, coordinates, or UUID.

管理员可以切换到全服已追踪结构列表、复制坐标，并在确认后远程删除结构。<br>
Operators can switch to a server-wide list of tracked structures, copy coordinates, and confirm remote deletion.

右键使用物理结构扩容许可（`sable_quota:quota_permit`）可永久提高个人上限，每张增加 1 个名额，默认最多扩至 5 个。<br>
Right-click a Structure Quota Permit (`sable_quota:quota_permit`) to permanently increase your personal limit by one slot, up to 5 by default.

两件物品都位于「Sable 物理配额」创造模式标签页。<br>
Both items are available in the **Sable Quota** creative tab.

## 配额与归属 / Quotas and Ownership

- 普通玩家默认可拥有 2 个结构，OP 默认无限。个人上限覆盖角色默认值，角色权限变化会在下一次配额检查时生效。<br>
  Regular players have 2 slots by default, and operators have unlimited slots. Personal overrides take precedence, and role changes take effect on the next quota check.
- 结构归属按玩家 UUID 保存。卸载结构仍占用名额，列表会显示最后已知位置。<br>
  Ownership is saved by player UUID. Unloaded structures still count toward the owner's quota, and their last known location appears in the list.
- 在受支持的装配入口，额度不足时会取消创建并在 Action Bar 显示用量。玩家拆除连接方块前，模组也会检查产生的碎片是否超额。<br>
  At supported assembly entry points, Sable Quota blocks creation when there are too few slots and shows quota usage in the action bar. It also checks whether breaking a connecting block would create more fragments than the quota allows.
- OP 代建后，可用 `/sablequota transfer <structure-uuid> <player>` 转移归属。原所有者释放一个名额，接收者占用一个名额，后续拆分会继承新归属。<br>
  After building on someone's behalf, an operator can run `/sablequota transfer <structure-uuid> <player>`. The previous owner frees a slot, the recipient uses one, and future splits inherit the new owner.
- 公共设施可以用 `/sablequota untrack <structure-uuid> force` 释放名额。结构会保留在世界中，并从配额列表和终端中移除。<br>
  For public infrastructure, use `/sablequota untrack <structure-uuid> force` to free a quota slot. The structure stays in the world and is removed from quota lists and the terminal.

## 指令 / Commands

查询自己的用量和结构只需普通玩家权限。查询他人或执行管理操作需要 Minecraft 权限等级 2。<br>
Any player can check their own quota and structures. Looking up another player or performing administrative actions requires Minecraft permission level 2.

### 查询与管理 / Lookup and Administration

| 指令 / Command | 权限 / Access | 说明 / Description |
| --- | --- | --- |
| `/sablequota get` | 玩家 / Player | 查看自己的已用名额和有效上限。<br>View your usage and effective limit. |
| `/sablequota get <player>` | OP 2 | 查询指定玩家，也支持服务器档案中的离线玩家。<br>Look up a player, including offline players known to the server. |
| `/sablequota list [page <page>]` | 玩家 / Player | 分页查看自己的结构，点击条目可复制 UUID。<br>List your structures by page and click an entry to copy its UUID. |
| `/sablequota list <player> [page <page>]` | OP 2 | 查看指定玩家的结构和位置。<br>List another player's structures and their locations. |
| `/sablequota set <player> <amount>` | OP 2 | 设置个人上限。`-1` 为无限，`0` 为禁止创建。<br>Set a personal limit. Use `-1` for unlimited or `0` to block creation. |
| `/sablequota add <player> <amount>` | OP 2 | 增加个人上限。<br>Increase the player's limit. |
| `/sablequota remove <player> <amount>` | OP 2 | 降低个人上限，最低为 0。<br>Decrease the player's limit down to a minimum of 0. |
| `/sablequota reset <player>` | OP 2 | 清除个人上限，恢复对应角色的默认值。<br>Clear the personal limit and restore the player's role default. |
| `/sablequota transfer <structure-uuid> <player>` | OP 2 | 将已追踪结构转给有剩余名额的玩家，支持已加载和未加载结构。<br>Transfer a tracked structure to a player with a free slot, whether the structure is loaded or unloaded. |
| `/sablequota untrack <structure-uuid>` | OP 2 | 清理疑似孤立的配额记录，已加载结构会被拒绝。<br>Clear a suspected orphaned quota record. Loaded structures are rejected. |
| `/sablequota untrack <structure-uuid> force` | OP 2 | 解除配额追踪并保留结构，包括当前已加载的结构。<br>Release quota tracking while keeping the structure, including when it is loaded. |
| `/sablequota delete <structure-uuid>` | OP 2 | 跨维度永久删除结构及关联数据，支持未加载结构。<br>Permanently delete the structure and its associated data across dimensions, including unloaded structures. |
| `/sablequota reload` | OP 2 | 校验并重读配置，失败时继续使用当前配置。<br>Validate and reload the config, keeping the current configuration if validation fails. |

`add` 和 `remove` 的数量至少为 1。要调整无限上限，先用 `set` 设置有限值。<br>
`add` and `remove` both require an amount of at least 1. Use `set` to assign a finite limit before adjusting an unlimited one.

### 装配限制 / Assembly Restrictions

以下指令同样需要权限等级 2。<br>
These commands also require permission level 2.

| 指令 / Command | 说明 / Description |
| --- | --- |
| `/sablequota blacklist list` | 查看方块黑名单状态、标签方块数和自定义条目。<br>View the blacklist status, tagged block count, and custom entries. |
| `/sablequota blacklist check [block_id]` | 检查手持、准星指向或指定的方块，并显示命中来源。<br>Check the held, targeted, or specified block and see which rules match. |
| `/sablequota blacklist add <id_or_#tag>`<br>`/sablequota blacklist remove <id_or_#tag>` | 增删方块 ID 或标签，立即生效并保存。<br>Add or remove a block ID or tag. Changes apply immediately and are saved. |
| `/sablequota dimension status`<br>`/sablequota dimension list` | 查看维度限制状态及已配置维度。<br>View the dimension policy and configured dimensions. |
| `/sablequota dimension enable`<br>`/sablequota dimension disable` | 启用或停用维度限制。<br>Enable or disable dimension restrictions. |
| `/sablequota dimension mode <blacklist/whitelist>` | 选择拒绝列表内维度，或仅允许列表内维度。<br>Choose whether listed dimensions are denied or are the only ones allowed. |
| `/sablequota dimension add <dimension_id>`<br>`/sablequota dimension remove <dimension_id>` | 增删维度 ID。<br>Add or remove a dimension ID. |
| `/sablequota dimension clear` | 清空维度列表。<br>Clear the dimension list. |
| `/sablequota dimension check [dimension_id]` | 检查当前或指定维度的装配策略。<br>Check the assembly policy for your current dimension or a specified dimension. |

## 配置 / Configuration

首次启动后生成 `config/sable_quota-common.toml`。联机时配额、归属和装配限制由服务端处理。<br>
The first launch creates `config/sable_quota-common.toml`. In multiplayer, the server enforces quotas, ownership, and assembly restrictions.

| 设置 / Setting | 默认值 / Default | 说明 / Description |
| --- | --- | --- |
| `quota.maxStructuresPerPlayer` | `2` | 普通玩家默认上限。<br>Default limit for regular players. |
| `quota.maxStructuresPerOperator` | `-1` | OP 默认上限。`-1` 表示无限。<br>Default limit for operators. `-1` means unlimited. |
| `quota.maxExpandableStructuresPerPlayer` | `5` | 许可可扩到的上限。`0` 禁用许可，`-1` 取消许可扩容上限。<br>Maximum limit obtainable with permits. `0` disables permits and `-1` removes the permit cap. |
| `messages.creationBlocked` | `""` | 自定义配额拦截提示，支持 `{owned}` 和 `{limit}`。留空使用内置翻译。<br>Customize the quota rejection message with `{owned}` and `{limit}`. Leave it empty to use the built-in translations. |
| `physicsBlacklist.enablePhysicsBlockBlacklist` | `true` | 启用防物理化方块黑名单。<br>Enable the block blacklist for physics assembly. |
| `physicsBlacklist.enableUnboundAutoBlacklist` | `true` | 安装 Unbound 时启用内置方块预设。<br>Enable the bundled block preset when Unbound is installed. |
| `physicsBlacklist.physicsForbiddenBlocks` | `[]` | 自定义方块 ID 和 `#标签`。<br>Custom block IDs and `#tags`. |
| `physicsBlacklist.blockPlacementInSubLevel` | `true` | 阻止在物理结构内放置黑名单方块。<br>Block placement of blacklisted blocks inside a physics structure. |
| `physicsBlacklist.blockInteractionInSubLevel` | `true` | 阻止在物理结构内右键使用黑名单方块。<br>Block right-click interactions with blacklisted blocks inside a physics structure. |
| `physicsBlacklist.subLevelAllowDisassembly` | `true` | 允许把包含黑名单方块的已有结构拆回世界。<br>Allow existing structures containing blacklisted blocks to be disassembled back into the world. |
| `physicsBlacklist.allowOpBypassPlacement` | `false` | 允许 OP 绕过结构内的放置和交互限制。<br>Allow operators to bypass placement and interaction restrictions inside structures. |
| `dimensionRestriction.enableDimensionRestriction` | `false` | 启用维度装配限制。<br>Enable assembly restrictions by dimension. |
| `dimensionRestriction.dimensionRestrictionMode` | `"BLACKLIST"` | 用 `BLACKLIST` 禁止列表内维度，或用 `WHITELIST` 仅允许列表内维度。<br>Use `BLACKLIST` to deny listed dimensions or `WHITELIST` to allow only listed dimensions. |
| `dimensionRestriction.restrictedDimensions` | `[]` | 维度 ID 列表，例如 `["minecraft:the_end"]`。<br>Dimension IDs, for example `["minecraft:the_end"]`. |
| `dimensionRestriction.allowOpBypassDimension` | `false` | 允许 OP 绕过维度限制。<br>Allow operators to bypass dimension restrictions. |

整合包可以通过数据包标签 `#sable_quota:physics_forbidden` 添加受保护的方块。该标签与 Simulated、Let It Walk、Create 和 Sable Photomancy 的相关限制标签联动。<br>
Modpacks can add protected blocks through the `#sable_quota:physics_forbidden` datapack tag. The tag is linked to relevant restriction tags in Simulated, Let It Walk, Create, and Sable Photomancy.

禁止装配的维度也会限制 Simulated 蜂蜜胶的使用。已有结构仍可拆回世界。<br>
Dimensions that block assembly also restrict the use of Simulated honey glue. Existing structures can still be disassembled back into the world.

## 模组兼容 / Mod Compatibility

以下兼容项为可选，安装对应模组后生效。<br>
These integrations are optional and activate when the corresponding mod is installed.

| 模组 / Mod | 覆盖范围 / Coverage |
| --- | --- |
| **Create Aeronautics / Simulated** `1.3.3` | 物理装配器与旋转轴承纳入配额检查。<br>Quota checks for physics assemblers and swivel bearings. |
| **Let It Walk** `1.0.0` | 装配前按 1 个主体加全部腿段检查名额，并成批登记归属。<br>Checks quota for the body and all leg segments before assembly and assigns ownership together. |
| **Sable Photomancy** `1.0.1` | 支持蓝图加载命令、创造蓝图工具与相机、生存投影仪和蓝图炮。<br>Supports the blueprint load command, creative blueprint tools and cameras, survival projectors, and blueprint cannons. |
| **Simulated Coasters** `0.1.6` | 覆盖气球附着、铆钉放置与拆分，以及过山车车厢生成。<br>Covers balloon attachment, rivet placement and splitting, and roller coaster cart spawning. |
| **Create Aeronautics Toolgun** `0.3.9` | 检查工具枪蓝图、便携容器和便携打印机生成的结构，包括多子层级蓝图。<br>Checks structures placed by toolgun blueprints, portable containers, and portable printers, including blueprints with multiple sub-levels. |
| **Create** `6.0.10` | 修复连续 OBB 碰撞检测在分离轴为空时的崩溃。<br>Fixes a continuous OBB collision crash when the separating axis is null. |
| **Unbound** | 提供可配置的防物理化方块预设，涵盖多方块设施、锚点和传送方块。<br>Provides a configurable assembly blacklist preset for multiblock components, anchors, and teleportation blocks. |

## 数据与开发 / Data and Development

结构归属、个人配额上限和最后已知位置写入主世界的 `<world>/data/sable_quota_structures.dat`。普通列表查询无需强制加载区块或结构。<br>
Ownership, personal limits, and last known locations are stored in the overworld's `<world>/data/sable_quota_structures.dat`. Listing structures does not force chunks or structures to load.

安装 Sable Quota 之前已有的结构会保持无归属。第三方模组可以通过 `SableQuotaApi` 代表玩家检查配额，并在一次回调中创建一个 Sub-Level。<br>
Structures that predate Sable Quota remain unowned. Add-ons can use `SableQuotaApi` to check quota and create one sub-level per callback on a player's behalf.

```java
Optional<ServerSubLevel> result = SableQuotaApi.createStructure(player, () ->
        (ServerSubLevel) container.allocateNewSubLevel(pose));
```

使用 JDK 21 运行 `./gradlew build`（Windows 使用 `gradlew.bat build`），构建产物位于 `build/libs/`。<br>
Build with JDK 21 using `./gradlew build` (`gradlew.bat build` on Windows). The resulting JAR is in `build/libs/`.
