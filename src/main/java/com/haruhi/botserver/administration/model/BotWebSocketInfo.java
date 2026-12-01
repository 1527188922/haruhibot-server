package com.haruhi.botserver.administration.model;

import lombok.Data;

@Data
public class BotWebSocketInfo{
        private Boolean running;
        private Integer connections;
        private Integer maxConnections;
        private String path;
        private String accessToken;

        /**
         * 程序启动时刻（毫秒时间戳）
         */
        private Long startTime;

        /**
         * 程序已运行秒数
         */
        private Long uptimeSeconds;
}
