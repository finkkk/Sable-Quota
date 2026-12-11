# Sable Quota

Sable Quota 是面向 Minecraft 1.21.1、NeoForge 与 Sable 的服务端物理结构配额模组。它按玩家 UUID 记录 Sable Sub-Level 的归属和数量，限制玩家持续创建物理结构造成的性能与存储压力，并提供查询、定位和管理工具。

## 核心功能

- 为普通玩家和 OP 分别设置默认结构上限，`-1` 表示无限。
- 支持按玩家 UUID 设置个人上限，玩家离线或服务器重启后仍然保留。
- 记录结构 UUID、所有者和最后已知位置，普通卸载不会释放或误减额度。
- 覆盖 Simulated 物理装配器、旋转轴承、受支持的 Sable 装配命令，以及可选附属模组 **Let It Walk**、**Sable Photomancy（Sable 蓝图）**、**Simulated Coasters**、**Create Aeronautics Toolgun（工具枪）** 的全部物理化入口。
- 创建达到上限时直接取消操作，并通过 Action Bar 提示当前数量和上限。
- 在玩家破坏方块前预测结构断裂结果，避免一次断裂批量生成碎片而绕过额度。
- Sable 自动拆分出的新结构继承原结构所有者，并分别占用额度。
- 提供结构列表、坐标查询和按 UUID 强制删除功能；删除目标当前未加载时同样可处理。
- 新增**全局防物理化方块黑名单**（四层防护 + 双入口配置）：支持统一数据包标签 `#sable_quota:physics_forbidden`（自动桥接 Simulated、Let It Walk、Create、Sable Photomancy 四大生态标签）与 TOML 自定义配置，内置 Unbound 高危方块可选预设，并覆盖 Sable 底层搬运兜底与 Sub-Level 船体甲板内防放置/防激活。
- 新增**维度物理化黑名单 / 白名单**：支持总开关、黑名单（禁止列表维度物理化）或白名单（仅允许列表维度物理化）模式、OP 豁免开关及全套 `/sablequota dimension` 热更新管理指令，覆盖全部物理化模组、在禁止物理化的维度内同步禁用蜂蜜胶（`simulated:honey_glue`），且不影响将已有结构拆回世界。
- 新增**物理结构终端**（`sable_quota:quota_terminal`）与**物理结构扩容许可**（`sable_quota:quota_permit`），统一收纳于独立创造模式分类**Sable 物理配额**：终端右键打开可视化界面查看物理体与坐标（OP 可查看全服并二次确认远程删除）；扩容许可右键使用永久为玩家 +1 物理结构额度（受服务端最大扩容上限约束，默认由 2 个最高可扩至 5 个）。
- 提供第三方模组 API，用于安全地代表玩家创建单个 Sable 结构。
- 兼容修复 Create 连续 OBB 碰撞在退化情况下分离轴为 `null` 导致的崩溃。

## 安装与兼容性

- Minecraft：`1.21.1`
- NeoForge：`21.1.233+`（已针对 `21.1.268` 编译校验；搭配 Create Aeronautics `1.3.3` 时需 `21.1.247+`）
- Sable：`2.0.6+`（必需，已适配 `2.0.6` 的 `SubLevelLoadingTicket` record API）
- Create Aeronautics / Simulated：已针对 `1.3.3`（内置 `simulated 1.3.3`）校验物理装配器与旋转轴承兼容，未安装时相关兼容代码会自动跳过。
- 可选附属模组零依赖兼容（全部采用 `@Pseudo` + `require = 0`，未安装其中任意一个或全部时均可正常运行）：
  - **Let It Walk**（`1.0.0`）：步行机装配演出前及实际装配时按 `1 + 全部腿段` 精确校验并批量归属配额。
  - **Sable Photomancy / Sable 蓝图**（`1.0.1`）：覆盖 `/sableblueprint load`、创造蓝图工具与相机投放、生存投影仪（手动/红石）以及生存蓝图炮增量建造。
  - **Simulated Coasters**（`0.1.6`）：覆盖气球附着、铆钉放置、铆钉拆解拆分以及过山车车厢生成，被拦截时不消耗物品。
  - **Create Aeronautics Toolgun / 工具枪**（`0.3.9`）：覆盖工具枪蓝图加载、便携结构容器放出以及便携打印机投放，按多子结构总数预校验且失败不消耗容器。
  - **Unbound**（可选联动）：运行时自动检测是否安装 `unbound`，若已安装则自动将轨道核心、空间站关键组件、星门、造船厂、火箭/发射台、货船终端、光桥/电梯/缆车/拴系锚、多方块设施部件及 Boss 祭坛等 86 个高危方块加入防物理化黑名单（可通过 `enableUnboundAutoBlacklist` 一键开关；未安装时完全零开销跳过）。
