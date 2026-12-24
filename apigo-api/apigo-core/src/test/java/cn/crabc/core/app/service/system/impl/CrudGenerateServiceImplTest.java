package cn.crabc.core.app.service.system.impl;

import cn.crabc.core.app.entity.BaseApiCrudRecord;
import cn.crabc.core.app.entity.BaseDatasource;
import cn.crabc.core.app.entity.param.ApiInfoParam;
import cn.crabc.core.app.entity.param.CrudGenerateParam;
import cn.crabc.core.app.mapper.BaseApiCrudRecordMapper;
import cn.crabc.core.app.service.core.MetaDataQueryService;
import cn.crabc.core.app.service.system.IBaseApiInfoService;
import cn.crabc.core.app.util.ResourceOwnerGuard;
import cn.crabc.core.spi.bean.Column;
import cn.crabc.core.spi.bean.Table;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.sql.Types;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * CRUD 快捷生成服务测试：预览只读、生成复用接口新增服务并记录模块归属。
 *
 * @author yuqf
 */
class CrudGenerateServiceImplTest {

    private CrudGenerateServiceImpl service;
    private ResourceOwnerGuard ownerGuard;
    private MetaDataQueryService metaDataQueryService;
    private IBaseApiInfoService apiInfoService;
    private BaseApiCrudRecordMapper crudRecordMapper;

    @BeforeEach
    void setUp() {
        ownerGuard = mock(ResourceOwnerGuard.class);
        metaDataQueryService = mock(MetaDataQueryService.class);
        apiInfoService = mock(IBaseApiInfoService.class);
        crudRecordMapper = mock(BaseApiCrudRecordMapper.class);
        service = new CrudGenerateServiceImpl();
        ReflectionTestUtils.setField(service, "ownerGuard", ownerGuard);
        ReflectionTestUtils.setField(service, "metaDataQueryService", metaDataQueryService);
        ReflectionTestUtils.setField(service, "apiInfoService", apiInfoService);
        ReflectionTestUtils.setField(service, "crudRecordMapper", crudRecordMapper);

        BaseDatasource ds = new BaseDatasource();
        ds.setDatasourceId(1);
        ds.setDatasourceType("mysql");
        when(ownerGuard.assertDataSource(1)).thenReturn(ds);

        Table table = new Table();
        table.setTableName("users");
        table.setRemarks("用户表");
        table.setTableType("TABLE");
        when(metaDataQueryService.getTables("1", "demo", "mysql")).thenReturn(List.of(table));
        when(metaDataQueryService.getColumns("1", "demo", "users", "mysql")).thenReturn(columns());
        when(crudRecordMapper.selectBySchema(1, "demo")).thenReturn(List.of());
    }

    private List<Column> columns() {
        Column id = new Column();
        id.setColumnName("id");
        id.setColumnType("BIGINT");
        id.setJdbcType(Types.BIGINT);
        id.setPrimaryKeySeq(1);
        id.setAutoIncrement(true);
        Column name = new Column();
        name.setColumnName("name");
        name.setColumnType("VARCHAR");
        name.setJdbcType(Types.VARCHAR);
        return List.of(id, name);
    }

    private CrudGenerateParam param(String... modules) {
        CrudGenerateParam param = new CrudGenerateParam();
        param.setDatasourceId(1);
        param.setSchema("demo");
        param.setTables(List.of("users"));
        param.setModules(List.of(modules));
        return param;
    }

    @Test
    @DisplayName("大小写不同的表名不会合并成同一路径")
    void slugKeepsCaseVariantsDistinct() {
        assertEquals("users", CrudGenerateServiceImpl.slug("users"));
        org.junit.jupiter.api.Assertions.assertNotEquals(
                CrudGenerateServiceImpl.slug("users"), CrudGenerateServiceImpl.slug("Users"));
        assertTrue(CrudGenerateServiceImpl.slug("Users").startsWith("users-"));
    }

