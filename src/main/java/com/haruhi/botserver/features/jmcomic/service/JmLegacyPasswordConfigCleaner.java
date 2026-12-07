package com.haruhi.botserver.features.jmcomic.service;

import com.haruhi.botserver.configuration.metadata.ConfigFile;
import com.haruhi.botserver.configuration.metadata.ConfigKey;
import com.haruhi.botserver.configuration.service.Configs;
import com.haruhi.botserver.configuration.store.PropertiesFileUtil;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * 启动时清理已废弃的 JM 密码配置项
 * <p>
 * {@code jm.password.zip} / {@code jm.password.pdf} 在「zip 与 pdf 共用一套密码」改造后，
 * 已被 {@code jm.password.mode} + {@code jm.password.fixed} 取代。老部署的
 * {@code ./config/jm.properties} 里还留着这两个 key：它们不影响运行
 * （{@link Configs} 只认 {@link ConfigKey} 里声明过的 key），但会误导用户以为改它还能生效，
 * 所以启动时直接删掉（连同上方的注释块）。
 * <p>
 * 幂等：文件里没有就什么都不做；删除失败只记日志，不影响启动。
 */
@Slf4j
//@Component
public class JmLegacyPasswordConfigCleaner {

    /** 已被 jm.password.mode / jm.password.fixed 取代的历史配置key */
    private static final List<String> LEGACY_KEYS = List.of("jm.password.zip", "jm.password.pdf");

//    @PostConstruct
    void removeLegacyKeys() {
        Map<String, String> values;
        try {
            values = PropertiesFileUtil.load(ConfigFile.JM.getFileName());
        } catch (Exception e) {
            log.warn("读取JM配置文件失败，跳过废弃密码配置清理", e);
            return;
        }
        for (String key : LEGACY_KEYS) {
            if (!values.containsKey(key)) {
                continue;
            }
            String oldValue = values.get(key);
            try {
                if (PropertiesFileUtil.removeBlock(ConfigFile.JM.getFileName(), key)) {
                    log.info("已删除废弃的JM密码配置 {}={}，请改用 {} / {}", key, oldValue,
                            ConfigKey.JM_PASSWORD_MODE.getKey(), ConfigKey.JM_PASSWORD_FIXED.getKey());
                }
            } catch (Exception e) {
                log.warn("删除废弃的JM密码配置失败 key:{}", key, e);
            }
        }
    }
}