- Create：包含针对 `6.0.10` 的退化碰撞防崩兼容，未安装时相关兼容代码会自动跳过。

Sable Quota **服务端与客户端均需安装**：

- 本模组注册了自定义物品（物理结构终端）、独立创造模式标签页及前后端同步数据包，联机时服务端与客户端需要安装相同版本。
- 配额判断、所有权数据、远程删除权限复核与管理指令均由服务端权威处理。
- Create 碰撞修复在服务端和客户端本地进程中同步生效。

## 配置

首次启动后生成：

```text
config/sable_quota-common.toml
```

默认配置：

```toml
[quota]
# 普通玩家默认结构上限；-1 为无限，0 为禁止创建。
maxStructuresPerPlayer = 2

# 玩家通过扩容许可物品（sable_quota:quota_permit）最多可提升到的物理结构上限；-1 为不限制，0 为禁用。
maxExpandableStructuresPerPlayer = 5

# OP 默认结构上限；-1 为无限。
maxStructuresPerOperator = -1

[messages]
# 留空时按照玩家上报的客户端语言使用内置文本。
# 支持 {owned} 和 {limit} 占位符。
creationBlocked = ""

[physicsBlacklist]
# 全局防物理化方块黑名单总开关。
enablePhysicsBlockBlacklist = true

# 可选联动（Unbound）：检测到安装 Unbound 时，自动将其高危多方块/锚点/传送方块加入黑名单。
enableUnboundAutoBlacklist = true

# 自定义禁物理化黑名单，支持具体方块 ID（如 "unbound:orbital_heart"）或 #标签（如 "#c:relocation_not_supported"）。
physicsForbiddenBlocks = []

# 是否禁止在已物理化的 Sable Sub-Level 内手动放置黑名单方块。
blockPlacementInSubLevel = true

# 是否禁止在已物理化的 Sable Sub-Level 内右键交互/激活黑名单方块（不拦截左键挖掘）。
blockInteractionInSubLevel = true

# 强烈建议开启：允许将黑名单方块从 Sub-Level 反向拆解回主世界。
subLevelAllowDisassembly = true

# 是否允许 OP 豁免在 Sub-Level 内放置/交互黑名单方块。
allowOpBypassPlacement = false

[dimensionRestriction]
# 维度物理化限制总开关。
enableDimensionRestriction = false

# 限制模式：BLACKLIST（列表内维度禁止物理化）或 WHITELIST（仅列表内维度允许物理化）。
dimensionRestrictionMode = "BLACKLIST"

# 受限维度 ID 列表，例如 ["minecraft:the_end", "unbound:orbital_space"]。
restrictedDimensions = []

# 是否允许 OP 绕过维度物理化黑/白名单限制。
allowOpBypassDimension = false
```

有效额度按以下优先级计算：

```text
个人上限 > OP 默认上限 > 普通玩家默认上限
```

OP 状态不会缓存，玩家获得或失去 OP 权限后，下一次查询或创建会立即使用新的身份默认值。降低上限不会删除已有结构；已有数量超过新上限时，只会阻止继续创建和超额拆分。

## 指令

普通玩家可以查询自己的额度和结构。查询他人、修改额度、强制删除结构和重新加载配置需要权限等级 `2`，默认仅 OP 可用。

