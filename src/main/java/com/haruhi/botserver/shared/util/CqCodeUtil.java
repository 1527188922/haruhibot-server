package com.haruhi.botserver.shared.util;

import com.haruhi.botserver.integration.onebot.model.CqCodeTypeEnum;
import com.simplerobot.modules.utils.KQCodeUtils;
import org.apache.logging.log4j.util.Strings;

import java.util.ArrayList;
import java.util.List;

/**
 * CQ码解析工具。
 */
public final class CqCodeUtil {

    private CqCodeUtil() {
    }

    /**
     * 根据cq码类型 参数类型 获取参数的值
     * @param message
     * @param typeEnum
     * @param paramKey
     * @return
     */
    public static List<String> getCqParams(String message, CqCodeTypeEnum typeEnum, String paramKey) {
        List<String> params = null;
        KQCodeUtils instance = KQCodeUtils.getInstance();
        String[] cqs = instance.getCqs(message, typeEnum.getType());
        if (cqs != null && cqs.length > 0) {
            params = new ArrayList<>(cqs.length);
            for (String cq : cqs) {
                String paramVal = instance.getParam(cq, paramKey);
                if (Strings.isNotBlank(paramVal)) {
                    params.add(paramVal);
                }
            }
        }
        return params;
    }
}
