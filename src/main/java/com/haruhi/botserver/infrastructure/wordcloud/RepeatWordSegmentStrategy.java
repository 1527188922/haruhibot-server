package com.haruhi.botserver.infrastructure.wordcloud;

import com.haruhi.botserver.configuration.metadata.ConfigKey;
import com.haruhi.botserver.configuration.service.Configs;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * 本地重复子串分词策略（repeat）
 * <p>
 * 纯本地算法，不依赖远程服务：把全语料所有句子拼接后，利用后缀数组与 LCP 区间树找出所有重复子串，
 * 按“最长优先”的顺序贪心提取：每次选出当前最长、且在存活文本中至少有两次非重叠出现的子串，
 * 提取后把对应出现位置全部切掉（等价于拆段），剩余片段继续参与后续轮次。
 * <p>
 * 由于是全局贪心算法，必须重写 {@link #segmentBatch(List)} 并由 {@link #handlesBatch()} 接管整批语料，
 * 不能按单句独立分词；句间使用唯一分隔符，并通过死亡标记保证候选不会跨句或跨切口。
 */
@Slf4j
public class RepeatWordSegmentStrategy implements WordSegmentStrategy {

    /** 分隔符起始值，大于所有合法 Unicode 码点，保证每条句子的分隔符唯一 */
    private static final int SEPARATOR_BASE = Character.MAX_CODE_POINT + 1;
    private static final int MIN_WORD_LENGTH = HanlpWordFilter.MIN_WORD_LENGTH;

    @Override
    public String code() {
        return WordSegmentStrategyFactory.STRATEGY_REPEAT;
    }

    @Override
    public boolean handlesBatch() {
        return true;
    }

    @Override
    public Set<String> exclusionWords() {
        return MmsegWordSegmentStrategy.EXCLUSIONS_LIST;
    }

    @Override
    public List<String> segment(String text) {
        return segmentBatch(Collections.singletonList(text));
    }

    @Override
    public List<String> segmentBatch(List<String> texts) {
        if (texts == null || texts.isEmpty()) {
            return Collections.emptyList();
        }
        long begin = System.currentTimeMillis();
        int maxChars = maxChars();
        IntBuffer text = new IntBuffer(256);
        int totalChars = 0;
        int sentenceCount = 0;
        boolean truncated = false;
        for (String raw : texts) {
            if (raw == null) {
                continue;
            }
            String normalized = preprocess(raw);
            if (normalized == null || normalized.isBlank()) {
                continue;
            }
            if ((long) totalChars + normalized.length() + 1 > maxChars) {
                truncated = true;
                break;
            }
            int i = 0;
            while (i < normalized.length()) {
                int codePoint = normalized.codePointAt(i);
                text.add(codePoint);
                i += Character.charCount(codePoint);
            }
            text.add(SEPARATOR_BASE + sentenceCount);
            totalChars += normalized.length() + 1;
            sentenceCount++;
        }
        if (truncated) {
            log.warn("重复子串分词语料超过最大字符数上限[{}]，已忽略剩余语料", maxChars);
        }
        int n = text.size;
        if (sentenceCount == 0 || n < 4) {
            return Collections.emptyList();
        }
        int[] s = text.data;
        SuffixData suffixData = buildSuffixArray(s, n);
        int[] sa = suffixData.sa;
        int[] invRank = suffixData.invRank;
        int[] lcp = buildLcp(s, sa, invRank, n);
        IntervalTree tree = buildIntervalTree(sa, lcp, n);

        DeadBits dead = new DeadBits(n);
        int[] aliveRankParent = new int[n + 1];
        for (int i = 0; i <= n; i++) {
            aliveRankParent[i] = i;
        }
        for (int i = 0; i < n; i++) {
            if (s[i] >= SEPARATOR_BASE && dead.set(i)) {
                removeAliveRank(aliveRankParent, invRank[i]);
            }
        }

        NodeHeap heap = new NodeHeap(tree.nodeCount - 1);
        for (int v = 1; v < tree.nodeCount; v++) {
            int minEdgeLength = Math.max(MIN_WORD_LENGTH, tree.parentDepth[v] + 1);
            int key = Math.min(tree.depth[v], tree.maxPos[v] - tree.minPos[v]);
            if (key >= minEdgeLength) {
                heap.push(v, key);
            }
        }

        List<String> result = new ArrayList<>();
        long[] occurrences = new long[Math.min(256, n)];
        int distinctWords = 0;
        while (heap.size > 0) {
            int v = heap.peekNode();
            int upper = heap.peekLength();
            if (upper < MIN_WORD_LENGTH) {
                break;
            }
            int parentDepth = tree.parentDepth[v];
            int lo = Math.max(MIN_WORD_LENGTH, parentDepth + 1);
            int hi = Math.min(upper, tree.depth[v]);
            if (hi < lo) {
                heap.pop();
                continue;
            }
            int k = 0;
            int right = tree.right[v];
            int ri = findAliveRank(aliveRankParent, tree.left[v]);
            while (ri <= right) {
                int pos = sa[ri];
                int nextDead = dead.nextSetBit(pos);
                int run = (nextDead < 0 ? n : nextDead) - pos;
                int available = Math.min(run, hi);
                if (available >= lo) {
                    if (k == occurrences.length) {
                        occurrences = Arrays.copyOf(occurrences, occurrences.length << 1);
                    }
                    occurrences[k++] = (((long) pos) << 32) | (available & 0xffffffffL);
                }
                ri = findAliveRank(aliveRankParent, ri + 1);
            }
            if (k < 2) {
                heap.pop();
                continue;
            }
            Arrays.sort(occurrences, 0, k);
            int bestLength = findBestLength(occurrences, k, lo, hi);
            heap.pop();
            if (bestLength < lo) {
                continue;
            }
            if (bestLength < upper) {
                // 上界已过期，按当前实际可支持的最长长度重新排队，保证全局最长优先
                heap.push(v, bestLength);
                continue;
            }
            int samplePos = firstStart(occurrences, k, bestLength);
            String rawWord = new String(s, samplePos, bestLength);
            String word = HanlpWordFilter.filterWordUnbounded(rawWord);
            if (word == null || exclusionWords().contains(word)) {
                // 过滤不通过的候选不切分，让更短前缀继续参与后续轮次
                if (bestLength - 1 >= lo) {
                    heap.push(v, bestLength - 1);
                }
                continue;
            }
            int cutCount = cutOccurrences(invRank, aliveRankParent, dead, occurrences, k, bestLength);
            if (cutCount > 0) {
                for (int c = 0; c < cutCount; c++) {
                    result.add(word);
                }
                distinctWords++;
            }
            if (bestLength - 1 >= lo) {
                heap.push(v, bestLength - 1);
            }
        }
        log.info("重复子串分词完成: 输入文本数={}, 有效句子数={}, 字符数={}, 提取词数={}, 总词次={}, 耗时={}ms",
                texts.size(), sentenceCount, n, distinctWords, result.size(), System.currentTimeMillis() - begin);
        return result;
    }

    private static int maxChars() {
        int value = Configs.getInt(ConfigKey.WORD_CLOUD_REPEAT_MAX_CHARS, 1000000);
        return value <= 0 ? Integer.MAX_VALUE : value;
    }

    /**
     * 从按位置升序排列的出现列表里找出满足至少两次非重叠出现的最长长度
     */
    private static int findBestLength(long[] occurrences, int k, int lo, int hi) {
        int low = lo;
        int high = hi;
        int best = -1;
        while (low <= high) {
            int mid = low + ((high - low) >>> 1);
            if (hasTwoNonOverlapping(occurrences, k, mid)) {
                best = mid;
                low = mid + 1;
            } else {
                high = mid - 1;
            }
        }
        return best;
    }

    private static boolean hasTwoNonOverlapping(long[] occurrences, int k, int length) {
        int lastEnd = -1;
        int count = 0;
        for (int i = 0; i < k; i++) {
            long value = occurrences[i];
            int available = (int) value;
            if (available < length) {
                continue;
            }
            int pos = (int) (value >>> 32);
            if (pos < lastEnd) {
                continue;
            }
            count++;
            if (count >= 2) {
                return true;
            }
            lastEnd = pos + length;
        }
        return false;
    }

    private static int firstStart(long[] occurrences, int k, int length) {
        for (int i = 0; i < k; i++) {
            long value = occurrences[i];
            if ((int) value >= length) {
                return (int) (value >>> 32);
            }
        }
        return -1;
    }

    /**
     * 按从左到右非重叠的方式切出所有可用出现，返回切出次数（同时标记字符死亡）
     */
    private static int cutOccurrences(int[] invRank, int[] aliveRankParent, DeadBits dead,
                                      long[] occurrences, int k, int length) {
        int lastEnd = -1;
        int cutCount = 0;
        for (int i = 0; i < k; i++) {
            long value = occurrences[i];
            int available = (int) value;
            if (available < length) {
                continue;
            }
            int pos = (int) (value >>> 32);
            if (pos < lastEnd) {
                continue;
            }
            int end = pos + length;
            for (int p = pos; p < end; p++) {
                if (dead.set(p)) {
                    removeAliveRank(aliveRankParent, invRank[p]);
                }
            }
            lastEnd = end;
            cutCount++;
        }
        return cutCount;
    }

    private static SuffixData buildSuffixArray(int[] s, int n) {
        int[] sa = new int[n];
        int[] rank = new int[n];
        if (n == 1) {
            return new SuffixData(sa, rank);
        }
        int maxValue = 0;
        for (int i = 0; i < n; i++) {
            if (s[i] > maxValue) {
                maxValue = s[i];
            }
        }
        int[] cnt = new int[Math.max(maxValue + 1, n + 1)];
        for (int i = 0; i < n; i++) {
            cnt[s[i]]++;
        }
        int sum = 0;
        for (int v = 0; v <= maxValue; v++) {
            int c = cnt[v];
            cnt[v] = sum;
            sum += c;
        }
        for (int i = 0; i < n; i++) {
            sa[cnt[s[i]]++] = i;
        }
        int classes = 1;
        rank[sa[0]] = 0;
        for (int i = 1; i < n; i++) {
            if (s[sa[i]] != s[sa[i - 1]]) {
                classes++;
            }
            rank[sa[i]] = classes - 1;
        }
        int[] tmp = new int[n];
        int[] newRank = new int[n];
        for (int k = 1; k < n && classes < n; k <<= 1) {
            int keyRange = classes + 1;
            Arrays.fill(cnt, 0, keyRange, 0);
            for (int i = 0; i < n; i++) {
                int key = (i + k < n) ? rank[i + k] + 1 : 0;
                cnt[key]++;
            }
            int pos = 0;
            for (int key = 0; key < keyRange; key++) {
                int c = cnt[key];
                cnt[key] = pos;
                pos += c;
            }
            for (int i = 0; i < n; i++) {
                int key = (i + k < n) ? rank[i + k] + 1 : 0;
                tmp[cnt[key]++] = i;
            }
            Arrays.fill(cnt, 0, classes, 0);
            for (int i = 0; i < n; i++) {
                cnt[rank[tmp[i]]]++;
            }
            pos = 0;
            for (int key = 0; key < classes; key++) {
                int c = cnt[key];
                cnt[key] = pos;
                pos += c;
            }
            for (int i = 0; i < n; i++) {
                int idx = tmp[i];
                sa[cnt[rank[idx]]++] = idx;
            }
            newRank[sa[0]] = 0;
            int newClasses = 1;
            for (int i = 1; i < n; i++) {
                int a = sa[i - 1];
                int b = sa[i];
                int a1 = rank[a];
                int b1 = rank[b];
                int a2 = (a + k < n) ? rank[a + k] + 1 : 0;
                int b2 = (b + k < n) ? rank[b + k] + 1 : 0;
                if (a1 != b1 || a2 != b2) {
                    newClasses++;
                }
                newRank[b] = newClasses - 1;
            }
            int[] swap = rank;
            rank = newRank;
            newRank = swap;
            classes = newClasses;
        }
        return new SuffixData(sa, rank);
    }

    private static int[] buildLcp(int[] s, int[] sa, int[] invRank, int n) {
        int[] lcp = new int[n];
        int h = 0;
        for (int i = 0; i < n; i++) {
            int r = invRank[i];
            if (r == 0) {
                h = 0;
                continue;
            }
            int j = sa[r - 1];
            while (i + h < n && j + h < n && s[i + h] == s[j + h]) {
                h++;
            }
            lcp[r] = h;
            if (h > 0) {
                h--;
            }
        }
        return lcp;
    }

    /**
     * 根据 SA 与 LCP 构建后缀树内部节点（LCP 区间树）
     * <p>
     * 每个节点代表一段隐式前缀区间 (parentDepth, depth]，区间内任意长度前缀的出现位置集合都是该节点的 SA 区间。
     * 构建过程中顺带统计每个节点子树位置的最小/最大值，用于快速剪枝。
     */
    private static IntervalTree buildIntervalTree(int[] sa, int[] lcp, int n) {
        int cap = n + 1;
        int[] depth = new int[cap];
        int[] parentDepth = new int[cap];
        int[] left = new int[cap];
        int[] right = new int[cap];
        int[] minPos = new int[cap];
        int[] maxPos = new int[cap];
        int nodeCount = 1;
        depth[0] = 0;
        parentDepth[0] = -1;
        left[0] = 0;
        right[0] = n - 1;
        minPos[0] = Integer.MAX_VALUE;
        maxPos[0] = -1;
        int[] stack = new int[cap];
        int top = 0;
        stack[0] = 0;
        for (int i = 0; i < n; i++) {
            int cur = (i == 0 ? 0 : lcp[i]);
            int lastPopped = -1;
            while (top > 0 && depth[stack[top]] > cur) {
                int v = stack[top--];
                right[v] = i - 1;
                int p = stack[top];
                if (minPos[v] < minPos[p]) {
                    minPos[p] = minPos[v];
                }
                if (maxPos[v] > maxPos[p]) {
                    maxPos[p] = maxPos[v];
                }
                lastPopped = v;
            }
            if (depth[stack[top]] < cur) {
                int v = nodeCount++;
                depth[v] = cur;
                left[v] = (lastPopped != -1 ? left[lastPopped] : i - 1);
                int p = stack[top];
                parentDepth[v] = depth[p];
                if (lastPopped != -1) {
                    parentDepth[lastPopped] = cur;
                    minPos[v] = minPos[lastPopped];
                    maxPos[v] = maxPos[lastPopped];
                } else {
                    minPos[v] = sa[i - 1];
                    maxPos[v] = sa[i - 1];
                }
                stack[++top] = v;
            }
            int topNode = stack[top];
            int pos = sa[i];
            if (pos < minPos[topNode]) {
                minPos[topNode] = pos;
            }
            if (pos > maxPos[topNode]) {
                maxPos[topNode] = pos;
            }
        }
        while (top > 0) {
            int v = stack[top--];
            right[v] = n - 1;
            int p = stack[top];
            if (minPos[v] < minPos[p]) {
                minPos[p] = minPos[v];
            }
            if (maxPos[v] > maxPos[p]) {
                maxPos[p] = maxPos[v];
            }
        }
        return new IntervalTree(depth, parentDepth, left, right, minPos, maxPos, nodeCount);
    }

    private static int findAliveRank(int[] parent, int x) {
        int root = x;
        while (parent[root] != root) {
            root = parent[root];
        }
        while (parent[x] != x) {
            int next = parent[x];
            parent[x] = root;
            x = next;
        }
        return root;
    }

    private static void removeAliveRank(int[] parent, int rank) {
        parent[rank] = findAliveRank(parent, rank + 1);
    }

    private static final class SuffixData {
        private final int[] sa;
        private final int[] invRank;

        private SuffixData(int[] sa, int[] invRank) {
            this.sa = sa;
            this.invRank = invRank;
        }
    }

    private static final class IntervalTree {
        private final int[] depth;
        private final int[] parentDepth;
        private final int[] left;
        private final int[] right;
        private final int[] minPos;
        private final int[] maxPos;
        private final int nodeCount;

        private IntervalTree(int[] depth, int[] parentDepth, int[] left, int[] right,
                             int[] minPos, int[] maxPos, int nodeCount) {
            this.depth = depth;
            this.parentDepth = parentDepth;
            this.left = left;
            this.right = right;
            this.minPos = minPos;
            this.maxPos = maxPos;
            this.nodeCount = nodeCount;
        }
    }

    private static final class IntBuffer {
        private int[] data;
        private int size;

        private IntBuffer(int initialCapacity) {
            this.data = new int[Math.max(1, initialCapacity)];
        }

        private void add(int value) {
            if (size == data.length) {
                data = Arrays.copyOf(data, data.length << 1);
            }
            data[size++] = value;
        }
    }

    /**
     * 死亡位置位图：支持设置死亡标记与查询下一个死亡位置，用于快速计算某个起点的可用连续长度
     */
    private static final class DeadBits {
        private final long[][] levels;
        private final int length;

        private DeadBits(int length) {
            this.length = length;
            int bits = length;
            int levelCount = 0;
            int[] sizes = new int[8];
            while (true) {
                int words = (bits + 63) >>> 6;
                sizes[levelCount++] = words;
                if (words <= 1) {
                    break;
                }
                bits = words;
            }
            levels = new long[levelCount][];
            for (int i = 0; i < levelCount; i++) {
                levels[i] = new long[sizes[i]];
            }
        }

        private boolean set(int pos) {
            int wordIndex = pos >>> 6;
            long mask = 1L << (pos & 63);
            if ((levels[0][wordIndex] & mask) != 0) {
                return false;
            }
            levels[0][wordIndex] |= mask;
            int index = wordIndex;
            for (int level = 1; level < levels.length; level++) {
                int word = index >>> 6;
                long bit = 1L << (index & 63);
                if ((levels[level][word] & bit) != 0) {
                    break;
                }
                levels[level][word] |= bit;
                index = word;
            }
            return true;
        }

        private int nextSetBit(int from) {
            if (from >= length) {
                return -1;
            }
            int wordIndex = from >>> 6;
            long mask = levels[0][wordIndex] & (-1L << (from & 63));
            if (mask != 0) {
                return (wordIndex << 6) + Long.numberOfTrailingZeros(mask);
            }
            if (levels.length == 1) {
                return -1;
            }
            int nextWord = findNextSet(1, wordIndex + 1);
            if (nextWord < 0) {
                return -1;
            }
            return (nextWord << 6) + Long.numberOfTrailingZeros(levels[0][nextWord]);
        }

        private int findNextSet(int level, int fromBit) {
            long[] array = levels[level];
            int wordIndex = fromBit >>> 6;
            if (wordIndex >= array.length) {
                return -1;
            }
            long mask = array[wordIndex] & (-1L << (fromBit & 63));
            if (mask != 0) {
                return (wordIndex << 6) + Long.numberOfTrailingZeros(mask);
            }
            if (level + 1 >= levels.length) {
                return -1;
            }
            int nextWord = findNextSet(level + 1, wordIndex + 1);
            if (nextWord < 0) {
                return -1;
            }
            return (nextWord << 6) + Long.numberOfTrailingZeros(array[nextWord]);
        }
    }

    /**
     * 按“长度降序、节点编号升序”比较的原始类型最大堆，避免装箱开销
     */
    private static final class NodeHeap {
        private int[] nodes;
        private int[] lengths;
        private int size;

        private NodeHeap(int capacity) {
            int cap = Math.max(1, capacity);
            this.nodes = new int[cap];
            this.lengths = new int[cap];
        }

        private void push(int node, int length) {
            int i = size;
            if (i == nodes.length) {
                nodes = Arrays.copyOf(nodes, i << 1);
                lengths = Arrays.copyOf(lengths, i << 1);
            }
            size++;
            nodes[i] = node;
            lengths[i] = length;
            while (i > 0) {
                int parent = (i - 1) >>> 1;
                if (!higher(lengths[i], nodes[i], lengths[parent], nodes[parent])) {
                    break;
                }
                swap(i, parent);
                i = parent;
            }
        }

        private int peekNode() {
            return nodes[0];
        }

        private int peekLength() {
            return lengths[0];
        }

        private void pop() {
            size--;
            if (size == 0) {
                return;
            }
            nodes[0] = nodes[size];
            lengths[0] = lengths[size];
            int i = 0;
            while (true) {
                int left = (i << 1) + 1;
                if (left >= size) {
                    break;
                }
                int right = left + 1;
                int best = left;
                if (right < size && higher(lengths[right], nodes[right], lengths[left], nodes[left])) {
                    best = right;
                }
                if (!higher(lengths[best], nodes[best], lengths[i], nodes[i])) {
                    break;
                }
                swap(i, best);
                i = best;
            }
        }

        private static boolean higher(int length1, int node1, int length2, int node2) {
            return length1 != length2 ? length1 > length2 : node1 < node2;
        }

        private void swap(int i, int j) {
            int node = nodes[i];
            nodes[i] = nodes[j];
            nodes[j] = node;
            int length = lengths[i];
            lengths[i] = lengths[j];
            lengths[j] = length;
        }
    }
}
