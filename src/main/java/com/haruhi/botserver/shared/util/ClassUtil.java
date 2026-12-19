package com.haruhi.botserver.shared.util;

import com.baomidou.mybatisplus.annotation.TableName;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;

/**
 * 类扫描/反射相关工具。
 */
public final class ClassUtil {

    private ClassUtil() {
    }

    public static Class<?> findEntityClassByTableName(String tableName, String pkgName) throws ClassNotFoundException {
        pkgName = StringUtils.isBlank(pkgName) ? "com.haruhi.botserver" : pkgName;
        // 使用类路径扫描工具查找所有带有@TableName注解的类
        // 这里以Spring为例，实际可能需要调整
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(TableName.class));

        for (BeanDefinition bd : scanner.findCandidateComponents(pkgName)) {
            Class<?> clazz = Class.forName(bd.getBeanClassName());
            TableName annotation = clazz.getAnnotation(TableName.class);
            if (annotation.value().equalsIgnoreCase(tableName)) {
                return clazz;
            }
        }
        return null;
    }
}
