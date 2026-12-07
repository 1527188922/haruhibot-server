package com.haruhi.botserver.shared.util;

import org.apache.commons.lang3.StringUtils;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

public class CommandUtil {

    public static MatchResult eq(String input, String command) {
        return eq(input, command.split("\\|"));
    }

    public static MatchResult eq(String input, String ...command) {
        for (String s : command) {
            if (s.equalsIgnoreCase(input)) {
                return MatchResult.matched();
            }
        }
        return MatchResult.unmatched();
    }

    public static MatchResult<List<String>> prefixArgs(String input, String cmdPrefix) {
        return prefixArgs(input, cmdPrefix.split("\\|"));
    }

    public static MatchResult<List<String>> prefixArgs(String input, String ...cmdPrefix) {
        if (StringUtils.isBlank(input) || cmdPrefix == null) {
            return MatchResult.unmatched();
        }
        for (String c : Arrays.stream(cmdPrefix).filter(StringUtils::isNotBlank).toList()) {
            if (StringUtils.startsWithIgnoreCase(input, c)) {
                String trim = input.replaceFirst("(?i:" + Pattern.quote(c) + ")", "").trim();
                if (StringUtils.isBlank(trim)) {
                    return MatchResult.matched(Collections.emptyList());
                }
                String[] split = trim.split(" ");
                return MatchResult.matched(Arrays.stream(split).filter(StringUtils::isNotBlank).toList());
            }
        }
        return MatchResult.unmatched();
    }

    public static void main(String[] args) {
        MatchResult<List<String>> listMatchResult = prefixArgs("jm 13  123", "jm");
        String args1 = listMatchResult.getArg(0);
    }
}
