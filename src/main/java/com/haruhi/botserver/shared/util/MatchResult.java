package com.haruhi.botserver.shared.util;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.lang.reflect.Array;
import java.util.List;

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


    // ---------- getArgs 相关 ----------

    /**
     * 兼容旧用法：取第 index 个参数，返回字符串。
     * data 不是 List/数组时退化为 data.toString()，与原行为一致。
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
     * 取参数并转换为目标类型。
     * <p>
     * 支持多级下标，每一级可以是 {@link List} 或数组：
     * <pre>
     *   getArg(Integer.class, 0)        // 等价于 list.get(0) 并转 Integer
     *   getArg(String.class, 0, 1)      // list.get(0).get(1) / array[0][1]
     *   getArg(Integer.class)           // 不传下标，直接对 data 做类型转换
     * </pre>
     * 任意一级越界、类型不可转换时返回 {@code null}。
     *
     * @param type    期望返回的类型
     * @param indexes 多级下标，可空
     * @return 转换后的值，失败时 null
     */
    public <R> R getArg(Class<R> type, int... indexes) {
        if (type == null) {
            return null;
        }
        Object cur = data;
        if (indexes != null) {
            for (int index : indexes) {
                cur = getByIndex(cur, index);
                if (cur == null) {
                    return null;
                }
            }
        }
        return convert(cur, type);
    }

    /** 按索引取 List / 数组中的元素，越界或非容器返回 null。 */
    private static Object getByIndex(Object obj, int index) {
        if (obj == null) {
            return null;
        }
        if (obj instanceof List<?> list) {
            return (index >= 0 && index < list.size()) ? list.get(index) : null;
        }
        if (obj.getClass().isArray()) {
            int len = Array.getLength(obj);
            return (index >= 0 && index < len) ? Array.get(obj, index) : null;
        }
        return null;
    }

    /** 将对象转成目标类型，失败返回 null。 */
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
        if (type == Integer.class || type == int.class)   return (R) Integer.valueOf(str);
        if (type == Long.class || type == long.class)      return (R) Long.valueOf(str);
        if (type == Double.class || type == double.class)  return (R) Double.valueOf(str);
        if (type == Float.class || type == float.class)    return (R) Float.valueOf(str);
        if (type == Short.class || type == short.class)    return (R) Short.valueOf(str);
        if (type == Byte.class || type == byte.class)      return (R) Byte.valueOf(str);
        if (type == Boolean.class || type == boolean.class) {
            // 严格解析，避免 "abc" 被误判成 false
            if ("true".equalsIgnoreCase(str))  return (R) Boolean.TRUE;
            if ("false".equalsIgnoreCase(str)) return (R) Boolean.FALSE;
            return null;
        }
        if (type == Character.class || type == char.class) {
            return (R) Character.valueOf(str.charAt(0));
        }
        if (type.isEnum()) {
            return (R) Enum.valueOf((Class<? extends Enum>) type, str);
        }
        return null;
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
