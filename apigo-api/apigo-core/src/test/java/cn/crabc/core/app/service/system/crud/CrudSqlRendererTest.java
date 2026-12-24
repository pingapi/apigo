package cn.crabc.core.app.service.system.crud;

import cn.crabc.core.app.enums.CrudModule;
import cn.crabc.core.spi.bean.Column;
import org.junit.jupiter.api.Test;

import java.sql.Types;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * CRUD 模板渲染与方言差异测试。
 *
 * @author yuqf
 */
class CrudSqlRendererTest {

    private static Column column(String name, String type, Integer jdbcType) {
        Column column = new Column();
        column.setColumnName(name);
        column.setColumnType(type);
        column.setJdbcType(jdbcType);
        return column;
    }

    private static Column pk(String name) {
        Column column = column(name, "BIGINT", Types.BIGINT);
        column.setPrimaryKeySeq(1);
        column.setNullable(false);
        column.setAutoIncrement(true);
        return column;
    }

    private static CrudSqlRenderer.TableInput userTable() {
        Column id = pk("id");
        Column name = column("name", "VARCHAR", Types.VARCHAR);
        name.setNullable(false);
        Column email = column("email", "VARCHAR", Types.VARCHAR);
        email.setNullable(true);
        Column status = column("status", "INT", Types.INTEGER);
        status.setNullable(false);
        status.setColumnDefault("1");
        Column createdAt = column("created_at", "TIMESTAMP", Types.TIMESTAMP);
        createdAt.setNullable(false);
        createdAt.setColumnDefault("CURRENT_TIMESTAMP");
        Column avatar = column("avatar", "BLOB", Types.BLOB);
        avatar.setNullable(true);
        return new CrudSqlRenderer.TableInput("users", "用户表", "TABLE",
                List.of(id, name, email, status, createdAt, avatar));
    }

    private static CrudSqlRenderer.Rendered render(CrudModule module, CrudDialect dialect, String tableType, Column... columns) {
        return CrudSqlRenderer.render(module, dialect, "demo",
                new CrudSqlRenderer.TableInput("t_order", "订单", tableType, List.of(columns)));
    }

    private static CrudSqlRenderer.Rendered render(CrudModule module, CrudDialect dialect, CrudSqlRenderer.TableInput table) {
        return CrudSqlRenderer.render(module, dialect, "demo", table);
    }

    @Test
    void dialectMapsTypesAndQuotesIdentifiers() {
        assertEquals(CrudDialect.MYSQL, CrudDialect.of("MySQL"));
        assertEquals(CrudDialect.POSTGRES, CrudDialect.of("postgresql"));
        assertEquals(CrudDialect.DM, CrudDialect.of("dm"));
        assertNull(CrudDialect.of("unknown"));

        assertEquals("`a``b`", CrudDialect.MYSQL.quote("a`b"));
        assertEquals("\"a\"\"b\"", CrudDialect.POSTGRES.quote("a\"b"));
        assertEquals("[a]]b]", CrudDialect.SQLSERVER.quote("a]b"));
        assertTrue(CrudDialect.ORACLE.supportsBatchAdd());
        assertFalse(CrudDialect.SYBASE.supportsBatchAdd());
    }

    @Test
    void pageListAndDetailBindQuotedColumnsAndPrimaryKey() {
        CrudSqlRenderer.TableInput table = userTable();

        CrudSqlRenderer.Rendered page = render(CrudModule.PAGE, CrudDialect.MYSQL, table);
        assertTrue(page.eligible);
        assertEquals(1, page.pageSetup);
        assertEquals("array", page.resultType);
        assertTrue(page.sqlScript.contains("FROM `demo`.`users`"));
        assertTrue(page.sqlScript.contains("ORDER BY `id`"));
        assertNotNull(param(page.requestParams, "pageNum", "request"));
        assertEquals("Y", param(page.requestParams, "pageNum", "request").required());
        assertEquals("Y", param(page.requestParams, "pageSize", "request").required());
        assertEquals("N", param(page.requestParams, "name", "request").required());
        assertNull(param(page.requestParams, "avatar", "request"));

        CrudSqlRenderer.Rendered list = render(CrudModule.LIST, CrudDialect.MYSQL, table);
        assertEquals(0, list.pageSetup);
        assertNull(param(list.requestParams, "pageNum", "request"));
        assertTrue(list.sqlScript.contains("SELECT `id`"));

        CrudSqlRenderer.Rendered detail = render(CrudModule.DETAIL, CrudDialect.MYSQL, table);
        assertEquals("one", detail.resultType);
        assertTrue(detail.sqlScript.contains("WHERE `id` = #{id}"));
        assertEquals("Int", param(detail.requestParams, "id", "request").paramType());
        assertEquals("Y", param(detail.requestParams, "id", "request").required());
    }

