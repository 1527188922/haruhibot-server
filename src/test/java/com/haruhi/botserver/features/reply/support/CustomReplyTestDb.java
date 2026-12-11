package com.haruhi.botserver.features.reply.support;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.haruhi.botserver.features.reply.persistence.mapper.CustomReplySqliteMapper;
import com.haruhi.botserver.features.reply.service.CustomReplySqliteServiceImpl;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.sql.SQLException;

/**
 * 自定义回复测试用的内存 SQLite 环境。
 * <p>
 * 两个测试类都要"真实 Mapper + 真实表 + 真实 XML"，抽出来避免各写一份 DDL 漂移。
 * 注意 XML 必须显式加载：{@code addMapper} 只找与接口同包的同名 XML，
 * 本项目的 mapper XML 统一放在 {@code mapper/features/...} 下，靠 Spring 的 mapper-locations 扫的。
 */
public final class CustomReplyTestDb {

    private static final String MAPPER_XML = "mapper/features/reply/CustomReplySqliteMapper.xml";

    /**
     * 必须与 SqliteDatabaseInitMapper.xml 的 createCustomReply 完全一致
     */
    private static final String TABLE_DDL = "CREATE TABLE t_custom_reply ("
            + "`id` INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT, `regex` TEXT NOT NULL, `reply` TEXT,"
            + "`deleted` INTEGER NOT NULL DEFAULT 0, `is_text` INTEGER NOT NULL DEFAULT 1,"
            + "`relative_path` TEXT, `cq_type` TEXT, `url` TEXT, `group_ids` TEXT, `message_type` TEXT,"
            + "`at_bot_mode` TEXT NOT NULL DEFAULT 'required')";

    private CustomReplyTestDb() {
    }

    public static SqlSession openSession() {
        MybatisConfiguration config = new MybatisConfiguration();
        config.setEnvironment(new Environment("test", new JdbcTransactionFactory(),
                new UnpooledDataSource("org.sqlite.JDBC", "jdbc:sqlite::memory:", null)));
        config.addMapper(CustomReplySqliteMapper.class);
        loadMapperXml(config);

        MybatisPlusInterceptor pagination = new MybatisPlusInterceptor();
        pagination.addInnerInterceptor(new PaginationInnerInterceptor(DbType.SQLITE));
        config.addInterceptor(pagination);

        SqlSession session = new MybatisSqlSessionFactoryBuilder().build(config).openSession(true);
        try (var statement = session.getConnection().createStatement()) {
            statement.execute(TABLE_DDL);
        } catch (SQLException e) {
            session.close();
            throw new IllegalStateException("建表失败", e);
        }
        return session;
    }

    /**
     * 造一个挂上真实 Mapper 的 Service（不启 Spring 容器）
     */
    public static CustomReplySqliteServiceImpl newService(SqlSession session) {
        CustomReplySqliteServiceImpl service = new CustomReplySqliteServiceImpl();
        try {
            Field field = ServiceImpl.class.getDeclaredField("baseMapper");
            field.setAccessible(true);
            field.set(service, session.getMapper(CustomReplySqliteMapper.class));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("注入 baseMapper 失败", e);
        }
        return service;
    }

    private static void loadMapperXml(MybatisConfiguration config) {
        try (InputStream in = Resources.getResourceAsStream(MAPPER_XML)) {
            if (in == null) {
                throw new IllegalStateException("找不到 mapper XML：" + MAPPER_XML);
            }
            new XMLMapperBuilder(in, config, MAPPER_XML, config.getSqlFragments()).parse();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
