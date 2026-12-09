package com.haruhi.botserver.shared.constant;

public enum RegexEnum {
    CQ_CODE(".*\\[CQ:.*\\].*"),
    CQ_CODE_REPLACR("\\[CQ:.*\\]"),
    SEARCH_IMAGE("识图|搜图"),
    SEARCH_ANIME("识番|搜番"),
    WORD_STRIP_ADD("添加词条(.*?)答"),

    /**
     * b站直播订阅
     * b站订阅{uid} | 订阅b站{uid} | 订阅b站up{uid} | 订阅b站直播{uid}
     * 不区分大小写
     */
    BILIBILI_LIVE_SUBSCRIBE("(?i)^(?:b站订阅|订阅b站直播|订阅b站up|订阅b站)\\s*(\\d+)$"),
    /**
     * 取消b站直播订阅
     * 取消b站订阅{uid} | 取消订阅up{uid} | 取消订阅b站up{uid} | 取消订阅b站主播{uid}
     * 不区分大小写
     */
    BILIBILI_LIVE_UNSUBSCRIBE("(?i)^(?:取消b站订阅|取消订阅b站主播|取消订阅b站up|取消订阅up)\\s*(\\d+)$"),

    ;


    private final String value;
    RegexEnum(String value){
        this.value = value;
    }
    public String getValue(){
        return value;
    }
}
