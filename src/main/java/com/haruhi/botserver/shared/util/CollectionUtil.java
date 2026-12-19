package com.haruhi.botserver.shared.util;

import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.tuple.MutablePair;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 集合/列表处理工具。
 */
public final class CollectionUtil {

    private CollectionUtil() {
    }

    /**
     * 将源List按照指定元素数量拆分为多个List
     *
     * @param source 源List
     * @param splitItemNum 每个List中元素数量
     */
    public static <T> List<List<T>> averageAssignList(List<T> source, int splitItemNum) {
        List<List<T>> result = new ArrayList<List<T>>();
        if (!CollectionUtils.isEmpty(source) && splitItemNum > 0) {
            if (source.size() <= splitItemNum) {
                // 源List元素数量小于等于目标分组数量
                result.add(source);
            } else {
                // 计算拆分后list数量
                int splitNum = (source.size() % splitItemNum == 0) ? (source.size() / splitItemNum) : (source.size() / splitItemNum + 1);

                List<T> value = null;
                for (int i = 0; i < splitNum; i++) {
                    if (i < splitNum - 1) {
                        value = source.subList(i * splitItemNum, (i + 1) * splitItemNum);
                    } else {
                        // 最后一组
                        value = source.subList(i * splitItemNum, source.size());
                    }
                    result.add(value);
                }
            }
        }
        return result;
    }

    /**
     * 将列表切分为指定数量的子列表
     */
    public static <T> List<List<T>> split(List<T> list, int splitCount) {
        List<List<T>> result = new ArrayList<>();

        // 处理空列表或无效参数
        if (list == null || list.isEmpty()) {
            return result;
        }

        int size = list.size();
        // 计算实际切分数量（确保不小于1）
        int actualSplitCount = Math.max(1, Math.min(splitCount, size));

        // 计算每个子列表的基础大小（向上取整）
        int chunkSize = (int) Math.ceil((double) size / actualSplitCount);

        // 执行切分
        for (int i = 0; i < size; i += chunkSize) {
            int end = Math.min(i + chunkSize, size);
            result.add(new ArrayList<>(list.subList(i, end)));
        }

        return result;
    }

    /**
     * 向上取整计算每份数量，配合 {@link #averageAssignList(List, int)} 使用
     */
    public static int averageAssignNum(int num, int divisor) {
        if (num % divisor == 0) {
            return num / divisor;
        } else {
            return num / divisor + 1;
        }
    }

    // 找出新增元素（newList有但oldList没有）
    public static <T, K> List<T> findAdded(List<T> newList, List<T> oldList, FieldExtractor<T, K> extractor) {
        Set<K> oldKeys = oldList.stream()
                .map(extractor::extract)
                .collect(Collectors.toSet());

        return newList.stream()
                .filter(item -> !oldKeys.contains(extractor.extract(item)))
                .collect(Collectors.toList());
    }

    // 找出减少元素（oldList有但newList没有）
    public static <T, K> List<T> findRemoved(List<T> newList, List<T> oldList, FieldExtractor<T, K> extractor) {
        Set<K> newKeys = newList.stream()
                .map(extractor::extract)
                .collect(Collectors.toSet());

        return oldList.stream()
                .filter(item -> !newKeys.contains(extractor.extract(item)))
                .collect(Collectors.toList());
    }

    // 字段提取接口
    @FunctionalInterface
    public interface FieldExtractor<T, K> {
        K extract(T item);
    }

    public static <T, K> MutablePair<List<T>, List<T>> getIntersectionByField(
            List<T> left,
            List<T> right,
            Function<T, K> fieldExtractor) {

        Set<K> fieldValues1 = left.stream()
                .filter(Objects::nonNull)
                .filter(e -> Objects.nonNull(fieldExtractor.apply(e)))
                .map(fieldExtractor)
                .collect(Collectors.toSet());

        Set<K> fieldValues2 = right.stream()
                .filter(Objects::nonNull)
                .filter(e -> Objects.nonNull(fieldExtractor.apply(e)))
                .map(fieldExtractor)
                .collect(Collectors.toSet());

        Collection<K> intersection = CollectionUtils.intersection(fieldValues1, fieldValues2);
        List<T> collect1 = left.stream().filter(e -> intersection.contains(fieldExtractor.apply(e))).collect(Collectors.toList());

        List<T> collect2 = right.stream().filter(e -> intersection.contains(fieldExtractor.apply(e))).collect(Collectors.toList());
        return MutablePair.of(collect1, collect2);
    }
}
