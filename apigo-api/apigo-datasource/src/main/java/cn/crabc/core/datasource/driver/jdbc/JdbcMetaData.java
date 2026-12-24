package cn.crabc.core.datasource.driver.jdbc;

import cn.crabc.core.datasource.config.JdbcDataSourceRouter;
import cn.crabc.core.datasource.exception.CustomException;
import cn.crabc.core.spi.MetaDataMapper;
import cn.crabc.core.spi.bean.Column;
import cn.crabc.core.spi.bean.Schema;
import cn.crabc.core.spi.bean.Table;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class JdbcMetaData implements MetaDataMapper {

    @Override
    public List<Schema> getCatalogs(String dataSourceId) {
        List<Schema> catalogs = new ArrayList<>();
        try (Connection connection = JdbcDataSourceRouter.getDataSource(dataSourceId).getConnection();
             ResultSet resultSet = connection.getMetaData().getCatalogs()) {
            boolean duckDb = isDuckDb(connection);
            while (resultSet.next()) {
                String schemaName = resultSet.getString(1);
                if (isSystemSchema(schemaName) || (duckDb && isDuckDbSystemCatalog(schemaName))) {
                    continue;
                }
                Schema schema = new Schema();
                schema.setSchema(schemaName);
                schema.setCatalog(schemaName);
                catalogs.add(schema);
            }
            return catalogs;
        } catch (Exception e) {
            throw new IllegalStateException("查询catalogs失败", e);
        }
    }

    @Override
    public List<Schema> getSchemas(String dataSourceId, String catalog) {
        List<Schema> schemas = new ArrayList<>();
        try (Connection connection = JdbcDataSourceRouter.getDataSource(dataSourceId).getConnection();
             ResultSet resultSet = connection.getMetaData().getSchemas(catalog, null)) {
            while (resultSet.next()) {
                String schemaName = resultSet.getString(1);
                if (isSystemSchema(schemaName)) {
                    continue;
                }
                Schema schema = new Schema();
                schema.setSchema(schemaName);
                schema.setCatalog(catalog);
                schemas.add(schema);
            }
            return schemas;
        } catch (Exception e) {
            throw new CustomException(51002, "查询schema失败，请检查数据源是否正确");
        }
    }

    @Override
    public List<Table> getTables(String dataSourceId, String catalog, String schema) {
        List<Table> tables = new ArrayList<>();
        String[] tableType = {"TABLE", "VIEW"};
        try (Connection connection = JdbcDataSourceRouter.getDataSource(dataSourceId).getConnection()) {
            // 获取表和视图
            try (ResultSet resultSet = connection.getMetaData().getTables(catalog, schema, "%", tableType)) {
                while (resultSet.next()) {
                    tables.add(buildTable(resultSet, schema));
                }
            }
            
            // 获取存储过程（过滤掉函数，函数通过getFunctions获取）
            try (ResultSet procedures = connection.getMetaData().getProcedures(catalog, schema, null)) {
                while (procedures.next()) {
                    Table procedure = buildProcedure(procedures, schema);
                    tables.add(procedure);
                }
            } catch (Exception ignored) {}

            return tables;
        } catch (Exception e) {
            throw new CustomException(51003, "查询table失败，请检查数据源是否正确");
        }
    }

    @Override
    public List<Column> getColumns(String dataSourceId, String catalog, String schema, String table) {
        List<Column> columns = new ArrayList<>();
        try (Connection connection = JdbcDataSourceRouter.getDataSource(dataSourceId).getConnection()) {
            try (ResultSet resultSet = connection.getMetaData().getColumns(catalog, schema, table, null)) {
                while (resultSet.next()) {
                    columns.add(buildColumn(resultSet, schema, table));
                }
            }
            // 必须在字段结果集关闭后再查主键，SQL Server 等驱动不允许同一连接并发结果集
            if (!columns.isEmpty()) {
                String keyCatalog = catalog != null ? catalog : columns.get(0).getCatalog();
                String keySchema = schema != null ? schema : columns.get(0).getSchema();
                Map<String, Integer> primaryKeys = new HashMap<>();
                try (ResultSet keys = connection.getMetaData().getPrimaryKeys(keyCatalog, keySchema, table)) {
                    while (keys.next()) {
                        primaryKeys.put(keys.getString("COLUMN_NAME"), keys.getInt("KEY_SEQ"));
                    }
                } catch (SQLException ignored) {
                    // 部分驱动或只读账号不允许查询主键，按无主键处理
                }
                if (primaryKeys.isEmpty() && catalog != null) {
                    try (ResultSet keys = connection.getMetaData().getPrimaryKeys(null, null, table)) {
                        while (keys.next()) {
                            primaryKeys.put(keys.getString("COLUMN_NAME"), keys.getInt("KEY_SEQ"));
                        }
                    } catch (SQLException ignored) {
                        // 部分驱动不接受空 catalog，保持无主键结果
                    }
                }
                for (Column column : columns) {
                    column.setPrimaryKeySeq(primaryKeys.get(column.getColumnName()));
                }
            }
            return columns;
        } catch (Exception e) {
            throw new CustomException(51004, "查询字段失败，请检查数据源是否正确");
        }
    }

    private boolean isSystemSchema(String schemaName) {
        return "information_schema".equalsIgnoreCase(schemaName) 
            || "performance_schema".equalsIgnoreCase(schemaName) 
            || "pg_catalog".equals(schemaName);
    }

    private boolean isDuckDb(Connection connection) throws SQLException {
        return "DuckDB".equalsIgnoreCase(connection.getMetaData().getDatabaseProductName());
    }

    /**
     * DuckDB 的 system/temp 是引擎内部 catalog（temp 用于临时表），不属于业务库。
     */
    private boolean isDuckDbSystemCatalog(String catalogName) {
        return "system".equalsIgnoreCase(catalogName) || "temp".equalsIgnoreCase(catalogName);
    }

    private Table buildTable(ResultSet rs, String schema) throws SQLException {
        Table table = new Table();
        table.setTableName(rs.getString("TABLE_NAME"));
        table.setRemarks(rs.getString("REMARKS")); 
        table.setTableType(rs.getString("TABLE_TYPE"));
        table.setCatalog(rs.getString("TABLE_CAT"));
        table.setSchema(schema);
        return table;
    }

    /**
     * 构建存储过程对象
     * 通过PROCEDURE_TYPE过滤函数（函数通过getFunctions单独获取，避免重复）
     * PROCEDURE_TYPE: 0=未知, 1=存储过程(无返回值), 2=函数(有返回值)
     */
    private Table buildProcedure(ResultSet rs, String schema) throws SQLException {
        int procedureType = rs.getInt("PROCEDURE_TYPE");
        Table table = new Table();
        table.setTableName(rs.getString("PROCEDURE_NAME"));
        table.setRemarks(rs.getString("REMARKS"));
        table.setTableType(procedureType == 2 ? "FUNCTION" : "PROCEDURE");
        table.setCatalog(rs.getString("PROCEDURE_CAT"));
        table.setSchema(schema);
        return table;
    }

    private Column buildColumn(ResultSet rs, String schema, String table) throws SQLException {
        Column column = new Column();
        column.setColumnName(rs.getString("COLUMN_NAME"));
        column.setRemarks(rs.getString("REMARKS"));
        column.setColumnType(rs.getString("TYPE_NAME"));
        column.setColumnSize(rs.getString("COLUMN_SIZE"));
        column.setColumnDefault(rs.getString("COLUMN_DEF"));
        column.setDecimalDigits(rs.getString("DECIMAL_DIGITS"));
        column.setCatalog(rs.getString("TABLE_CAT"));
        column.setSchema(schema);
        column.setTableName(table);
        column.setJdbcType(readInt(rs, "DATA_TYPE"));
        Integer nullable = readInt(rs, "NULLABLE");
        column.setNullable(nullable != null && nullable != java.sql.DatabaseMetaData.columnNoNulls);
        column.setAutoIncrement("YES".equalsIgnoreCase(readString(rs, "IS_AUTOINCREMENT")));
        column.setGenerated("YES".equalsIgnoreCase(readString(rs, "IS_GENERATEDCOLUMN")));
        
        String columnType = column.getColumnType() == null ? "" : column.getColumnType().toUpperCase();
        if (columnType.contains("DATE") || columnType.contains("TIME")) {
            column.setTypeIcon("date");
        } else if (columnType.contains("INT") || columnType.contains("NUMBER")
                || columnType.contains("FLOAT") || columnType.contains("DECIMAL")) {
            column.setTypeIcon("int");
        } else {
            column.setTypeIcon("str");
        }
        
        return column;
    }

    /** 非标准补充列在部分驱动上不存在，读不到时按未知处理。 */
    private Integer readInt(ResultSet rs, String column) {
        try {
            int value = rs.getInt(column);
            return rs.wasNull() ? null : value;
        } catch (SQLException e) {
            return null;
        }
    }

    private String readString(ResultSet rs, String column) {
        try {
            return rs.getString(column);
        } catch (SQLException e) {
            return null;
        }
    }
}
