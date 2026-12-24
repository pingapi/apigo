package cn.crabc.core.app.service.system.crud;

import java.util.Locale;

/**
 * CRUD 模板的方言差异：标识符引号和批量新增语法，分页仍交给现有 SQL 引擎。
 *
 * @author yuqf
 */
public enum CrudDialect {
    MYSQL("`", "`", "MULTI_ROW", "mysql", "mariadb", "tidb", "doris", "starrocks", "tdsql", "oceanbase"),
    CLICKHOUSE("`", "`", "MULTI_ROW", "clickhouse"),
    POSTGRES("\"", "\"", "MULTI_ROW", "postgres", "postgresql", "opengauss", "kingbase", "highgo"),
    DUCKDB("\"", "\"", "MULTI_ROW", "duckdb"),
    ORACLE("\"", "\"", "INSERT_ALL", "oracle"),
    DM("\"", "\"", "INSERT_ALL", "dm", "dameng"),
    SQLSERVER("[", "]", "MULTI_ROW", "sqlserver", "mssql"),
    SYBASE("[", "]", "NONE", "sybase");

    private final String openQuote;
    private final String closeQuote;
    private final String batchMode;
    private final String[] types;

    CrudDialect(String openQuote, String closeQuote, String batchMode, String... types) {
        this.openQuote = openQuote;
        this.closeQuote = closeQuote;
        this.batchMode = batchMode;
        this.types = types;
    }

    public static CrudDialect of(String datasourceType) {
        if (datasourceType == null) {
            return null;
        }
        String type = datasourceType.trim().toLowerCase(Locale.ROOT);
        for (CrudDialect dialect : values()) {
            for (String candidate : dialect.types) {
                if (candidate.equals(type)) {
                    return dialect;
                }
            }
        }
        return null;
    }

    public boolean supportsBatchAdd() {
        return !"NONE".equals(batchMode);
    }

    public String batchMode() {
        return batchMode;
    }

    /** 标识符闭合符按方言双写转义，避免表名或列名截断 SQL。 */
    public String quote(String identifier) {
        return openQuote + identifier.replace(closeQuote, closeQuote + closeQuote) + closeQuote;
    }
}
