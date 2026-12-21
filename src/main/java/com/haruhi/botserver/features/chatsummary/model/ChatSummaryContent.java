package com.haruhi.botserver.features.chatsummary.model;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 聊天总结的落库与渲染快照。
 * <p>
 * 同时用于 JSON 解析后的结果和缓存反序列化：姓名、成员、统计都以快照形式保存，
 * 后续重新渲染图片不依赖当时的群名片或聊天记录。
 */
@Data
public class ChatSummaryContent {

    private String groupName;
    private String summaryDate;
    private String generatedAt;
    private String title;
    private String verdict;
    private SummaryStats stats = new SummaryStats();
    private List<Topic> topics = new ArrayList<>();
    private List<Moment> moments = new ArrayList<>();
    private List<Person> people = new ArrayList<>();
    private List<String> keywords = new ArrayList<>();

    @Data
    public static class SummaryStats {
        private int total;
        private int activeUsers;
        private MemberRef topSpeaker;
        private String peakHour;
        private List<HourBar> hourly = new ArrayList<>();
    }

    @Data
    public static class MemberRef {
        private Long userId;
        private String name;
    }

    @Data
    public static class HourBar {
        private int hour;
        private int count;
        private int heightPercent;
        private boolean peak;
    }

    @Data
    public static class Topic {
        private String title;
        private String summary;
        private List<MemberRef> members = new ArrayList<>();
    }

    @Data
    public static class Moment {
        private Long userId;
        private String name;
        private String quote;
        private String comment;
    }

    @Data
    public static class Person {
        private Long userId;
        private String name;
        private String label;
        private String reason;
    }
}
