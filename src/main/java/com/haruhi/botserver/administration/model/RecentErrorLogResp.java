package com.haruhi.botserver.administration.model;

import com.haruhi.botserver.administration.persistence.entity.SystemLogSqlite;
import lombok.Data;

import java.util.List;

@Data
public class RecentErrorLogResp {

    private long total;
    private List<SystemLogSqlite> records;
}
