package com.haruhi.botserver.shared.util;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.lang.reflect.Array;
import java.util.List;
import java.util.Objects;

@Data
@AllArgsConstructor
@NoArgsConstructor
public class MatchResult<T> {
    
    private boolean matched;
    private String msg;
    private T data;

    public static <T> MatchResult<T> unmatched(){
        return new MatchResult<>(false,null,null);
    }
    public static <T> MatchResult<T> unmatched(String msg,T data){
        return new MatchResult<>(false,msg,data);
    }
    public static <T> MatchResult<T> unmatched(T data){
        return new MatchResult<>(false,null,data);
    }

    public static <T> MatchResult<T> matched(){
        return new MatchResult<>(true,null,null);
    }
    public static <T> MatchResult<T> matched(String msg,T data){
        return new MatchResult<>(true,msg,data);
    }
    public static <T> MatchResult<T> matched(T data){
        return new MatchResult<>(true, null, data);
    }

    /**
     * 未命中，但带一条可直接回给用户的提示语。
     * 用于"正则匹配上了、参数不合法"这类场景，例如错误的页码、非法的uid。
     * <p>
     * 不命名为 {@code unmatched(String)} 是因为它和已有的 {@code unmatched(T data)}
     * 在 {@code T = String} 时会产生重载歧义。
     *
     * @param msg 提示语，例如"错误的参数[x]，请输入整数"
     */
    public static <T> MatchResult<T> fail(String msg){
        return new MatchResult<>(false, msg, null);
    }


    // ---------- getArg 相关 ----------

    /**
     * 兼容旧用法：取第 index 个参数，返回字符串。
     * data 不是 List/数组时退化为 data.toString()，与原行为一致。
     * 取不到时返回 {@code null}。
     */
    public String getArg(int index) {
        if (data == null) {
            return null;
        }
        if (!(data instanceof List<?>) && !data.getClass().isArray()) {
            return data.toString();
        }
        return getArg(String.class, index);
    }

    /**
     * 取第 index 个参数，取不到时返回 {@code defaultValue}。
     * <p>
     * 取值语义与 {@link #getArg(int)} 完全一致，只是多一层兜底：
     * <pre>{@code
     * r.getArg(0);          // 没给参数 -> null
     * r.getArg(0, "1");     // 没给参数 -> "1"
     * }</pre>
     * 注意兜底只针对"参数不存在"（不含标量 data 的 toString 兜底，那是旧方法的历史行为），
     * 不会把用户明确给出的空串当成缺失——空串是"有值"，只是值为空。
     *
     * @param index        参数下标，从 0 开始
     * @param defaultValue 取不到时的返回值，可为 null
     */
    public String getArg(int index, String defaultValue) {
        String value = getArg(index);
        return value != null ? value : defaultValue;
    }

    /**
     * 取第 index 个参数并转换为目标类型。
     * <p>
     * 只支持<b>单级下标</b>：参数就是一个一维列表/数组，多级结构请先在调用方拆开。
     * <pre>{@code
     * MatchResult<List<String>> r = CommandUtil.matchCommand(text, spec);
     * Integer page = r.getArg(Integer.class, 0);
     * }</pre>
     * 两点约定，与"取不到就返回默认值"的直觉对齐：
     * <ul>
     *     <li>参数不存在（data 为空、下标越界、下标为负、data 不是 List/数组）返回 {@code null}；</li>
     *     <li>参数存在但<b>无法转换</b>为目标类型时抛 {@link IllegalArgumentException}，
     *         不返回 null。早期版本在这里吞掉 {@code NumberFormatException} 返回 null，
     *         结果是"用户输错了"和"用户没输"在 handler 里长得一模一样，
     *         只能靠 {@code == null} 同时兜住两种完全不同的情况。</li>
     * </ul>
     *
     * @param type  期望返回的类型
     * @param index 参数下标，从 0 开始
     * @return 转换后的值，参数不存在时 null
     * @throws IllegalArgumentException 参数存在但无法转换为 type
     */
    public <R> R getArg(Class<R> type, int index) {
        Objects.requireNonNull(type, "type 不能为 null");
        Object elem = getElem(data, index);
        return elem == null ? null : convert(elem, type);
    }