    @Test
    @DisplayName("表列表按可生成的模块数给出进度基准")
    void tableListCountsEligibleModules() {
        List<Map<String, Object>> tables = service.getTables(1, "demo", null);

        assertEquals(1, tables.size());
        assertEquals(9, tables.get(0).get("eligibleModuleCount"));
        assertEquals(2, tables.get(0).get("columnCount"));
    }

    @Test
    @DisplayName("预览返回可生成接口及分页设置，不写入任何数据")
    void previewBuildsItemsWithoutWriting() {
        @SuppressWarnings("unchecked")
        Map<String, Object> result = service.preview(param("PAGE", "ADD"));

        assertEquals(2, result.get("readyCount"));
        assertEquals(0, result.get("skippedCount"));
        @SuppressWarnings("unchecked")
        Map<String, Object> table = ((List<Map<String, Object>>) result.get("tables")).get(0);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) table.get("items");
        assertEquals(2, items.size());
        assertEquals("crud/1/demo/users/page", items.get(0).get("apiPath"));
        assertEquals(1, items.get(0).get("pageSetup"));
        assertTrue(Boolean.TRUE.equals(items.get(0).get("eligible")));
        assertEquals("crud/1/demo/users/add", items.get(1).get("apiPath"));

        verify(apiInfoService, never()).addApiInfo(any());
        verify(crudRecordMapper, never()).insert(any());
    }

    @Test
    @DisplayName("生成时通过接口新增服务落库，并记录表与模块的唯一归属")
    void generateCreatesApisAndRecords() {
        when(apiInfoService.addApiInfo(any())).thenReturn(11L, 12L);

        Map<String, Object> result = service.generate(param("PAGE", "ADD"));

        assertEquals(2, result.get("createdCount"));
        assertEquals(0, result.get("skippedCount"));

        ArgumentCaptor<ApiInfoParam> apiCaptor = ArgumentCaptor.forClass(ApiInfoParam.class);
        verify(apiInfoService, times(2)).addApiInfo(apiCaptor.capture());
        assertEquals("crud/1/demo/users/page", apiCaptor.getAllValues().get(0).getBaseInfo().getApiPath());
        assertEquals(1, apiCaptor.getAllValues().get(0).getBaseInfo().getPageSetup());
        assertEquals(1, apiCaptor.getAllValues().get(0).getSqlInfo().getPageSetup());
        assertEquals("app_key", apiCaptor.getAllValues().get(0).getBaseInfo().getAuthType());

        ArgumentCaptor<BaseApiCrudRecord> recordCaptor = ArgumentCaptor.forClass(BaseApiCrudRecord.class);
        verify(crudRecordMapper, times(2)).insert(recordCaptor.capture());
        assertEquals("PAGE", recordCaptor.getAllValues().get(0).getModuleCode());
        assertEquals(11L, recordCaptor.getAllValues().get(0).getApiId());
        assertEquals("ADD", recordCaptor.getAllValues().get(1).getModuleCode());
        assertEquals(12L, recordCaptor.getAllValues().get(1).getApiId());
    }

    @Test
    @DisplayName("模块已生成和路径冲突在预览阶段跳过，不重复创建")
    void previewSkipsGeneratedAndPathConflict() {
        BaseApiCrudRecord record = new BaseApiCrudRecord();
        record.setTableName("users");
        record.setModuleCode("PAGE");
        when(crudRecordMapper.selectBySchema(1, "demo")).thenReturn(List.of(record));
        when(apiInfoService.checkApiPath(isNull(), eq("crud/1/demo/users/add"), eq("POST"))).thenReturn(true);

        @SuppressWarnings("unchecked")
        Map<String, Object> result = service.preview(param("PAGE", "ADD"));

        assertEquals(0, result.get("readyCount"));
        assertEquals(2, result.get("skippedCount"));
        verify(apiInfoService, never()).addApiInfo(any());
    }
}
