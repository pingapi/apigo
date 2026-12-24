package cn.crabc.core.spi.bean;

import java.io.Serializable;

/**
 * 列属性
 *
 * @author yuqf
 */

public class Column implements Serializable {
    private static final long serialVersionUID = 1L;
    /** 数据源Id */
    private String datasourceId;
    /** 库 */
    private String catalog;
    /** 模式 */
    private String schema;
    /** 表名称 */
    private String tableName;

    private String columnName;

    private String remarks;
    /** 类型 */
    private String columnType;
    /** 长度 */
    private String columnSize;
    /** 精度 */
    private String decimalDigits;
    private String columnDefault;

    private String typeIcon;

    /** JDBC 类型码，供 CRUD 模板区分大字段、二进制、日期时间。 */
    private Integer jdbcType;
    /** 列是否允许为空。 */
    private Boolean nullable;
    /** 是否自增列，驱动不支持时按 false 处理。 */
    private Boolean autoIncrement;
    /** 是否生成列，生成列不能写入。 */
    private Boolean generated;
    /** 复合主键中的序号，从 1 开始；非主键为空。 */
    private Integer primaryKeySeq;

    public Integer getJdbcType() {
        return jdbcType;
    }

    public void setJdbcType(Integer jdbcType) {
        this.jdbcType = jdbcType;
    }

    public Boolean getNullable() {
        return nullable;
    }

    public void setNullable(Boolean nullable) {
        this.nullable = nullable;
    }

    public Boolean getAutoIncrement() {
        return autoIncrement;
    }

    public void setAutoIncrement(Boolean autoIncrement) {
        this.autoIncrement = autoIncrement;
    }

    public Boolean getGenerated() {
        return generated;
    }

    public void setGenerated(Boolean generated) {
        this.generated = generated;
    }

    public Integer getPrimaryKeySeq() {
        return primaryKeySeq;
    }

    public void setPrimaryKeySeq(Integer primaryKeySeq) {
        this.primaryKeySeq = primaryKeySeq;
    }
    public String getDatasourceId() {
        return datasourceId;
    }

    public void setDatasourceId(String datasourceId) {
        this.datasourceId = datasourceId;
    }

    public String getSchema() {
        return schema;
    }

    public void setSchema(String schema) {
        this.schema = schema;
    }

    public String getCatalog() {
        return catalog;
    }

    public void setCatalog(String catalog) {
        this.catalog = catalog;
    }

    public String getTableName() {
        return tableName;
    }

    public void setTableName(String tableName) {
        this.tableName = tableName;
    }

    public String getColumnName() {
        return columnName;
    }

    public void setColumnName(String columnName) {
        this.columnName = columnName;
    }

    public String getRemarks() {
        return remarks;
    }

    public void setRemarks(String remarks) {
        this.remarks = remarks;
    }

    public String getColumnType() {
        return columnType;
    }

    public void setColumnType(String columnType) {
        this.columnType = columnType;
    }

    public String getColumnSize() {
        return columnSize;
    }

    public void setColumnSize(String columnSize) {
        this.columnSize = columnSize;
    }

    public String getColumnDefault() {
        return columnDefault;
    }

    public void setColumnDefault(String columnDefault) {
        this.columnDefault = columnDefault;
    }

    public String getDecimalDigits() {
        return decimalDigits;
    }

    public void setDecimalDigits(String decimalDigits) {
        this.decimalDigits = decimalDigits;
    }

    public String getTypeIcon() {
        return typeIcon;
    }

    public void setTypeIcon(String typeIcon) {
        this.typeIcon = typeIcon;
    }
}
