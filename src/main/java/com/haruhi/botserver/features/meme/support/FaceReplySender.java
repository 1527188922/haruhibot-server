package com.haruhi.botserver.features.meme.support;

import com.haruhi.botserver.bootstrap.WebResourceConfig;
import com.haruhi.botserver.bot.session.Bot;
import com.haruhi.botserver.configuration.metadata.ConfigKey;
import com.haruhi.botserver.configuration.service.Configs;
import com.haruhi.botserver.integration.onebot.model.MessageHolder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.File;
import java.util.Collections;

/**
 * 表情图片的发送出口。
 * <p>
 * 同机 QQ 客户端走 {@code file://} 本地路径，跨机走 Web 静态资源路径。
 * 原先 HuaQHandler 与 JumpHandler 各抄了一份完全相同的实现，这里收成一个出口，
 * 后续要改路径规则或加失败重试只需改一处。
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class FaceReplySender {

    private final WebResourceConfig webResourceConfig;

    public void send(Bot bot, Long groupId, File file) {
        String imageUrl = Configs.getBool(ConfigKey.SAME_MACHINE_QQCLIENT)
                ? "file://" + file.getAbsolutePath()
                : webResourceConfig.webFacePath() + "/" + file.getName() + "?t=" + System.currentTimeMillis();
        log.info("表情图片url：{}", imageUrl);
        bot.sendGroupMessage(groupId, Collections.singletonList(MessageHolder.instanceImage(imageUrl)));
    }
}
