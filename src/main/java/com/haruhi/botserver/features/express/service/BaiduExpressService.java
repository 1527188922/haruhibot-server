package com.haruhi.botserver.features.express.service;

import cn.hutool.core.util.URLUtil;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.haruhi.botserver.features.express.client.model.baidu.ExpressCompanyResp;
import com.haruhi.botserver.features.express.client.model.baidu.ExpressDetailResp;
import com.haruhi.botserver.infrastructure.logging.DbLog;
import com.haruhi.botserver.shared.constant.BusinessModuleEnum;
import com.haruhi.botserver.shared.util.DateTimeUtil;
import com.haruhi.botserver.shared.util.HttpClientUtil;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 百度快递查询接口封装
 * <p>
 * 接口流程：
 * <ol>
 *     <li>{@code get_com?num=单号} 识别快递公司，返回的 company 直接作为下一步的 com 入参</li>
 *     <li>{@code get_detail?query_from_srcid=&tokenV2=&appid=4001&nu=&com=} 查询物流详情</li>
 * </ol>
 * 其中 query_from_srcid、tokenV2 是百度搜索页服务端渲染快递卡片时下发的票据，
 * 无法在客户端计算，只能从搜索结果页 HTML 的 clickDetailUrl 里解析，见 {@link #refreshTicket()}。
 * <p>
 * 票据只缓存在内存里：内存没有票据、或查询失败时刷新票据后重查一次，之后一直复用内存票据。
 */
@Service
public class BaiduExpressService {

    private static final int TIMEOUT_MILLIS = 10 * 1000;
    private static final int SEARCH_TIMEOUT_MILLIS = 8 * 1000;
    /**
     * 搜索页请求头完全对齐浏览器（Edge 158）：实测这套头匿名请求可以稳定命中快递卡片，
     * 其中 Accept 是硬性门槛（缺了会被302到安全验证页），sec-ch-ua / Sec-Fetch-* 用于伪装成真实导航
     */
    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/158.0.0.0 Safari/537.36 Edg/158.0.0.0";
    private static final String ACCEPT = "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,"
            + "image/webp,image/apng,*/*;q=0.8,application/signed-exchange;v=b3;q=0.7";
    private static final String ACCEPT_LANGUAGE = "zh-CN,zh;q=0.9,en;q=0.8,en-GB;q=0.7,en-US;q=0.6";
    private static final String SEC_CH_UA = "\"Chromium\";v=\"158\", \"Not.A/Brand\";v=\"24\", \"Microsoft Edge\";v=\"158\"";
    private static final String SEC_CH_UA_MOBILE = "?0";
    private static final String SEC_CH_UA_PLATFORM = "\"Windows\"";
    /**
     * alayn 接口（百度搜索页用 script 标签加载的接口）请求头：
     * 与浏览器直接请求该接口时完全一致，Accept 为 *&#47;*、Sec-Fetch-* 为 script/no-cors/same-site，
     * 与搜索页导航那套（document/navigate/none）不同，不能混用
     */
    private static final String ALAYN_ACCEPT = "*/*";
    private static final String ALAYN_REFERER = "https://www.baidu.com/";
    private static final String ALAYN_SEC_FETCH_DEST = "script";
    private static final String ALAYN_SEC_FETCH_MODE = "no-cors";
    private static final String ALAYN_SEC_FETCH_SITE = "same-site";
    /**
     * 匿名刷新票据的最大尝试次数。
     * 百度并非每次都下发快递卡片（实测单次成功率约40%，同一IP连续请求时更低），
     * 属于每请求随机的服务端分流，所以多试几次：3次约能到78%，最坏耗时 3×8s + 2×2.5s ≈ 29s
     */
    private static final int REFRESH_MAX_ATTEMPTS = 3;
    /** 重试间隔 */
    private static final long REFRESH_RETRY_INTERVAL_MILLIS = 2500;

    private static final String GET_COM_URL = "https://alayn.baidu.com/express/appdetail/get_com?num=";
    private static final String GET_DETAIL_URL = "https://alayn.baidu.com/express/appdetail/get_detail";

    /** 用于解析票据的百度搜索结果页 */
    private static final String SEARCH_URL = "https://www.baidu.com/s?wd=%E6%9F%A5%E5%BF%AB%E9%80%92";

    /**
     * 详情接口只校验cookie中存在非空的BAIDUID，不校验其值（实测伪造值同样放行），
     * 因此固定使用占位值，避免把搜索页的真实cookie带到业务接口上
     */
    private static final String DETAIL_COOKIE = "BAIDUID=0123456789ABCDEF0123456789ABCDEF";

    /** 搜索页快递卡片的数据块标记，形如 &lt;!--s-data:{"clickDetailUrl":...}--&gt; */
    private static final String S_DATA_FLAG = "<!--s-data:";

    /**
     * 不支持直接查询、只能跳官网的快递兜底：code -> 官网查询地址（末尾带 = 或 /，直接拼单号）
     * <p>
     * 正常由搜索页卡片下发的 jumpOfficialList 动态覆盖，这里只是刷新失败/未刷新时的兜底
     */
    private static final Map<String, String> DEFAULT_OFFICIAL_QUERY_URLS = Map.of(
            "shunfeng", "https://www.sf-express.com/chn/sc/waybill/waybill-detail/",
            "jd", "https://www.jdl.com/orderSearch/?waybillCodes="
    );

    private volatile Ticket ticket;
    /** 快递公司code -> 官方查询地址，随票据一起从搜索页卡片刷新 */
    private volatile Map<String, String> officialQueryUrls = DEFAULT_OFFICIAL_QUERY_URLS;

    /**
     * 根据单号识别快递公司
     *
     * @return 快递公司code（如yunda、zhongtong），识别不出返回null
     */
    public String queryCompany(String nu) {
        String url = GET_COM_URL + URLUtil.encode(nu);
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofMillis(TIMEOUT_MILLIS))
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", ALAYN_ACCEPT)
                    .header("Accept-Language", ACCEPT_LANGUAGE)
                    .header("Referer", ALAYN_REFERER)
                    .header("sec-ch-ua", SEC_CH_UA)
                    .header("sec-ch-ua-mobile", SEC_CH_UA_MOBILE)
                    .header("sec-ch-ua-platform", SEC_CH_UA_PLATFORM)
                    .header("Sec-Fetch-Dest", ALAYN_SEC_FETCH_DEST)
                    .header("Sec-Fetch-Mode", ALAYN_SEC_FETCH_MODE)
                    .header("Sec-Fetch-Site", ALAYN_SEC_FETCH_SITE)
                    .GET()
                    .build();
            String body = HttpClientUtil.sendString(request).body();
            ExpressCompanyResp resp = JSONObject.parseObject(body, ExpressCompanyResp.class);
            if (resp == null || !Integer.valueOf(0).equals(resp.getCode()) || resp.getData() == null) {
                DbLog.warn(BusinessModuleEnum.EXPRESS, "识别快递公司失败 nu:{} body:{}",
                        nu, StringUtils.abbreviate(body, 200));
                return null;
            }
            return StringUtils.trimToNull(resp.getData().getCompany());
        } catch (Exception e) {
            DbLog.error(BusinessModuleEnum.EXPRESS, "识别快递公司异常 nu:" + nu, e);
            return null;
        }
    }

    /**
     * 查询物流详情：内存有票据就直接用；没票据或查询失败，刷新票据后重查一次
     * <p>
     * 刷新失败时原样返回刷新前的结果（可能是null），不把「票据问题」伪装成「查不到物流」。
     *
     * @return 接口响应，网络异常或响应无法解析时返回null
     */
    public ExpressDetailResp queryDetail(String nu, String com) {
        Ticket current = this.ticket;
        ExpressDetailResp resp = current == null ? null : requestDetail(nu, com, current);
        if (isSuccess(resp)) {
            return resp;
        }
        if (!refreshTicket()) {
            DbLog.warn(BusinessModuleEnum.EXPRESS, "刷新票据失败，放弃重查 nu:{} 原结果:{}", nu, summarize(resp));
            return resp;
        }
        ExpressDetailResp retried = requestDetail(nu, com, this.ticket);
        if (!isSuccess(retried)) {
            DbLog.warn(BusinessModuleEnum.EXPRESS, "刷新票据后重查仍未成功 nu:{} com:{} 结果:{}",
                    nu, com, summarize(retried));
            return retried == null ? resp : retried;
        }
        return retried;
    }

    /**
     * 从百度搜索结果页重新解析 query_from_srcid 与 tokenV2
     * <p>
     * 不需要cookie：百度这个卡片对匿名用户就开放（和人工打开百度搜索"查快递"一致），
     * 请求头与浏览器一致即可拿到卡片。
     * <p>
     * 百度对同一IP的高频请求会不下发卡片（页面正常返回但里面没有快递卡片），所以这里做了少量重试。
     * synchronized 保证并发查询时只有一个线程去刷新，其余线程等它刷完直接复用结果。
     *
     * @return 是否刷新成功
     */
    public synchronized boolean refreshTicket() {
        for (int attempt = 0; attempt < REFRESH_MAX_ATTEMPTS; attempt++) {
            if (attempt > 0) {
                try {
                    Thread.sleep(REFRESH_RETRY_INTERVAL_MILLIS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
            Card card = requestCard();
            if (card == null) {
                continue;
            }
            String queryFromSrcid = rawQueryParam(card.detailUrl, "query_from_srcid");
            String tokenV2 = rawQueryParam(card.detailUrl, "tokenV2");
            if (StringUtils.isAnyBlank(queryFromSrcid, tokenV2)) {
                DbLog.warn(BusinessModuleEnum.EXPRESS, "刷新快递票据失败：未解析出票据字段 {}",
                        StringUtils.abbreviate(card.detailUrl, 200));
                continue;
            }
            this.ticket = new Ticket(queryFromSrcid, tokenV2);
            this.officialQueryUrls = card.officialQueryUrls;
            DbLog.info(BusinessModuleEnum.EXPRESS, "刷新快递票据成功 query_from_srcid:{} 跳转查询的公司:{} 第{}次尝试",
                    queryFromSrcid, card.officialQueryUrls.keySet(), attempt + 1);
            return true;
        }
        DbLog.warn(BusinessModuleEnum.EXPRESS, "刷新快递票据失败：{}次尝试均未拿到快递卡片", REFRESH_MAX_ATTEMPTS);
        return false;
    }

    /**
     * 该快递公司是否不支持直接查询、需要跳官网，返回官网查询地址（末尾带 = 或 /，直接拼单号即可）
     *
     * @return 跳转地址，支持直接查询时返回null
     */
    public String officialQueryUrl(String com) {
        if (StringUtils.isBlank(com)) {
            return null;
        }
        return officialQueryUrls.get(com.trim().toLowerCase());
    }

    /**
     * 请求百度搜索页并解析快递卡片数据
     *
     * @return 卡片数据，未下发卡片或请求异常返回null
     */
    private Card requestCard() {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(SEARCH_URL))
                    .timeout(Duration.ofMillis(SEARCH_TIMEOUT_MILLIS))
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", ACCEPT)
                    .header("Accept-Language", ACCEPT_LANGUAGE)
                    .header("Cache-Control", "max-age=0")
                    .header("Sec-Fetch-Dest", "document")
                    .header("Sec-Fetch-Mode", "navigate")
                    .header("Sec-Fetch-Site", "none")
                    .header("Sec-Fetch-User", "?1")
                    .header("Upgrade-Insecure-Requests", "1")
                    .header("sec-ch-ua", SEC_CH_UA)
                    .header("sec-ch-ua-mobile", "?0")
                    .header("sec-ch-ua-platform", "\"Windows\"")
                    .GET()
                    .build();
            String html = HttpClientUtil.sendString(request).body();
            JSONObject data = findCardData(html);
            if (data == null) {
                DbLog.warn(BusinessModuleEnum.EXPRESS, "搜索页未下发快递卡片，页面长度:{}", html == null ? 0 : html.length());
                return null;
            }
            String detailUrl = data.getString("clickDetailUrl");
            if (StringUtils.isBlank(detailUrl)) {
                DbLog.warn(BusinessModuleEnum.EXPRESS, "快递卡片未下发clickDetailUrl");
                return null;
            }
            return new Card(detailUrl.replace("&amp;", "&"), parseOfficialQueryUrls(data));
        } catch (Exception e) {
            DbLog.error(BusinessModuleEnum.EXPRESS, "请求百度搜索页异常", e);
            return null;
        }
    }

    /**
     * 从搜索页html中找到快递卡片的数据块（形如 &lt;!--s-data:{...}--&gt;）
     */
    private static JSONObject findCardData(String html) {
        if (StringUtils.isBlank(html)) {
            return null;
        }
        int from = 0;
        while (true) {
            int start = html.indexOf(S_DATA_FLAG, from);
            if (start < 0) {
                return null;
            }
            int jsonStart = start + S_DATA_FLAG.length();
            int jsonEnd = html.indexOf("-->", jsonStart);
            if (jsonEnd < 0) {
                return null;
            }
            from = jsonEnd;
            String json = html.substring(jsonStart, jsonEnd);
            if (!json.contains("\"clickDetailUrl\"")) {
                continue;
            }
            try {
                return JSONObject.parseObject(json);
            } catch (Exception e) {
                DbLog.warn(BusinessModuleEnum.EXPRESS, "解析快递卡片数据失败:{}", e.getMessage());
                return null;
            }
        }
    }

    /**
     * 解析卡片里的 jumpOfficialList：不支持直接查询、只能跳官网的快递公司
     *
     * @return code -> 官方查询地址，兜底项始终保留
     */
    private static Map<String, String> parseOfficialQueryUrls(JSONObject cardData) {
        Map<String, String> urls = new HashMap<>(DEFAULT_OFFICIAL_QUERY_URLS);
        JSONArray list = cardData.getJSONArray("jumpOfficialList");
        if (list == null || list.isEmpty()) {
            return urls;
        }
        for (int i = 0; i < list.size(); i++) {
            JSONObject item = list.getJSONObject(i);
            if (item == null) {
                continue;
            }
            String code = StringUtils.trimToNull(item.getString("com"));
            String jumpUrl = StringUtils.trimToNull(item.getString("jumpQueryUrl"));
            if (code != null && jumpUrl != null) {
                urls.put(code.toLowerCase(), jumpUrl);
            }
        }
        // 兜底项优先，避免卡片下发改动后顺丰链接失效
        urls.putAll(DEFAULT_OFFICIAL_QUERY_URLS);
        return urls;
    }

    private ExpressDetailResp requestDetail(String nu, String com, Ticket ticket) {
        String url = GET_DETAIL_URL
                + "?query_from_srcid=" + ticket.queryFromSrcid
                + "&tokenV2=" + ticket.tokenV2
                + "&appid=4001"
                + "&nu=" + URLUtil.encode(nu)
                + "&com=" + URLUtil.encode(com);
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofMillis(TIMEOUT_MILLIS))
                    .header("User-Agent", USER_AGENT)
                    .header("Cookie", DETAIL_COOKIE)
                    .GET()
                    .build();
            String body = HttpClientUtil.sendString(request).body();
            ExpressDetailResp resp = JSONObject.parseObject(body, ExpressDetailResp.class);
            if (resp == null) {
                DbLog.warn(BusinessModuleEnum.EXPRESS, "查询物流详情返回空 nu:{} body:{}",
                        nu, StringUtils.abbreviate(body, 200));
            }
            return resp;
        } catch (Exception e) {
            DbLog.error(BusinessModuleEnum.EXPRESS, "查询物流详情异常 nu:" + nu, e);
            return null;
        }
    }

    private boolean isSuccess(ExpressDetailResp resp) {
        return resp != null && "0".equals(resp.getStatus());
    }

    /** 日志用的结果摘要 */
    private static String summarize(ExpressDetailResp resp) {
        return resp == null ? "null" : resp.getStatus() + "/" + resp.getMsg();
    }

    /**
     * 取url中参数的原始值（保持原有的URL编码，不解码，避免二次编码）
     */
    private static String rawQueryParam(String url, String name) {
        String flag = name + "=";
        int start = url.indexOf(flag);
        if (start < 0) {
            return null;
        }
        start += flag.length();
        int end = url.indexOf('&', start);
        return end < 0 ? url.substring(start) : url.substring(start, end);
    }

    /**
     * 本地联调：跑一遍「识别快递公司 -> 查询物流详情」
     * <p>
     * 用法：
     * <pre>
     * java com.haruhi.botserver.features.express.service.BaiduExpressService                查默认单号
     * java ...BaiduExpressService 435470336917036                            指定单号
     * java ...BaiduExpressService refresh                                    先单独测一次票据刷新再查
     * java ...BaiduExpressService refresh 435470336917036                    刷新票据并指定单号
     * </pre>
     */
    public static void main(String[] args) {
        boolean refresh = args.length > 0 && "refresh".equalsIgnoreCase(args[0]);
        String nu = args.length > (refresh ? 1 : 0) ? args[refresh ? 1 : 0] : "435470336917036";
        BaiduExpressService service = new BaiduExpressService();

        if (refresh) {
            long start = System.currentTimeMillis();
            boolean success = service.refreshTicket();
            System.out.println("refreshTicket = " + success + "，耗时" + (System.currentTimeMillis() - start) + "ms");
            if (!success) {
                return;
            }
        }

        String com = service.queryCompany(nu);
        System.out.println("queryCompany(" + nu + ") = " + com);
        if (StringUtils.isBlank(com)) {
            System.out.println("未识别到快递公司，结束");
            return;
        }

        ExpressDetailResp resp = service.queryDetail(nu, com);
        if (resp == null) {
            System.out.println("queryDetail 返回 null");
            return;
        }
        System.out.println("status = " + resp.getStatus() + ", msg = " + resp.getMsg());

        List<ExpressDetailResp.ContextItem> context = resp.getData() == null ? null : resp.getData().getContext();
        if (context == null || context.isEmpty()) {
            System.out.println("无物流信息");
            return;
        }
        System.out.println("共 " + context.size() + " 条物流信息：");
        for (int i = 0; i < context.size(); i++) {
            ExpressDetailResp.ContextItem item = context.get(i);
            String time = item.getTime() == null ? ""
                    : DateTimeUtil.dateTimeFormat(item.getTime() * 1000, DateTimeUtil.PatternEnum.yyyyMMddHHmmss);
            System.out.println((i + 1) + ". " + time + " " + item.getDesc());
        }
    }

    /**
     * 接口票据，字段均为URL编码后的原始值
     */
    private record Ticket(String queryFromSrcid, String tokenV2) {

    }

    /**
     * 搜索页快递卡片数据
     *
     * @param detailUrl         详情接口地址，已带 query_from_srcid 与 tokenV2
     * @param officialQueryUrls 只能跳官网查询的快递公司：code -> 官方查询地址
     */
    private record Card(String detailUrl, Map<String, String> officialQueryUrls) {
    }
}
