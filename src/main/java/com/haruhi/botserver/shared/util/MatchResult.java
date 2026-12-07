package com.haruhi.botserver.shared.util;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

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

}
