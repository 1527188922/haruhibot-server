package com.haruhi.botserver.shared.util;

import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.URI;
import java.net.URL;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 网络/公网IP相关工具。
 */
@Slf4j
public final class NetworkUtil {

    private static final List<String> IP_API_LIST = List.of(
            "https://icanhazip.com",
            "http://myip.ipip.net",
            "https://api.ipify.org");

    private NetworkUtil() {
    }

    // 方法2
    public static String getNowIP2() throws IOException {
        String ip = null;
        BufferedReader br = null;
        try {
            URL url = new URL("https://v6r.ipip.net/?format=callback");
            br = new BufferedReader(new InputStreamReader(url.openStream()));
            String s = "";
            StringBuffer sb = new StringBuffer("");
            String webContent = "";
            while ((s = br.readLine()) != null) {
                sb.append(s + "\r\n");
            }
            webContent = sb.toString();
            int start = webContent.indexOf("(") + 2;
            int end = webContent.indexOf(")") - 1;
            webContent = webContent.substring(start, end);
            ip = webContent;
        } finally {
            if (br != null)
                br.close();
        }
        return ip;
    }

    // 方法4
    public static String getNowIP4() throws IOException {
        String ip = null;
        String objWebURL = "https://bajiu.cn/ip/";
        BufferedReader br = null;
        try {
            URL url = new URL(objWebURL);
            br = new BufferedReader(new InputStreamReader(url.openStream()));
            String s = "";
            while ((s = br.readLine()) != null) {
                if (s.indexOf("互联网IP") != -1) {
                    ip = s.substring(s.indexOf("'") + 1, s.lastIndexOf("'"));
                    break;
                }
            }
        } finally {
            if (br != null)
                br.close();
        }
        return ip;
    }

    /**
     * 获取服务器公网IP
     * @return
     */
    public static String getPublicIp() {
        try (HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()) {
            for (int i = 0; i < IP_API_LIST.size(); i++) {
                String api = IP_API_LIST.get(i);
                String nextApi = i + 1 < IP_API_LIST.size() ? IP_API_LIST.get(i + 1) : null;
                try {
                    HttpRequest request = HttpRequest.newBuilder()
                            .uri(URI.create(api))
                            .timeout(Duration.ofSeconds(5))
                            .GET()
                            .build();

                    HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
                    String body;
                    if (response.statusCode() == 200 && StringUtils.isNotBlank((body = response.body()))) {
                        return match(body.trim());
                    }
                } catch (Exception e) {
                    if (nextApi == null) {
                        log.error("通过【{}】获取公网ip失败，所有地址失败", api, e);
                    } else {
                        log.error("通过【{}】获取公网ip失败，接下来尝试【{}】", api, nextApi, e);
                    }
                }
            }
        }
        return null;
    }

    private static String match(String input) throws UnknownHostException {
        List<String> ipList = new ArrayList<>();
        String ipv4Regex =
                "\\b((25[0-5]|2[0-4]\\d|[01]?\\d\\d?)\\.){3}(25[0-5]|2[0-4]\\d|[01]?\\d\\d?)\\b";
        Pattern ipv4Pattern = Pattern.compile(ipv4Regex);
        Matcher matcher = ipv4Pattern.matcher(input);
        while (matcher.find()) {
            ipList.add(matcher.group());
        }
        if (ipList.isEmpty()) {
            return null;
        }
        for (String ip : ipList) {
            InetAddress byName = InetAddress.getByName(ip);
            if (!byName.isSiteLocalAddress()) {
                return ip;
            }
        }
        return null;
    }
}
