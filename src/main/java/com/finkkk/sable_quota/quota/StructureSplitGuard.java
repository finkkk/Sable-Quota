package com.finkkk.sable_quota.quota;

import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.plot.LevelPlot;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * 在方块真正被破坏前，按照 Sable 的 18 邻接连通规则预测剩余连通分量数量。
 *
 * <p>算法优化：采用<b>多源同步前沿 BFS + 并查集（Union-Find）</b>替代单源穷举搜索：</p>
 * <ul>
 *     <li><b>未断裂场景</b>：多个相邻种子相向扩展并在中点汇合，连通分量数一旦降至允许上限即立刻返回 {@code false}。</li>
 *     <li><b>大船拆小块场景</b>：轮询推进各分支前沿，小碎片队列耗尽并确认为孤立分量后即立刻返回 {@code true}，
 *         无需扫描剩余成千上万个主体方块，显著降低主线程卡顿风险。</li>
 *     <li><b>安全区块访问</b>：直接通过 {@link LevelPlot#getChunk(ChunkPos)} 读取 Plot 内部已存在区块并缓存最近区块，
 *         彻底避免 {@code ServerLevel#getBlockState} 在 Plot 空白区域触发同步区块加载。</li>
 * </ul>
 */
public final class StructureSplitGuard {

    /**
     * Sable 连接共享面（6 向）或共享边（12 向）的方块，仅接触顶点的 8 个对角方块不视为连通。
     * 与 Sable {@code SubLevelHeatMapManager.DIRECTION_OFFSETS} 保持完全一致。
     */
    private static final int[][] NEIGHBOR_OFFSETS = {
            {1, 0, 0}, {-1, 0, 0},
            {0, 1, 0}, {0, -1, 0},
            {0, 0, 1}, {0, 0, -1},
            {1, 1, 0}, {-1, -1, 0},
            {1, -1, 0}, {-1, 1, 0},
            {1, 0, 1}, {-1, 0, -1},
            {1, 0, -1}, {-1, 0, 1},
            {0, 1, 1}, {0, -1, -1},
            {0, -1, 1}, {0, 1, -1}
    };

    private StructureSplitGuard() {
    }

    /**
     * 判断移除 {@code removedPos} 后，新拆分出的物理结构数量是否会超过剩余可用名额。
     *
     * <p>原结构本身会保留 1 个连通分量，因此允许的最大总连通分量数为 {@code availableSlots + 1}。</p>
     *
     * @param level          结构所在服务端维度
     * @param structure      被破坏方块所属的 Sable 结构
     * @param removedPos     即将被移除的方块坐标（Plot 空间坐标）
     * @param availableSlots 所有者当前剩余可用名额；负数表示无限额度
     * @return 若移除后会超出可用名额则返回 {@code true}
     */
    public static boolean wouldExceedAvailableSlots(ServerLevel level, ServerSubLevel structure,
                                                    BlockPos removedPos, int availableSlots) {
        if (availableSlots < 0) {
            return false;
        }

        LevelPlot plot = structure.getPlot();
        long removed = removedPos.asLong();
        BlockPos.MutableBlockPos probePos = new BlockPos.MutableBlockPos();
        PlotChunkCache chunkCache = new PlotChunkCache(plot);

        // 收集被移除方块周围 18 邻域内的非空气结构方块作为初始分支种子。
        long[] seeds = new long[NEIGHBOR_OFFSETS.length];
        int seedCount = 0;
        int rx = removedPos.getX();
        int ry = removedPos.getY();
        int rz = removedPos.getZ();
        for (int[] offset : NEIGHBOR_OFFSETS) {
            int nx = rx + offset[0];
            int ny = ry + offset[1];
            int nz = rz + offset[2];
            if (isStructureBlock(level, plot, nx, ny, nz, probePos, chunkCache)) {
                seeds[seedCount++] = BlockPos.asLong(nx, ny, nz);
            }
        }

        // 0 个或 1 个邻居绝不可能产生分裂；剩余名额已能容纳所有种子各自独立时也直接放行。
        if (seedCount <= 1 || availableSlots >= seedCount - 1) {
            return false;
        }

        int maxAllowedComponents = availableSlots + 1;
        int[] parent = new int[seedCount];
        int[] rootOpenQueues = new int[seedCount];
        LongArrayFIFOQueue[] queues = new LongArrayFIFOQueue[seedCount];
        Long2IntOpenHashMap visited = new Long2IntOpenHashMap(seedCount * 16);
        visited.defaultReturnValue(-1);

        for (int i = 0; i < seedCount; i++) {
            parent[i] = i;
            rootOpenQueues[i] = 1;
            queues[i] = new LongArrayFIFOQueue();
            queues[i].enqueue(seeds[i]);
            visited.put(seeds[i], i);
        }

        int totalComponents = seedCount;
        int isolatedComponents = 0;
        BlockPos.MutableBlockPos currentPos = new BlockPos.MutableBlockPos();

        // 轮询推进各非空分支前沿，保证小碎片先耗尽、连通分支在中点相遇。
        while (totalComponents > maxAllowedComponents) {
            for (int i = 0; i < seedCount; i++) {
                LongArrayFIFOQueue queue = queues[i];
                if (queue.isEmpty()) {
                    continue;
                }

                long current = queue.dequeueLong();
                currentPos.set(current);
                int cx = currentPos.getX();
                int cy = currentPos.getY();
                int cz = currentPos.getZ();
                int currentRoot = findRoot(parent, i);

                for (int[] offset : NEIGHBOR_OFFSETS) {
                    int nx = cx + offset[0];
                    int ny = cy + offset[1];
                    int nz = cz + offset[2];
                    long neighbor = BlockPos.asLong(nx, ny, nz);
                    if (neighbor == removed) {
                        continue;
                    }

                    int seenComponent = visited.get(neighbor);
                    if (seenComponent != -1) {
                        int otherRoot = findRoot(parent, seenComponent);
                        if (otherRoot != currentRoot) {
                            // 两条分支相遇：合并所属连通分量并汇总仍在扩展的队列计数。
                            parent[otherRoot] = currentRoot;
                            rootOpenQueues[currentRoot] += rootOpenQueues[otherRoot];
                            rootOpenQueues[otherRoot] = 0;
                            totalComponents--;
                            if (totalComponents <= maxAllowedComponents) {
                                return false;
                            }
                        }
                        continue;
                    }

                    if (isStructureBlock(level, plot, nx, ny, nz, probePos, chunkCache)) {
                        visited.put(neighbor, currentRoot);
                        queue.enqueue(neighbor);
                    }
                }

                if (queue.isEmpty()) {
                    rootOpenQueues[currentRoot]--;
                    if (rootOpenQueues[currentRoot] == 0) {
                        // 该分量下所有前沿队列均已耗尽，且因无向图对称性不可能再与其他分量连通。
                        isolatedComponents++;
                        // 已有至少 maxAllowedComponents 个确认孤立分量，且仍存在其他未合并分量，
                        // 因此最终总分量数必然严格大于 maxAllowedComponents，可直接拦截。
                        if (isolatedComponents >= maxAllowedComponents) {
                            return true;
                        }
                    }
                }
            }
        }

        return false;
    }

    private static int findRoot(int[] parent, int node) {
        int root = node;
        while (parent[root] != root) {
            root = parent[root];
        }
        while (parent[node] != root) {
            int next = parent[node];
            parent[node] = root;
            node = next;
        }
        return root;
    }

    private static boolean isStructureBlock(ServerLevel level, LevelPlot plot,
                                            int x, int y, int z,
                                            BlockPos.MutableBlockPos probePos,
                                            PlotChunkCache chunkCache) {
        if (level.isOutsideBuildHeight(y) || !plot.contains(x, z)) {
            return false;
        }
        LevelChunk chunk = chunkCache.getChunk(x >> 4, z >> 4);
        if (chunk == null) {
            return false;
        }
        probePos.set(x, y, z);
        return !chunk.getBlockState(probePos).isAir();
    }

    /**
     * 轻量级单槽 Plot 区块缓存：BFS 连续访问的绝大多数方块位于同一区块内，
     * 缓存最近查询的区块可显著减少 {@link ChunkPos} 临时对象分配与数组查询。
     */
    private static final class PlotChunkCache {
        private final LevelPlot plot;
        private boolean hasCached;
        private int cachedChunkX;
        private int cachedChunkZ;
        private LevelChunk cachedChunk;

        private PlotChunkCache(LevelPlot plot) {
            this.plot = plot;
        }

        private LevelChunk getChunk(int chunkX, int chunkZ) {
            if (hasCached && cachedChunkX == chunkX && cachedChunkZ == chunkZ) {
                return cachedChunk;
            }
            cachedChunkX = chunkX;
            cachedChunkZ = chunkZ;
            cachedChunk = plot.getChunk(new ChunkPos(chunkX, chunkZ));
            hasCached = true;
            return cachedChunk;
        }
    }
}
