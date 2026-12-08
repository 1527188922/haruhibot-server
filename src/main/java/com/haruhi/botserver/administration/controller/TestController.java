package com.haruhi.botserver.administration.controller;

import com.haruhi.botserver.features.express.client.model.baidu.ExpressDetailResp;
import com.haruhi.botserver.features.express.service.BaiduExpressService;
import com.haruhi.botserver.shared.annotation.IgnoreAuthentication;
import com.haruhi.botserver.bootstrap.SysConstants;
import com.haruhi.botserver.integration.onebot.model.MessageTypeEnum;
import com.haruhi.botserver.features.chatrecord.service.ChatRecordService;
import com.haruhi.botserver.shared.model.HttpResp;
import com.haruhi.botserver.infrastructure.image.WebpDiagnostics;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.Map;

@RestController
@RequestMapping(SysConstants.CONTEXT_PATH+"/test")
@RequiredArgsConstructor
public class TestController {

    private final ChatRecordService chatRecordService;

    private final BaiduExpressService baiduExpressService;

    @IgnoreAuthentication
    @RequestMapping("/ping")
    public HttpResp<Map<String,Object>> ping(){
        HashMap<String, Object> hashMap = new HashMap<String, Object>() {{
            put("time",ZonedDateTime.now());
        }};
        return HttpResp.success("pong",hashMap);
    }

    /** Optional upload: return environment only when file is absent or empty. */
    @IgnoreAuthentication
    @PostMapping("/webp")
    public HttpResp<Map<String, Object>> webp(@RequestParam(value = "file", required = false) MultipartFile file) {
        return HttpResp.success("WebP 诊断完成，请查看各步骤的 success 和 error", WebpDiagnostics.inspect(file));
    }

    @PostMapping("/migrateData")
    public HttpResp<String> migrateData(@RequestParam("type") String messageType,
                                        @RequestParam(value = "groupId",required = false) Long groupId,
                                        @RequestParam(value = "selfId",required = false) Long selfId){
        Long resid = null;
        if (MessageTypeEnum.group.getType().equals(messageType)) {
            chatRecordService.migrateGroupData(groupId);
            resid = groupId;
        }else if (MessageTypeEnum.privat.getType().equals(messageType)) {
            chatRecordService.migratePrivateData(selfId);
            resid = selfId;
        }
        return HttpResp.success(messageType+":"+resid,"migrated");
    }

    @IgnoreAuthentication
    @GetMapping("/express/query")
    public HttpResp<ExpressDetailResp> queryExpress(@RequestParam("nu") String nu){
        String s = baiduExpressService.queryCompany(nu);
        if (StringUtils.isBlank(s)) {
            return HttpResp.fail("未查询到快递公司",null);
        }
        return HttpResp.success("ok", baiduExpressService.queryDetail(nu, s));
    }
}
