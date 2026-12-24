package cn.crabc.core.app.service.system.crud;

import cn.crabc.core.app.enums.CrudModule;
import cn.crabc.core.spi.bean.Column;

import java.sql.Types;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 按模块把表元数据渲染为现有 SQL 引擎可执行的脚本和参数定义。
 * <p>
 * 表名、列名只来自服务端元数据；值一律使用 #{} 绑定，标识符统一加方言引号。
 *
 * @author yuqf
 */
public final class CrudSqlRenderer {

    /** 平台执行参数和分页/批量参数占用名，字段撞名时换用清洗后的原列名。 */
    private static final Set<String> RESERVED = Set.of(
            "pageNum", "pageSize", "list", "ids", "queryEngine", "transactionEnabled", "scriptTimeoutSeconds");
    private static final Set<Integer> NON_FILTER_TYPES = Set.of(
            Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY, Types.BLOB,
            Types.CLOB, Types.NCLOB, Types.LONGVARCHAR, Types.LONGNVARCHAR, Types.SQLXML,
            Types.ARRAY, Types.STRUCT, Types.OTHER, Types.DISTINCT);
    private static final String[] LOB_HINTS = {
            "BLOB", "CLOB", "BINARY", "BYTEA", "JSON", "XML", "GEOMETRY", "GEOGRAPHY", "IMAGE"
    };

    private CrudSqlRenderer() {
    }

    public record TableInput(String tableName, String comment, String tableType, List<Column> columns) {
    }

    public record ParamDef(String paramName, String columnName, String paramModel, String required,
                           String operation, String paramType, String defaultValue, String example,
                           String paramDesc) {
    }

    public static final class Rendered {
        public final String moduleCode;
        public final String moduleName;
        public final String category;
        public final String apiMethod;
        public final String action;
        public final String sqlScript;
        public final Integer pageSetup;
        public final String resultType;
        public final List<ParamDef> requestParams;
        public final List<ParamDef> responseParams;
        public final boolean eligible;
        public final String skipReason;

        Rendered(CrudModule module, String sqlScript, Integer pageSetup, String resultType,
                 List<ParamDef> requestParams, List<ParamDef> responseParams, String skipReason) {
            this.moduleCode = module.getCode();
            this.moduleName = module.getLabel();
            this.category = module.getCategory();
            this.apiMethod = module.getMethod();
            this.action = module.getAction();
            this.sqlScript = sqlScript;
            this.pageSetup = pageSetup;
            this.resultType = resultType;
            this.requestParams = requestParams;
            this.responseParams = responseParams;
            this.eligible = skipReason == null;
            this.skipReason = skipReason;
        }
    }