    @Test
    void addUpdateAndBatchFollowWritableColumns() {
        CrudSqlRenderer.TableInput table = userTable();

        CrudSqlRenderer.Rendered add = render(CrudModule.ADD, CrudDialect.MYSQL, table);
        assertTrue(add.eligible);
        assertTrue(add.sqlScript.contains("<trim"));
        assertTrue(add.sqlScript.contains("<if test=\"name != null\">"));
        assertTrue(add.sqlScript.contains("#{name}"));
        assertFalse(add.sqlScript.contains("`id`,"));
        assertEquals("Y", param(add.requestParams, "name", "request").required());
        assertEquals("N", param(add.requestParams, "avatar", "request").required());
        assertEquals("N", param(add.requestParams, "status", "request").required());
        assertEquals("N", param(add.requestParams, "createdAt", "request").required());
        assertNull(param(add.requestParams, "id", "request"));
        assertEquals("Int", param(add.requestParams, "status", "request").paramType());

        CrudSqlRenderer.Rendered update = render(CrudModule.UPDATE, CrudDialect.MYSQL, table);
        assertEquals("Y", param(update.requestParams, "id", "request").required());
        assertEquals("Y", param(update.requestParams, "name", "request").required());
        assertEquals("Y", param(update.requestParams, "status", "request").required());
        assertEquals("N", param(update.requestParams, "email", "request").required());
        assertEquals("N", param(update.requestParams, "avatar", "request").required());
        assertTrue(update.sqlScript.contains("SET `name` = #{name}"));
        assertTrue(update.sqlScript.contains("WHERE `id` = #{id}"));

        CrudSqlRenderer.Rendered batchAdd = render(CrudModule.BATCH_ADD, CrudDialect.MYSQL, table);
        assertTrue(batchAdd.sqlScript.contains("foreach collection=\"list\" item=\"row\" separator=\",\""));
        assertTrue(batchAdd.sqlScript.contains("#{row.name}"));
        assertFalse(batchAdd.sqlScript.contains("#{row.id}"));
        // 有默认值或可空的列留给数据库默认值，避免显式写入 NULL
        assertFalse(batchAdd.sqlScript.contains("created_at"));
        assertFalse(batchAdd.sqlScript.contains("status"));
        assertFalse(batchAdd.sqlScript.contains("avatar"));
        CrudSqlRenderer.ParamDef listParam = param(batchAdd.requestParams, "list", "request");
        assertEquals("Object", listParam.paramType());
        assertEquals("Y", listParam.required());

        CrudSqlRenderer.Rendered batchDelete = render(CrudModule.BATCH_DELETE, CrudDialect.MYSQL, table);
        assertTrue(batchDelete.eligible);
        assertTrue(batchDelete.sqlScript.contains("foreach collection=\"ids\" item=\"id\""));
        assertEquals("NumberArray", param(batchDelete.requestParams, "ids", "request").paramType());
    }

    @Test
    void primaryKeyRulesLimitModules() {
        Column name = column("name", "VARCHAR", Types.VARCHAR);
        name.setNullable(false);

        CrudSqlRenderer.Rendered detail = render(CrudModule.DETAIL, CrudDialect.MYSQL, "TABLE", name);
        assertFalse(detail.eligible);
        assertFalse(render(CrudModule.UPDATE, CrudDialect.MYSQL, "TABLE", name).eligible);
        assertFalse(render(CrudModule.DELETE, CrudDialect.MYSQL, "TABLE", name).eligible);
        assertTrue(render(CrudModule.PAGE, CrudDialect.MYSQL, "TABLE", name).eligible);
        assertTrue(render(CrudModule.ADD, CrudDialect.MYSQL, "TABLE", name).eligible);

        Column id1 = pk("id1");
        Column id2 = pk("id2");
        id2.setPrimaryKeySeq(2);
        id2.setColumnName("tenant_id");
        id2.setAutoIncrement(false);
        assertFalse(render(CrudModule.BATCH_DELETE, CrudDialect.MYSQL, "TABLE", id1, id2, name).eligible);
        assertTrue(render(CrudModule.DETAIL, CrudDialect.MYSQL, "TABLE", id1, id2, name).eligible);
        assertTrue(render(CrudModule.UPDATE, CrudDialect.POSTGRES, "TABLE", id1, id2, name).eligible);
    }