| 指令 | 权限 | 作用 |
| --- | ---: | --- |
| `/sablequota get` | 玩家 | 查看自己的结构数量、有效上限和上限来源 |
| `/sablequota get <player>` | 2 | 查询指定玩家，支持服务器档案中的离线玩家 |
| `/sablequota list` | 玩家 | 查看自己的结构列表第一页 |
| `/sablequota list page <page>` | 玩家 | 查看自己的指定页，每页最多 10 个结构 |
| `/sablequota list <player> [page]` | 2 | 查看指定玩家的结构及位置 |
| `/sablequota set <player> <amount>` | 2 | 设置个人上限，`-1` 表示无限 |
| `/sablequota add <player> <amount>` | 2 | 在当前有效上限上增加额度，并保存为个人上限 |
| `/sablequota remove <player> <amount>` | 2 | 减少当前有效上限，最低为 `0` |
| `/sablequota reset <player>` | 2 | 删除个人上限，恢复使用普通玩家或 OP 默认值 |
| `/sablequota delete <structure-uuid>` | 2 | 跨维度彻底删除指定 UUID 的结构（支持已追踪 UUID 自动补全），即使结构当前未加载 |
| `/sablequota untrack <structure-uuid>` | 2 | 仅清理配额表中的孤立/坏档记录以释放名额（结构仍在内存中加载时自动拒绝） |
| `/sablequota untrack <structure-uuid> force` | 2 | 解除配额追踪并释放名额，保留世界中的结构 |
| `/sablequota transfer <structure-uuid> <player>` | 2 | 将已追踪结构转给有剩余名额的玩家，可操作已加载或未加载的结构 |
| `/sablequota blacklist list` | 2 | 查看防物理化黑名单启用状态、主标签方块数及 TOML 自定义条目 |
| `/sablequota blacklist check [block_id]` | 2 | 排查手持/准星指向或指定 ID 的方块是否受防物理化保护及命中来源 |
| `/sablequota blacklist add <id_or_#tag>` | 2 | 运行时向配置文件新增防物理化方块或标签，立即生效并保存 |
| `/sablequota blacklist remove <id_or_#tag>` | 2 | 运行时从配置文件移除防物理化条目，立即生效并保存 |
| `/sablequota dimension status` | 2 | 查看维度物理化限制启用状态、黑/白名单模式、OP 豁免与已配置维度 |
| `/sablequota dimension enable \| disable` | 2 | 运行时一键开启或关闭维度物理化限制并保存配置 |
| `/sablequota dimension mode blacklist \| whitelist` | 2 | 切换维度黑名单模式（禁列表内）或白名单模式（仅允许列表内） |
| `/sablequota dimension add \| remove <dimension_id>` | 2 | 动态增删维度 ID（支持已加载维度自动补全），立即生效并保存 |
| `/sablequota dimension clear` | 2 | 清空已配置维度列表并保存配置 |
| `/sablequota dimension check [dimension_id]` | 2 | 检查当前所在维度或指定维度是否允许创建物理结构 |
| `/sablequota reload` | 2 | 校验并重新读取配置（含配额、方块黑名单与维度策略）；失败时继续使用旧配置 |

`add` 和 `remove` 的数量必须至少为 `1`。目标当前为无限额度时，需要先通过 `set` 设置有限上限。

OP 代建后可用 `transfer` 将结构记到实际使用者名下。转移后，拆分出的结构会按原有规则继承新所有者。对公共设施执行 `untrack … force` 后，结构会从配额列表和终端中移除，后续拆分也不会继承原所有者。

`delete` 会通过 Sable 的结构生命周期清理实体、Plot 占用、强制加载票据、磁盘数据和配额记录。该操作不可撤销，执行前必须确认结构 UUID。

## 结构归属与位置

Sable 的底层分配接口不包含玩家参数，因此 Sable Quota 会在受支持的创建入口中建立一次性的玩家上下文，并让下一次 Sub-Level 分配消费该上下文。

- 已加载结构显示当前物理姿态的位置。
- 未加载结构显示持久化的最后已知位置。
- 普通列表查询不会强制加载区块或 Sub-Level。
- 安装本模组之前已经存在的结构没有可靠的创建者信息，不会被自动归属给任意玩家。
- 未接入 Sable Quota API 的第三方或系统创建会保持无归属，不计入玩家额度，也不会被强制删除。

## 断裂保护

玩家破坏已归属结构中的方块时，模组会按照 Sable 的 18 邻接规则，使用多源同步前沿 BFS + 并查集算法预测方块移除后的连通分量，并直接读取 Plot 区块避免触发未加载区块生成。只有局部邻居可能形成多个分量且剩余额度不足时才进行图搜索；大结构剥离小碎片时会在小碎片耗尽后立即拦截，普通方块破坏不会扫描整个结构。

对于不是由玩家破坏直接触发的自动拆分，Sable 分配新碎片前还会执行一次额度兜底检查。成功拆分的结构会继承来源结构所有者。

## 第三方模组 API

第三方模组代表玩家创建单个 Sub-Level 时，可以使用：

```java
Optional<ServerSubLevel> result = SableQuotaApi.createStructure(player, () ->
        (ServerSubLevel) container.allocateNewSubLevel(pose));
```

一次调用最多创建一个 Sub-Level。额度不足时返回 `Optional.empty()` 并提示玩家；回调返回 `null` 或抛出异常时，临时所有权上下文仍会被清理。

## 数据与性能

配额数据保存在主世界 SavedData：

```text
<world>/data/sable_quota_structures.dat
```

保存内容包括：

- 结构 UUID 到玩家 UUID 的所有权关系。
- 玩家个人上限覆盖值。
- 结构最后已知的维度和坐标。

运行时维护玩家到结构集合的反向索引，因此玩家结构计数为 `O(1)`。列表只处理当前页最多 10 个结构，不会每 Tick 轮询所有结构。强制删除未加载结构时会优先使用最后已知维度和 Sable 已有存储指针，无法直接定位时才扫描其他维度的结构存储。

## 构建

使用 Java 21 执行：

```text
gradlew build
```

构建产物位于 `build/libs/`。