    public static Rendered render(CrudModule module, CrudDialect dialect, String schema, TableInput table) {
        List<Column> columns = table.columns() == null ? List.of() : table.columns();
        List<ParamDef> noParams = List.of();
        if (columns.isEmpty()) {
            return new Rendered(module, null, 0, null, noParams, noParams, "表中没有可用字段");
        }

        // 参数名在整张表内固定，四种查询和五种写入对同一列使用同一个名字
        Set<String> used = new HashSet<>(RESERVED);
        Map<String, String> aliasByColumn = new LinkedHashMap<>();
        for (Column column : columns) {
            aliasByColumn.put(column.getColumnName(), uniqueAlias(column.getColumnName(), used));
        }

        List<Column> primaryKeys = columns.stream()
                .filter(c -> c.getPrimaryKeySeq() != null)
                .sorted(Comparator.comparingInt(c -> c.getPrimaryKeySeq() == null ? Integer.MAX_VALUE : c.getPrimaryKeySeq()))
                .toList();
        List<Column> insertable = columns.stream()
                .filter(c -> !isAutoIncrement(c) && !isGenerated(c)).toList();
        // 批量插入固定列，附加列会让数据库默认值失效；只带必填列，可选/默认列交给数据库
        List<Column> batchColumns = insertable.stream().filter(CrudSqlRenderer::isRequiredOnAdd).toList();
        List<Column> updatable = insertable.stream()
                .filter(c -> c.getPrimaryKeySeq() == null).toList();
        List<Column> filterable = columns.stream().filter(CrudSqlRenderer::isFilterable).toList();
        boolean view = isView(table.tableType());

        if (module.write() && view) {
            return skipped(module, "视图仅支持查询");
        }
        if (module.write() && dialect == null) {
            return skipped(module, "当前数据源类型暂不支持生成写入接口");
        }
        String unsupported = switch (module) {
            case DETAIL, DELETE -> primaryKeys.isEmpty() ? "表没有主键" : null;
            case ADD -> insertable.isEmpty() ? "表没有可插入字段" : null;
            case UPDATE -> primaryKeys.isEmpty() ? "表没有主键"
                    : updatable.isEmpty() ? "表没有可更新字段" : null;
            case BATCH_DELETE -> primaryKeys.isEmpty() ? "表没有主键"
                    : primaryKeys.size() > 1 ? "复合主键不支持批量删除" : null;
            case BATCH_ADD -> !dialect.supportsBatchAdd() ? "当前数据源不支持批量新增"
                    : batchColumns.isEmpty() ? "表没有必填列，无法批量新增" : null;
            default -> null;
        };
        if (unsupported != null) {
            return skipped(module, unsupported);
        }

        // 无主键的 PAGE/CONDITION 仍允许条件查询，只是不排序
        String selectList = selectList(dialect, columns, aliasByColumn);
        String from = "FROM " + qualifiedTable(dialect, schema, table.tableName());
        String orderBy = orderBy(dialect, primaryKeys);
        return switch (module) {
            case PAGE -> {
                String sql = selectList + "\n" + from + "\n" + optionalWhere(dialect, filterable, aliasByColumn) + orderBy;
                List<ParamDef> req = new ArrayList<>();
                req.add(new ParamDef("pageNum", null, "request", "Y", "=", "Int", null, null, "页码，从1开始"));
                req.add(new ParamDef("pageSize", null, "request", "Y", "=", "Int", null, null, "每页条数"));
                addQueryParams(req, filterable, aliasByColumn);
                yield new Rendered(module, sql.strip(), 1, "array", req, responseParams(columns, aliasByColumn), null);
            }
            case LIST -> {
                String sql = selectList + "\n" + from + orderBy;
                yield new Rendered(module, sql.strip(), 0, "array", noParams, responseParams(columns, aliasByColumn), null);
            }
            case CONDITION -> {
                String sql = selectList + "\n" + from + "\n" + optionalWhere(dialect, filterable, aliasByColumn) + orderBy;
                List<ParamDef> req = new ArrayList<>();
                addQueryParams(req, filterable, aliasByColumn);
                yield new Rendered(module, sql.strip(), 0, "array", req, responseParams(columns, aliasByColumn), null);
            }
            case DETAIL -> {
                String sql = selectList + "\n" + from + "\n" + primaryWhere(dialect, primaryKeys, aliasByColumn);
                List<ParamDef> req = new ArrayList<>();
                for (Column pk : primaryKeys) {
                    req.add(columnParam(pk, aliasByColumn.get(pk.getColumnName()), "request", "Y", "="));
                }
                yield new Rendered(module, sql, 0, "one", req, responseParams(columns, aliasByColumn), null);
            }
            case ADD -> {
                StringBuilder sql = new StringBuilder("INSERT INTO ").append(qualifiedTable(dialect, schema, table.tableName()))
                        .append("\n<trim prefix=\"(\" suffix=\")\" suffixOverrides=\",\">\n");
                StringBuilder values = new StringBuilder("<trim prefix=\"VALUES (\" suffix=\")\" suffixOverrides=\",\">\n");
                List<ParamDef> req = new ArrayList<>();
                // 全部字段都有默认值或可为空时也保留一个必填列，避免拼出空的 VALUES ()
                boolean forceFirstRequired = insertable.stream().noneMatch(CrudSqlRenderer::isRequiredOnAdd);
                for (int i = 0; i < insertable.size(); i++) {
                    Column column = insertable.get(i);
                    String alias = aliasByColumn.get(column.getColumnName());
                    String q = dialect.quote(column.getColumnName());
                    sql.append("  <if test=\"").append(alias).append(" != null\">").append(q).append(",</if>\n");
                    values.append("  <if test=\"").append(alias).append(" != null\">#{").append(alias).append("},</if>\n");
                    String required = (forceFirstRequired && i == 0) || isRequiredOnAdd(column) ? "Y" : "N";
                    req.add(columnParam(column, alias, "request", required, "="));
                }
                sql.append("</trim>\n").append(values).append("</trim>");
                yield new Rendered(module, sql.toString(), 0, "array", req, noParams, null);
            }
            case UPDATE -> {
                StringBuilder sql = new StringBuilder("UPDATE ").append(qualifiedTable(dialect, schema, table.tableName())).append("\nSET ");
                List<ParamDef> req = new ArrayList<>();
                for (int i = 0; i < updatable.size(); i++) {
                    Column column = updatable.get(i);
                    String alias = aliasByColumn.get(column.getColumnName());
                    if (i > 0) {
                        sql.append(", ");
                    }
                    sql.append(dialect.quote(column.getColumnName())).append(" = #{").append(alias).append("}");
                    // 可空列允许传 null 清空；非空列即使有默认值，更新时省略也会写入 NULL
                    String required = Boolean.TRUE.equals(column.getNullable()) ? "N" : "Y";
                    req.add(columnParam(column, alias, "request", required, "="));
                }
                sql.append("\n").append(primaryWhere(dialect, primaryKeys, aliasByColumn));
                for (Column pk : primaryKeys) {
                    req.add(columnParam(pk, aliasByColumn.get(pk.getColumnName()), "request", "Y", "="));
                }
                yield new Rendered(module, sql.toString(), 0, "array", req, noParams, null);
            }
            case DELETE -> {
                String sql = "DELETE " + from + "\n" + primaryWhere(dialect, primaryKeys, aliasByColumn);
                List<ParamDef> req = new ArrayList<>();
                for (Column pk : primaryKeys) {
                    req.add(columnParam(pk, aliasByColumn.get(pk.getColumnName()), "request", "Y", "="));
                }
                yield new Rendered(module, sql, 0, "array", req, noParams, null);
            }
            case BATCH_ADD -> {
                Column[] ordered = batchColumns.toArray(new Column[0]);
                String columnsSql = joinQuoted(dialect, batchColumns);
                String rowValues = rowValues(ordered, aliasByColumn);
                String sql;
                if ("INSERT_ALL".equals(dialect.batchMode())) {
                    sql = "INSERT ALL\n<foreach collection=\"list\" item=\"row\">\n"
                            + "INTO " + qualifiedTable(dialect, schema, table.tableName()) + " " + columnsSql
                            + " VALUES " + rowValues + "\n</foreach>\nSELECT 1 FROM DUAL";
                } else {
                    sql = "INSERT INTO " + qualifiedTable(dialect, schema, table.tableName()) + " " + columnsSql
                            + "\nVALUES\n<foreach collection=\"list\" item=\"row\" separator=\",\">\n  (" + rowValues + ")\n</foreach>";
                }
                String fields = String.join(", ", batchColumns.stream().map(c -> aliasByColumn.get(c.getColumnName())).toList());
                List<ParamDef> req = List.of(new ParamDef("list", null, "request", "Y", null, "Object", null,
                        "[{\"" + fields.replace(", ", "\":\"\",\"") + "\":\"\"}]",
                        "批量新增数据，元素字段：" + fields));
                yield new Rendered(module, sql, 0, "array", req, noParams, null);
            }
            case BATCH_DELETE -> {
                Column pk = primaryKeys.get(0);
                String sql = "DELETE " + from + "\nWHERE " + dialect.quote(pk.getColumnName())
                        + " IN\n<foreach collection=\"ids\" item=\"id\" open=\"(\" separator=\",\" close=\")\">#{id}</foreach>";
                String idType = "Int".equals(paramType(pk)) || "Float".equals(paramType(pk))
                        ? "NumberArray" : "Array";
                List<ParamDef> req = List.of(new ParamDef("ids", pk.getColumnName(), "request", "Y", null, idType,
                        null, null, "待删除主键集合，最多1000个"));
                yield new Rendered(module, sql, 0, "array", req, noParams, null);
            }
        };
    }

