package com.haruhi.botserver.features.express.client.model.baidu;

import com.alibaba.fastjson.annotation.JSONField;
import lombok.Data;

import java.util.List;

/**
 * 百度快递 get_detail 接口响应
 * <p>
 * 成功：{"status":"0","data":{"context":[{"time":"1796375730","desc":"..."}],"officalService":{...}}}
 * 失败：{"status":"-3","msg":"当前页面已过期，请刷新重试。","data":{"context":null}}
 */
@Data
public class ExpressDetailResp {

    /** "0" 成功；"-3" 失败（票据过期、无物流信息等，具体看msg） */
    private String status;
    private String msg;
    @JSONField(name = "error_code")
    private String errorCode;
    private Detail data;

    @Data
    public static class Detail {
        private List<ContextItem> context;
        private String status;
        private String state;
        /** 快递公司官方服务入口，可能为null */
        private OfficialService officalService;
    }

    @Data
    public static class ContextItem {
        /** 物流节点时间，unix秒（接口返回的是字符串） */
        private Long time;
        /** 物流节点描述 */
        private String desc;
    }

    @Data
    public static class OfficialService {
        private String comName;
        private List<ServiceItem> service;
    }

    @Data
    public static class ServiceItem {
        private String title;
        private String url;
    }
}