    /**
     * 取第 index 个参数并转换为目标类型，取不到时返回 {@code defaultValue}。
     * <p>
     * 与 {@link #getArg(Class, int)} 的唯一区别是兜底：参数不存在时不再返回 null。
     * <b>类型转换失败仍然抛异常</b>——默认值只补"没给"，不修"给错了"，
     * 否则用户把群号打成 abc 也会被静默当成当前群处理。
     * <pre>{@code
     * Long groupId = r.getArg(Long.class, 0, message.getGroupId());
     * }</pre>
     * 默认值类型必须与 {@code type} 一致：{@code getArg(Long.class, 0, 0)} 是编译错误，
     * 要写 {@code 0L}。这是好事——它挡住了"默认值悄悄走别的重载"这种静默错配。
     *
     * @param type         期望返回的类型
     * @param index        参数下标，从 0 开始
     * @param defaultValue 参数不存在时的返回值，可为 null
     * @return 转换后的值，或 defaultValue
     * @throws IllegalArgumentException 参数存在但无法转换为 type
     */
    public <R> R getArg(Class<R> type, int index, R defaultValue) {
        Objects.requireNonNull(type, "type 不能为 null");
        Object elem = getElem(data, index);
        return elem == null ? defaultValue : convert(elem, type);
    }

    /**
     * 单级取值：越界、下标为负、data 不是 List/数组时一律返回 null。
     * <p>
     * 非容器返回 null 而不是"把 data 本身当第 0 个参数"，因为后者会让
     * {@code getArg(Integer.class, 3)} 在一条标量 data 上莫名成功。
     */
    private static Object getElem(Object obj, int index) {
        if (obj == null || index < 0) {
            return null;
        }
        if (obj instanceof List<?> list) {
            return index < list.size() ? list.get(index) : null;
        }
        if (obj.getClass().isArray()) {
            return index < Array.getLength(obj) ? Array.get(obj, index) : null;
        }
        return null;
    }

    /**
     * 将对象转成目标类型，失败时抛 {@link IllegalArgumentException}。
     * <p>
     * 失败文案里带上原值和目标类型：handler 日志若只剩 JDK 的
     * {@code For input string: "abc"}，排查时分不清是哪条命令的哪个参数。
     *
     * @throws IllegalArgumentException 无法转换
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static <R> R convert(Object obj, Class<R> type) {
        if (obj == null) {
            return null;
        }
        // 类型已匹配，直接强转
        if (type.isInstance(obj)) {
            return (R) obj;
        }
        // Number 之间互转，避免走字符串解析
        if (obj instanceof Number n && isNumericType(type)) {
            if (type == Integer.class || type == int.class) return (R) Integer.valueOf(n.intValue());
            if (type == Long.class || type == long.class)       return (R) Long.valueOf(n.longValue());
            if (type == Double.class || type == double.class)   return (R) Double.valueOf(n.doubleValue());
            if (type == Float.class || type == float.class)     return (R) Float.valueOf(n.floatValue());
            if (type == Short.class || type == short.class)     return (R) Short.valueOf(n.shortValue());
            if (type == Byte.class || type == byte.class)       return (R) Byte.valueOf(n.byteValue());
        }
        // 其余按字符串解析
        String str = obj.toString().trim();
        if (type == String.class) return (R) str;
        if (isNumericType(type)) {
            try {
                if (type == Integer.class || type == int.class)   return (R) Integer.valueOf(str);
                if (type == Long.class || type == long.class)      return (R) Long.valueOf(str);
                if (type == Double.class || type == double.class)  return (R) Double.valueOf(str);
                if (type == Float.class || type == float.class)    return (R) Float.valueOf(str);
                if (type == Short.class || type == short.class)    return (R) Short.valueOf(str);
                if (type == Byte.class || type == byte.class)      return (R) Byte.valueOf(str);
            } catch (NumberFormatException e) {
                // 不吞异常，只补上下文后重新抛出：调用方仍能拿到 NumberFormatException 的 cause
                throw new IllegalArgumentException(
                        "参数值[" + str + "]无法转换为 " + type.getSimpleName(), e);
            }
        }
        if (type == Boolean.class || type == boolean.class) {
            // 严格解析，避免 "abc" 被误判成 false
            if ("true".equalsIgnoreCase(str))  return (R) Boolean.TRUE;
            if ("false".equalsIgnoreCase(str)) return (R) Boolean.FALSE;
            throw new IllegalArgumentException("参数值[" + str + "]无法转换为 Boolean");
        }
        if (type == Character.class || type == char.class) {
            if (str.isEmpty()) {
                throw new IllegalArgumentException("参数值为空，无法转换为 Character");
            }
            return (R) Character.valueOf(str.charAt(0));
        }
        if (type.isEnum()) {
            try {
                return (R) Enum.valueOf((Class<? extends Enum>) type, str);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(
                        "参数值[" + str + "]不是合法的 " + type.getSimpleName(), e);
            }
        }
        throw new IllegalArgumentException(
                "不支持把参数值[" + str + "]转换为 " + type.getSimpleName());
    }

    private static boolean isNumericType(Class<?> type) {
        return type == Integer.class || type == int.class
                || type == Long.class    || type == long.class
                || type == Double.class  || type == double.class
                || type == Float.class   || type == float.class
                || type == Short.class   || type == short.class
                || type == Byte.class    || type == byte.class;
    }

}