    private static Rendered skipped(CrudModule module, String reason) {
        return new Rendered(module, null, 0, null, List.of(), List.of(), reason);
    }

    private static String selectList(CrudDialect dialect, List<Column> columns, Map<String, String> aliases) {
        List<String> parts = new ArrayList<>();
        for (Column column : columns) {
            String q = dialect.quote(column.getColumnName());
            String alias = aliases.get(column.getColumnName());
            String a = dialect.quote(alias);
            parts.add(q.equals(a) ? q : q + " AS " + a);
        }
        return "SELECT " + String.join(", ", parts);
    }

    private static String qualifiedTable(CrudDialect dialect, String schema, String table) {
        if (schema == null || schema.isBlank()) {
            return dialect.quote(table);
        }
        return dialect.quote(schema) + "." + dialect.quote(table);
    }

    private static String orderBy(CrudDialect dialect, List<Column> primaryKeys) {
        if (primaryKeys.isEmpty()) {
            return "";
        }
        return "\nORDER BY " + String.join(", ", primaryKeys.stream().map(c -> dialect.quote(c.getColumnName())).toList());
    }

    /** 可选筛选条件用 <where> 去掉第一个 AND；空参数不参与 SQL，避免把空串当成筛选值。 */
    private static String optionalWhere(CrudDialect dialect, List<Column> filterable, Map<String, String> aliases) {
        if (filterable.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder("<where>\n");
        for (Column column : filterable) {
            String alias = aliases.get(column.getColumnName());
            sb.append("  <if test=\"").append(alias).append(" != null");
            if (isString(column)) {
                sb.append(" and ").append(alias).append(" != ''");
            }
            sb.append("\">AND ").append(dialect.quote(column.getColumnName())).append(" = #{").append(alias).append("}</if>\n");
        }
        return sb.append("</where>").toString();
    }

    private static String primaryWhere(CrudDialect dialect, List<Column> primaryKeys, Map<String, String> aliases) {
        List<String> parts = new ArrayList<>();
        for (Column pk : primaryKeys) {
            parts.add(dialect.quote(pk.getColumnName()) + " = #{" + aliases.get(pk.getColumnName()) + "}");
        }
        return "WHERE " + String.join(" AND ", parts);
    }

    private static void addQueryParams(List<ParamDef> req, List<Column> filterable, Map<String, String> aliases) {
        for (Column column : filterable) {
            req.add(columnParam(column, aliases.get(column.getColumnName()), "request", "N", "="));
        }
    }

    private static List<ParamDef> responseParams(List<Column> columns, Map<String, String> aliases) {
        List<ParamDef> result = new ArrayList<>();
        for (Column column : columns) {
            result.add(columnParam(column, aliases.get(column.getColumnName()), "response", "N", null));
        }
        return result;
    }

    private static ParamDef columnParam(Column column, String alias, String model, String required, String operation) {
        return new ParamDef(alias, column.getColumnName(), model, required, operation,
                paramType(column), null, null, column.getRemarks());
    }

    private static String joinQuoted(CrudDialect dialect, List<Column> columns) {
        return "(" + String.join(", ", columns.stream().map(c -> dialect.quote(c.getColumnName())).toList()) + ")";
    }

    private static String rowValues(Column[] columns, Map<String, String> aliases) {
        List<String> parts = new ArrayList<>();
        for (Column column : columns) {
            String alias = aliases.get(column.getColumnName());
            parts.add("#{row." + alias + "}");
        }
        return String.join(", ", parts);
    }

    private static boolean isRequiredOnAdd(Column column) {
        // 驱动未返回 nullable 时按必填处理，宁可要求显式传值也不能漏传非空列
        boolean nullable = Boolean.TRUE.equals(column.getNullable());
        boolean hasDefault = column.getColumnDefault() != null && !column.getColumnDefault().isBlank();
        return !nullable && !hasDefault;
    }

    private static boolean isAutoIncrement(Column column) {
        return Boolean.TRUE.equals(column.getAutoIncrement());
    }

    private static boolean isGenerated(Column column) {
        return Boolean.TRUE.equals(column.getGenerated());
    }

    private static boolean isView(String tableType) {
        return tableType != null && tableType.toUpperCase(Locale.ROOT).contains("VIEW");
    }

    private static boolean isFilterable(Column column) {
        Integer jdbcType = column.getJdbcType();
        if (jdbcType != null && NON_FILTER_TYPES.contains(jdbcType)) {
            return false;
        }
        String type = column.getColumnType() == null ? "" : column.getColumnType().toUpperCase(Locale.ROOT);
        for (String hint : LOB_HINTS) {
            if (type.contains(hint)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isString(Column column) {
        Integer jdbcType = column.getJdbcType();
        if (jdbcType != null) {
            return jdbcType == Types.CHAR || jdbcType == Types.VARCHAR || jdbcType == Types.NCHAR
                    || jdbcType == Types.NVARCHAR || jdbcType == Types.LONGVARCHAR || jdbcType == Types.LONGNVARCHAR;
        }
        String type = column.getColumnType() == null ? "" : column.getColumnType().toUpperCase(Locale.ROOT);
        return type.contains("CHAR") || type.contains("TEXT") || type.contains("STRING");
    }

    /** 平台参数类型只有 String/Int/Float/Date/Array/Object 六种。 */
    static String paramType(Column column) {
        Integer jdbcType = column.getJdbcType();
        if (jdbcType == null) {
            String type = column.getColumnType() == null ? "" : column.getColumnType().toUpperCase(Locale.ROOT);
            if (type.contains("INT") || type.contains("NUMBER") || type.contains("SERIAL")) {
                return "Int";
            }
            if (type.contains("DECIMAL") || type.contains("NUMERIC") || type.contains("FLOAT")
                    || type.contains("DOUBLE") || type.contains("REAL")) {
                return "Float";
            }
            if (type.contains("DATE") || type.contains("TIME")) {
                return "Date";
            }
            return "String";
        }
        return switch (jdbcType) {
            case Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT -> "Int";
            case Types.FLOAT, Types.REAL, Types.DOUBLE, Types.NUMERIC, Types.DECIMAL -> "Float";
            case Types.DATE, Types.TIME, Types.TIME_WITH_TIMEZONE, Types.TIMESTAMP,
                 Types.TIMESTAMP_WITH_TIMEZONE -> "Date";
            default -> "String";
        };
    }

    /** lowerCamelCase；冲突或撞保留名时改用清洗后的原列名，仍冲突则追加序号。 */
    static String uniqueAlias(String columnName, Set<String> used) {
        String base = toCamel(columnName);
        if (base.isBlank() || RESERVED.contains(base) || used.contains(base)) {
            base = sanitize(columnName);
        }
        if (base.isBlank()) {
            base = "col";
        }
        String candidate = base;
        int index = 2;
        while (RESERVED.contains(candidate) || used.contains(candidate)) {
            candidate = base + "_" + index++;
        }
        used.add(candidate);
        return candidate;
    }

    private static String toCamel(String name) {
        String[] parts = name.split("[^A-Za-z0-9]+");
        List<String> tokens = new ArrayList<>();
        for (String part : parts) {
            if (!part.isEmpty()) {
                tokens.add(part);
            }
        }
        if (tokens.isEmpty()) {
            return "";
        }
        String single = tokens.get(0);
        StringBuilder sb = new StringBuilder();
        if (tokens.size() == 1 && single.equals(single.toUpperCase(Locale.ROOT))) {
            sb.append(single.toLowerCase(Locale.ROOT));
        } else {
            for (int i = 0; i < tokens.size(); i++) {
                String token = tokens.get(i);
                if (i == 0) {
                    sb.append(Character.toLowerCase(token.charAt(0))).append(token.substring(1));
                } else {
                    sb.append(Character.toUpperCase(token.charAt(0))).append(token.substring(1));
                }
            }
        }
        String result = sanitize(sb.toString()).replace("-", "_");
        if (result.isEmpty()) {
            return "";
        }
        if (!Character.isLetter(result.charAt(0)) && result.charAt(0) != '_') {
            result = "c_" + result;
        }
        return result;
    }

    private static String sanitize(String value) {
        return value == null ? "" : value.replaceAll("[^A-Za-z0-9_]", "_");
    }
}