    @Test
    void viewsOnlyAllowQueryModules() {
        Column id = pk("id");
        id.setAutoIncrement(false);
        Column name = column("name", "VARCHAR", Types.VARCHAR);
        assertFalse(render(CrudModule.ADD, CrudDialect.MYSQL, "VIEW", id, name).eligible);
        assertFalse(render(CrudModule.BATCH_ADD, CrudDialect.MYSQL, "VIEW", id, name).eligible);
        assertTrue(render(CrudModule.LIST, CrudDialect.MYSQL, "VIEW", id, name).eligible);
        assertEquals("array", render(CrudModule.CONDITION, CrudDialect.MYSQL, "VIEW", id, name).resultType);
    }

    @Test
    void dialectChangesBatchSyntaxAndGeneratedColumnsAreSkipped() {
        Column id = pk("id");
        id.setAutoIncrement(false);
        Column name = column("name", "VARCHAR", Types.VARCHAR);
        name.setNullable(false);
        Column total = column("total", "NUMBER", Types.NUMERIC);
        total.setGenerated(true);

        CrudSqlRenderer.Rendered oracle = render(CrudModule.BATCH_ADD, CrudDialect.ORACLE, "TABLE", id, name, total);
        assertTrue(oracle.eligible);
        assertTrue(oracle.sqlScript.contains("INSERT ALL"));
        assertTrue(oracle.sqlScript.contains("INTO \"demo\".\"t_order\""));
        assertTrue(oracle.sqlScript.contains("SELECT 1 FROM DUAL"));
        assertFalse(oracle.sqlScript.contains("`"));
        assertTrue(oracle.sqlScript.contains("\"demo\".\"t_order\""));
        assertNull(param(oracle.requestParams, "total", "request"));

        CrudSqlRenderer.Rendered mysql = render(CrudModule.BATCH_ADD, CrudDialect.MYSQL, "TABLE", id, name, total);
        assertTrue(mysql.sqlScript.contains("VALUES"));
        assertFalse(mysql.sqlScript.contains("INSERT ALL"));
        assertNull(param(mysql.requestParams, "total", "request"));

        assertFalse(render(CrudModule.BATCH_ADD, CrudDialect.SYBASE, "TABLE", id, name).eligible);
    }

    @Test
    void addAlwaysRequiresOneFieldWhenAllColumnsAreOptional() {
        Column id = pk("id");
        Column note = column("note", "VARCHAR", Types.VARCHAR);
        note.setNullable(true);

        CrudSqlRenderer.Rendered add = render(CrudModule.ADD, CrudDialect.MYSQL, "TABLE", id, note);

        assertTrue(add.eligible);
        assertEquals("Y", param(add.requestParams, "note", "request").required());
    }

    @Test
    void aliasesTypesAndReservedNamesAreSafe() {
        Set<String> used = new HashSet<>();
        assertEquals("userId", CrudSqlRenderer.uniqueAlias("user_id", used));
        assertEquals("user_id", CrudSqlRenderer.uniqueAlias("user_id", used));
        assertEquals("page_num", CrudSqlRenderer.uniqueAlias("page_num", used));

        assertEquals("Int", CrudSqlRenderer.paramType(column("id", "BIGINT", Types.BIGINT)));
        assertEquals("Float", CrudSqlRenderer.paramType(column("amount", "DECIMAL", Types.DECIMAL)));
        assertEquals("Date", CrudSqlRenderer.paramType(column("created_at", "TIMESTAMP", Types.TIMESTAMP)));
        assertEquals("String", CrudSqlRenderer.paramType(column("name", "VARCHAR", Types.VARCHAR)));
        assertEquals("Int", CrudSqlRenderer.paramType(column("id", "INT", (Integer) null)));
    }

    private static CrudSqlRenderer.ParamDef param(List<CrudSqlRenderer.ParamDef> params, String name, String model) {
        List<CrudSqlRenderer.ParamDef> source = new ArrayList<>(params);
        return source.stream()
                .filter(p -> name.equals(p.paramName()) && model.equals(p.paramModel()))
                .findFirst()
                .orElse(null);
    }
}
