package com.haruhi.botserver.infrastructure.wordcloud;

import com.haruhi.botserver.shared.util.CollectionUtil;
import com.haruhi.botserver.shared.context.EventContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.CollectionUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;


/**
 * 用于分词的线程
 * 生成词料（之后还要设置权重）
 */
@Slf4j
public class WordSlicesTask implements Callable<List<String>> {
    private static final int availableProcessors = Runtime.getRuntime().availableProcessors();
    private final List<String> data;
    private final WordSegmentStrategy strategy;

    public WordSlicesTask(List<String> data, WordSegmentStrategy strategy){
        this.data = data;
        this.strategy = strategy;
    }

    @Override
    public List<String> call() throws Exception {
        List<String> res = new ArrayList<>(data.size() * 2);
        for (String item : data) {
            List<String> strings = strategy.segment(item);
            if(CollectionUtils.isEmpty(strings)){
                continue;
            }
            res.addAll(strings);
        }
        return res;
    }

    /**
     * 执行分词方法
     * 先根据线程池大小分组
     * 每个句子根据正则去除字符串
     * 再分词
     * @param corpus 未做任何处理的原句子
     * @return
     */
    public static List<String> execute(List<String> corpus, WordCloudScene scene) {
        if (CollectionUtils.isEmpty(corpus)) {
            return new ArrayList<>();
        }
        WordCloudScene targetScene = scene == null ? WordCloudScene.GROUP : scene;
        // 每次生成词云时实时读取配置决定分词策略，WebUI 切换后下一次生成立即生效
        WordSegmentStrategy strategy = WordSegmentStrategyFactory.getStrategy(targetScene);
        log.info("词云分词场景:{} 分词策略:{}", targetScene.getDisplayName(), strategy.code());
        if (strategy.handlesBatch()) {
            // 远程批量接口：整批交给策略处理（内部按条独立提交），不走本地线程拆批
            return strategy.segmentBatch(corpus);
        }
        List<String> strings = new ArrayList<>(corpus.size() * 3);
        // 根据线程池大小，计算每个线程需要跑几个词语 确保不会有线程空闲
        int limit = CollectionUtil.averageAssignNum(corpus.size(), availableProcessors + 1);
        List<List<String>> lists = CollectionUtil.averageAssignList(corpus, limit);
        int poolSize = lists.size();
        try (ExecutorService executor = EventContext.wrap(Executors.newFixedThreadPool(poolSize))){
            List<FutureTask<List<String>>> futureTasks = new ArrayList<>(poolSize);
            for (List<String> list : lists) {
                FutureTask<List<String>> listFutureTask = new FutureTask<>(new WordSlicesTask(list, strategy));
                futureTasks.add(listFutureTask);
                executor.submit(listFutureTask);
            }
            for (FutureTask<List<String>> futureTask : futureTasks) {
                strings.addAll(futureTask.get());
            }
            return strings;
        }catch (Exception e){
            log.error("获取分词结果异常",e);
            return null;
        }
    }
}
