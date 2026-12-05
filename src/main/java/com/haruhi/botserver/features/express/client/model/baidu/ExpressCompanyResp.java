package com.haruhi.botserver.features.express.client.model.baidu;

import lombok.Data;

/**
 * 百度快递 get_com 接口响应，用于根据单号识别快递公司
 * <p>
 * 示例：{"code":0,"message":"success","data":{"company":"yunda"}}
 */
@Data
public class ExpressCompanyResp {

    private Integer code;
    private String message;
    private CompanyData data;

    @Data
    public static class CompanyData {
        /** 快递公司code，直接作为 get_detail 的 com 入参 */
        private String company;
    }
}
