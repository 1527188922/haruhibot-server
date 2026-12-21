package com.haruhi.botserver.shared.util;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Slf4j
public class DateTimeUtil {
    private DateTimeUtil(){}

    public static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    public static final DateTimeFormatter DATE_KEY_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd");
    public static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    public static final DateTimeFormatter MINUTE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    public static final DateTimeFormatter RECORD_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    @AllArgsConstructor
    @Getter
    public enum PatternEnum {
        yyyyMMddHHmmssSSS("yyyy-MM-dd HH:mm:ss.SSS"),
        yyyyMMddHHmmss("yyyy-MM-dd HH:mm:ss"),
        yyyyMMddHHmmss2("yyyyMMdd_HHmmss"),
        yyyyMMddHHmm("yyyy-MM-dd HH:mm"),
        yyyyMMddHH("yyyy-MM-dd HH"),
        yyyyMMdd("yyyy-MM-dd"),
        yyyyMM("yyyy-MM"),
        yyyy("yyyy");

        private final String pattern;
    }

    /**
     * 两个Date对象是否为同一天
     * @param var1
     * @param var2
     * @return
     */
    public static boolean isSameDay(Date var1, Date var2){
        Calendar cal1 = Calendar.getInstance();
        Calendar cal2 = Calendar.getInstance();
        cal1.setTime(var1);
        cal2.setTime(var2);
        return cal1.get(Calendar.YEAR) == cal2.get(Calendar.YEAR) &&
               cal1.get(Calendar.DAY_OF_YEAR) == cal2.get(Calendar.DAY_OF_YEAR);
    }

    /**
     * 基于某个时间添加分
     * @param date
     * @param minute
     * @return
     */
    public static Date addMinute(Date date,int minute){
        Calendar instance = Calendar.getInstance();
        instance.setTime(date);
        instance.add(Calendar.MINUTE, minute);
        return instance.getTime();
    }

    /**
     * 基于某个时间添加时
     * @param date
     * @param hour
     * @return
     */
    public static Date addHour(Date date,int hour){
        Calendar instance = Calendar.getInstance();
        instance.setTime(date);
        instance.add(Calendar.HOUR, hour);
        return instance.getTime();
    }

    /**
     * 基于某个时间添加天
     * @param date
     * @param day
     * @return
     */
    public static Date addDay(Date date,int day){
        Calendar instance = Calendar.getInstance();
        instance.setTime(date);
        instance.add(Calendar.DATE, day);
        return instance.getTime();
    }

    /**
     * 对某个时间进行格式化
     * 再获取Date对象
     * @return
     */
    public static Date formatToDate(Date date, PatternEnum patternEnum){
        SimpleDateFormat df = new SimpleDateFormat(patternEnum.pattern);
        String time = df.format(date);
        try {
            return df.parse(time);
        } catch (ParseException e) {
            log.error("转Date对象异常",e);
            return null;
        }
    }
    public static String dateTimeFormat(Date date, PatternEnum patternEnum){
        SimpleDateFormat df = new SimpleDateFormat(patternEnum.pattern);
        return df.format(date);
    }
    public static String dateTimeFormat(long timestamp, PatternEnum patternEnum){
        return dateTimeFormat(new Date(timestamp), patternEnum);
    }

    public static Date parseDate(String dateStr,PatternEnum patternEnum){
        return parseDate(dateStr,patternEnum.pattern);
    }

    public static Date parseDate(String dateStr,String pattern){
        SimpleDateFormat df = new SimpleDateFormat(pattern);
        try {
            return df.parse(dateStr);
        } catch (ParseException e) {
            log.error("字符串时间转Date对象异常,date:{},format:{}",dateStr,pattern,e);
            return null;
        }
    }

    public static Date getStartOfDay(Date date) {
        Calendar calendar = Calendar.getInstance();
        calendar.setTime(date);

        calendar.set(Calendar.HOUR_OF_DAY, 0);
        calendar.set(Calendar.MINUTE, 0);
        calendar.set(Calendar.SECOND, 0);
        calendar.set(Calendar.MILLISECOND, 0);
        return calendar.getTime();
    }

    public static Date getEndOfDay(Date date) {
        Calendar calendar = Calendar.getInstance();
        calendar.setTime(date);

        calendar.set(Calendar.HOUR_OF_DAY, 23);
        calendar.set(Calendar.MINUTE, 59);
        calendar.set(Calendar.SECOND, 59);
        calendar.set(Calendar.MILLISECOND, 999);

        return calendar.getTime();
    }

    /**
     * 将时长格式化为「x天x小时x分x秒x毫秒」，为 0 的部分不输出
     */
    public static String formatDuration(long duration, TimeUnit unit) {
        long totalMillis = TimeUnit.MILLISECONDS.convert(duration, unit);

        long days = totalMillis / TimeUnit.DAYS.toMillis(1);
        long remaining = totalMillis % TimeUnit.DAYS.toMillis(1);

        long hours = remaining / TimeUnit.HOURS.toMillis(1);
        remaining %= TimeUnit.HOURS.toMillis(1);

        long minutes = remaining / TimeUnit.MINUTES.toMillis(1);
        remaining %= TimeUnit.MINUTES.toMillis(1);

        long seconds = remaining / TimeUnit.SECONDS.toMillis(1);
        long millis = remaining % TimeUnit.SECONDS.toMillis(1);

        List<String> parts = new ArrayList<>();
        addIfPositive(parts, days, "天");
        addIfPositive(parts, hours, "小时");
        addIfPositive(parts, minutes, "分");
        addIfPositive(parts, seconds, "秒");
        addIfPositive(parts, millis, "毫秒");

        if (parts.isEmpty()) {
            parts.add("0毫秒");
        }
        return String.join("", parts);
    }

    private static void addIfPositive(List<String> parts, long value, String unit) {
        if (value > 0) {
            parts.add(value + unit);
        }
    }
}
