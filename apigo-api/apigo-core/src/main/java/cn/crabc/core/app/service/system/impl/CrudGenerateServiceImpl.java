package cn.crabc.core.app.service.system.impl;

import cn.crabc.core.app.entity.BaseApiCrudRecord;
import cn.crabc.core.app.entity.BaseApiInfo;
import cn.crabc.core.app.entity.BaseApiParam;
import cn.crabc.core.app.entity.BaseApiSql;
import cn.crabc.core.app.entity.BaseDatasource;
import cn.crabc.core.app.entity.param.ApiInfoParam;
import cn.crabc.core.app.entity.param.CrudGenerateParam;
import cn.crabc.core.app.enums.CrudModule;
import cn.crabc.core.app.mapper.BaseApiCrudRecordMapper;
import cn.crabc.core.app.service.core.MetaDataQueryService;
import cn.crabc.core.app.service.system.ICrudGenerateService;
import cn.crabc.core.app.service.system.IBaseApiInfoService;
import cn.crabc.core.app.service.system.crud.CrudDialect;
import cn.crabc.core.app.service.system.crud.CrudSqlRenderer;
import cn.crabc.core.app.util.ResourceOwnerGuard;
import cn.crabc.core.app.util.UserContext;
import cn.crabc.core.datasource.driver.DataSourceManager;
import cn.crabc.core.datasource.enums.ErrorStatusEnum;
import cn.crabc.core.datasource.exception.CustomException;
import cn.crabc.core.spi.bean.Column;
import cn.crabc.core.spi.bean.Table;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * CRUD 快捷生成：元数据和路径都由服务端决定，只接受数据源、Schema、表名和模块编码。
 *
 * @author yuqf
 */
@Service
public class CrudGenerateServiceImpl implements ICrudGenerateService {

    private static final int MAX_TABLES = 20;
    private static final int MAX_APIS = 100;
    private static final Pattern PATH_PREFIX = Pattern.compile("^/[a-z0-9_-]+(?:/[a-z0-9_-]+)*$");

    @Autowired
    private ResourceOwnerGuard ownerGuard;
    @Autowired
    private MetaDataQueryService metaDataQueryService;
    @Autowired
    private IBaseApiInfoService apiInfoService;
    @Autowired
    private BaseApiCrudRecordMapper crudRecordMapper;

    @Override
    public List<Map<String, Object>> getModules() {
        List<Map<String, Object>> list = new ArrayList<>();
        for (CrudModule module : CrudModule.values()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("code", module.getCode());
            item.put("name", module.getLabel());
            item.put("category", module.getCategory());
            item.put("method", module.getMethod());
            item.put("action", module.getAction());
            item.put("defaultSelected", module.isDefaultSelected());
            list.add(item);
        }
        return list;
    }

    @Override
    public List<Map<String, Object>> getTables(Integer datasourceId, String schema, String keyword) {
        BaseDatasource ds = ownerGuard.assertDataSource(datasourceId);
        requireSchema(schema);
        String type = resolveType(ds);
        List<Table> tables = metaDataQueryService.getTables(String.valueOf(datasourceId), schema, type);
        Map<String, List<String>> generated = generatedModules(datasourceId, schema);
        String search = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        List<Map<String, Object>> result = new ArrayList<>();
        for (Table table : tables) {
            if (!isQueryableTable(table)) {
                continue;
            }
            String comment = table.getRemarks() == null ? "" : table.getRemarks();
            if (!search.isEmpty() && !table.getTableName().toLowerCase(Locale.ROOT).contains(search)
                    && !comment.toLowerCase(Locale.ROOT).contains(search)) {
                continue;
            }
            List<Column> columns = metaDataQueryService.getColumns(String.valueOf(datasourceId), schema,
                    table.getTableName(), type);
            boolean hasPk = columns.stream().anyMatch(c -> c.getPrimaryKeySeq() != null);
            CrudDialect dialect = CrudDialect.of(type);
            CrudSqlRenderer.TableInput input = new CrudSqlRenderer.TableInput(table.getTableName(), comment,
                    table.getTableType(), columns);
            int eligibleModules = 0;
            if (dialect != null) {
                for (CrudModule module : CrudModule.values()) {
                    if (CrudSqlRenderer.render(module, dialect, schema, input).eligible) {
                        eligibleModules++;
                    }
                }
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("tableName", table.getTableName());
            item.put("tableComment", comment);
            item.put("tableType", table.getTableType());
            item.put("columnCount", columns.size());
            item.put("hasPrimaryKey", hasPk);
            item.put("eligibleModuleCount", eligibleModules);
            item.put("generatedModules", generated.getOrDefault(table.getTableName(), List.of()));
            result.add(item);
        }
        return result;
    }

    @Override
    public Map<String, Object> preview(CrudGenerateParam param) {
        PlanResult plan = plan(param);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("readyCount", plan.readyCount());
        result.put("skippedCount", plan.skippedCount());
        result.put("tables", toPreviewTables(plan));
        return result;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> generate(CrudGenerateParam param) {
        PlanResult plan = plan(param);
        List<Map<String, Object>> created = new ArrayList<>();
        List<Map<String, Object>> skipped = new ArrayList<>();
        for (TablePlan table : plan.tables) {
            for (ItemPlan item : table.items) {
                if (item.reason != null) {
                    skipped.add(skippedItem(item));
                    continue;
                }
                try {
                    Long apiId = createApi(param, table, item);
                    saveRecord(param.getDatasourceId(), param.getSchema(), table.tableName, item.module, apiId);
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("apiId", apiId);
                    row.put("tableName", table.tableName);
                    row.put("moduleCode", item.module.getCode());
                    row.put("moduleName", item.module.getLabel());
                    row.put("apiName", item.apiName);
                    row.put("apiPath", item.apiPath);
                    row.put("apiMethod", item.module.getMethod());
                    created.add(row);
                } catch (DataIntegrityViolationException e) {
                    // 并发生成同一张表的同一模块时由唯一键兜底，整批回滚让用户重新预览
                    throw new CustomException(ErrorStatusEnum.PARAM_NOT_FOUNT.getCode(), "数据已更新，请重新预览");
                }
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("createdCount", created.size());
        result.put("skippedCount", skipped.size());
        result.put("created", created);
        result.put("skipped", skipped);
        return result;
    }

    private Long createApi(CrudGenerateParam param, TablePlan table, ItemPlan item) {
        CrudSqlRenderer.Rendered rendered = item.rendered;
        BaseApiInfo base = new BaseApiInfo();
        base.setApiName(item.apiName);
        base.setApiPath(item.apiPath);
        base.setApiMethod(item.module.getMethod());
        base.setAuthType("app_key");
        base.setGroupId(param.getGroupId());
        base.setResultType(rendered.resultType);
        base.setPageSetup(rendered.pageSetup);
        base.setSqlScript(rendered.sqlScript);

        BaseApiSql sql = new BaseApiSql();
        sql.setSqlScript(rendered.sqlScript);
        sql.setPageSetup(rendered.pageSetup);
        sql.setDatasourceId(param.getDatasourceId());
        sql.setSchemaName(param.getSchema());
        sql.setTableName(table.tableName);
        sql.setDatasourceType(item.datasourceType);

        ApiInfoParam apiParam = new ApiInfoParam();
        apiParam.setBaseInfo(base);
        apiParam.setSqlInfo(sql);
        apiParam.setRequestParam(toBaseParams(rendered.requestParams, param, table.tableName));
        apiParam.setResponseParam(toBaseParams(rendered.responseParams, param, table.tableName));
        return apiInfoService.addApiInfo(apiParam);
    }

    private List<BaseApiParam> toBaseParams(List<CrudSqlRenderer.ParamDef> defs, CrudGenerateParam param, String table) {
        List<BaseApiParam> list = new ArrayList<>();
        for (CrudSqlRenderer.ParamDef def : defs) {
            BaseApiParam p = new BaseApiParam();
            p.setParamName(def.paramName());
            p.setColumnName(def.columnName());
            p.setParamModel(def.paramModel());
            p.setRequired(def.required());
            p.setOperation(def.operation());
            p.setParamType(def.paramType());
            p.setDefaultValue(def.defaultValue());
            p.setParamDesc(def.paramDesc());
            p.setDatasourceId(param.getDatasourceId());
            p.setSchemaName(param.getSchema());
            p.setTableName(table);
            list.add(p);
        }
        return list;
    }

    private void saveRecord(Integer datasourceId, String schema, String table, CrudModule module, Long apiId) {
        BaseApiCrudRecord record = new BaseApiCrudRecord();
        record.setDatasourceId(datasourceId);
        record.setSchemaName(schema);
        record.setTableName(table);
        record.setModuleCode(module.getCode());
        record.setApiId(apiId);
        record.setCreateBy(UserContext.getUserId());
        record.setCreateTime(new Date());
        crudRecordMapper.insert(record);
    }

    private PlanResult plan(CrudGenerateParam param) {
        validateSelection(param);
        BaseDatasource ds = ownerGuard.assertDataSource(param.getDatasourceId());
        ownerGuard.assertGroup(param.getGroupId());
        String datasourceType = resolveType(ds);
        CrudDialect dialect = CrudDialect.of(datasourceType);
        String prefix = normalizePrefix(param.getPathPrefix());

        Map<String, List<String>> generated = generatedModules(param.getDatasourceId(), param.getSchema());
        Map<String, Set<String>> existing = new HashMap<>();
        for (Map.Entry<String, List<String>> entry : generated.entrySet()) {
            existing.put(entry.getKey(), new LinkedHashSet<>(entry.getValue()));
        }

        List<Table> metadataTables = metaDataQueryService.getTables(String.valueOf(param.getDatasourceId()),
                param.getSchema(), datasourceType);
        Map<String, Table> tableByName = new HashMap<>();
        for (Table table : metadataTables) {
            if (isQueryableTable(table)) {
                tableByName.put(table.getTableName(), table);
            }
        }

        Set<CrudModule> modules = parseModules(param.getModules());
        PlanResult plan = new PlanResult();
        Set<String> usedPaths = new LinkedHashSet<>();
        for (String tableName : new LinkedHashSet<>(param.getTables())) {
            TablePlan tablePlan = new TablePlan();
            tablePlan.tableName = tableName;
            tablePlan.generatedModules = generated.getOrDefault(tableName, List.of());
            Table meta = tableByName.get(tableName);
            if (meta == null) {
                tablePlan.error = "数据表不存在或已删除";
                addItemsWithoutTable(tablePlan, modules, "数据表不存在或已删除");
                plan.tables.add(tablePlan);
                continue;
            }
            tablePlan.tableComment = meta.getRemarks() == null ? "" : meta.getRemarks();
            tablePlan.tableType = meta.getTableType();
            List<Column> columns = metaDataQueryService.getColumns(String.valueOf(param.getDatasourceId()),
                    param.getSchema(), tableName, datasourceType);
            tablePlan.hasPrimaryKey = columns.stream().anyMatch(c -> c.getPrimaryKeySeq() != null);
            CrudSqlRenderer.TableInput input = new CrudSqlRenderer.TableInput(tableName, tablePlan.tableComment,
                    tablePlan.tableType, columns);

            for (CrudModule module : CrudModule.values()) {
                if (!modules.contains(module)) {
                    continue;
                }
                ItemPlan item = new ItemPlan();
                item.tableName = tableName;
                item.module = module;
                item.datasourceType = datasourceType;
                item.apiName = apiName(tablePlan, module);
                item.apiPath = buildPath(prefix, param.getDatasourceId(), param.getSchema(), tableName, module);
                if (dialect == null) {
                    item.reason = "当前数据源类型暂不支持生成接口";
                } else {
                    item.rendered = CrudSqlRenderer.render(module, dialect, param.getSchema(), input);
                    if (!item.rendered.eligible) {
                        item.reason = item.rendered.skipReason;
                    }
                }
                if (item.reason == null && existing.getOrDefault(tableName, Set.of()).contains(module.getCode())) {
                    item.reason = "该模块已生成";
                }
                if (item.reason == null) {
                    String key = module.getMethod() + " " + item.apiPath;
                    if (usedPaths.contains(key) || Boolean.TRUE.equals(apiInfoService.checkApiPath(null, item.apiPath, module.getMethod()))) {
                        item.reason = "接口路径已存在";
                    } else {
                        usedPaths.add(key);
                    }
                }
                tablePlan.items.add(item);
            }
            plan.tables.add(tablePlan);
        }
        if (plan.readyCount() > MAX_APIS) {
            throw new CustomException(ErrorStatusEnum.PARAM_NOT_FOUNT.getCode(),
                    "单次最多生成" + MAX_APIS + "个接口，请减少表或模块数量");
        }
        return plan;
    }

    private void addItemsWithoutTable(TablePlan tablePlan, Set<CrudModule> modules, String reason) {
        for (CrudModule module : CrudModule.values()) {
            if (!modules.contains(module)) {
                continue;
            }
            ItemPlan item = new ItemPlan();
            item.tableName = tablePlan.tableName;
            item.module = module;
            item.apiName = apiName(tablePlan, module);
            item.reason = reason;
            tablePlan.items.add(item);
        }
    }

    private String apiName(TablePlan table, CrudModule module) {
        String base = table.tableComment == null || table.tableComment.isBlank()
                ? table.tableName : table.tableComment.trim();
        String name = base + "-" + module.getLabel();
        return name.length() > 200 ? name.substring(0, 200) : name;
    }

    private String buildPath(String prefix, Integer datasourceId, String schema, String tableName, CrudModule module) {
        // 运行时按去掉前导斜杠的路径查找接口，入库必须使用同一规范
        String path = prefix + "/" + datasourceId + "/" + slug(schema) + "/" + slug(tableName) + "/" + module.getAction();
        return IBaseApiInfoService.normalizeApiPath(path);
    }

    /** URL 段只保留小写安全字符；发生清洗或截断时追加稳定短哈希，避免中文/大小写表名撞路径。 */
    static String slug(String raw) {
        String original = raw == null ? "" : raw;
        String lower = original.toLowerCase(Locale.ROOT);
        String cleaned = lower.replaceAll("[^a-z0-9_-]+", "-").replaceAll("-{2,}", "-")
                .replaceAll("^[-_]+|[-_]+$", "");
        boolean changed = !cleaned.equals(original);
        if (cleaned.length() > 40) {
            cleaned = cleaned.substring(0, 40).replaceAll("[-_]+$", "");
            changed = true;
        }
        if (cleaned.isEmpty()) {
            cleaned = "t";
            changed = true;
        }
        return changed ? cleaned + "-" + shortHash(original) : cleaned;
    }

    private static String shortHash(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 4; i++) {
                sb.append(String.format("%02x", digest[i]));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("计算路径哈希失败", e);
        }
    }

    private String normalizePrefix(String value) {
        if (value == null || value.isBlank()) {
            return "/crud";
        }
        String prefix = value.trim();
        if (!prefix.startsWith("/")) {
            prefix = "/" + prefix;
        }
        while (prefix.length() > 1 && prefix.endsWith("/")) {
            prefix = prefix.substring(0, prefix.length() - 1);
        }
        if (prefix.length() > 100 || !PATH_PREFIX.matcher(prefix).matches()) {
            throw new CustomException(ErrorStatusEnum.PARAM_NOT_FOUNT.getCode(),
                    "路径前缀须以/开头，只允许小写字母、数字、短横线、下划线和/");
        }
        return prefix;
    }

    private Set<CrudModule> parseModules(List<String> codes) {
        Set<CrudModule> modules = new LinkedHashSet<>();
        for (String code : codes) {
            try {
                modules.add(CrudModule.valueOf(code));
            } catch (Exception e) {
                throw new CustomException(ErrorStatusEnum.PARAM_NOT_FOUNT.getCode(), "不支持的接口模块：" + code);
            }
        }
        return modules;
    }

    private void validateSelection(CrudGenerateParam param) {
        if (param == null) {
            throw new CustomException(ErrorStatusEnum.PARAM_NOT_FOUNT.getCode(), "生成参数不能为空");
        }
        if (param.getDatasourceId() == null) {
            throw new CustomException(ErrorStatusEnum.PARAM_NOT_FOUNT.getCode(), "请选择数据源");
        }
        requireSchema(param.getSchema());
        if (param.getTables() == null || param.getTables().isEmpty()) {
            throw new CustomException(ErrorStatusEnum.PARAM_NOT_FOUNT.getCode(), "请选择数据表");
        }
        if (new LinkedHashSet<>(param.getTables()).size() > MAX_TABLES) {
            throw new CustomException(ErrorStatusEnum.PARAM_NOT_FOUNT.getCode(),
                    "单次最多选择" + MAX_TABLES + "张表");
        }
        for (String table : param.getTables()) {
            if (table == null || table.isBlank()) {
                throw new CustomException(ErrorStatusEnum.PARAM_NOT_FOUNT.getCode(), "数据表名称不能为空");
            }
        }
        if (param.getModules() == null || param.getModules().isEmpty()) {
            throw new CustomException(ErrorStatusEnum.PARAM_NOT_FOUNT.getCode(), "请至少选择一个接口模块");
        }
    }

    private void requireSchema(String schema) {
        if (schema == null || schema.isBlank()) {
            throw new CustomException(ErrorStatusEnum.PARAM_NOT_FOUNT.getCode(), "请选择Schema");
        }
    }

    private String resolveType(BaseDatasource ds) {
        String registered = DataSourceManager.getDataSourceType(String.valueOf(ds.getDatasourceId()));
        return registered != null ? registered : ds.getDatasourceType();
    }

    private boolean isQueryableTable(Table table) {
        if (table.getTableName() == null) {
            return false;
        }
        String type = table.getTableType() == null ? "" : table.getTableType().toUpperCase(Locale.ROOT);
        return "TABLE".equals(type) || "BASE TABLE".equals(type) || type.contains("VIEW");
    }

    private Map<String, List<String>> generatedModules(Integer datasourceId, String schema) {
        Map<String, List<String>> result = new LinkedHashMap<>();
        for (BaseApiCrudRecord record : crudRecordMapper.selectBySchema(datasourceId, schema)) {
            result.computeIfAbsent(record.getTableName(), k -> new ArrayList<>()).add(record.getModuleCode());
        }
        return result;
    }

    private List<Map<String, Object>> toPreviewTables(PlanResult plan) {
        List<Map<String, Object>> tables = new ArrayList<>();
        for (TablePlan table : plan.tables) {
            Map<String, Object> tableMap = new LinkedHashMap<>();
            tableMap.put("tableName", table.tableName);
            tableMap.put("tableComment", table.tableComment == null ? "" : table.tableComment);
            tableMap.put("tableType", table.tableType);
            tableMap.put("hasPrimaryKey", table.hasPrimaryKey);
            tableMap.put("generatedModules", table.generatedModules);
            if (table.error != null) {
                tableMap.put("error", table.error);
            }
            List<Map<String, Object>> items = new ArrayList<>();
            for (ItemPlan item : table.items) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("moduleCode", item.module.getCode());
                row.put("moduleName", item.module.getLabel());
                row.put("category", item.module.getCategory());
                row.put("apiMethod", item.module.getMethod());
                row.put("apiName", item.apiName);
                row.put("apiPath", item.apiPath);
                CrudSqlRenderer.Rendered rendered = item.rendered;
                row.put("eligible", item.reason == null);
                row.put("skipReason", item.reason);
                row.put("sqlScript", rendered == null ? null : rendered.sqlScript);
                row.put("pageSetup", rendered == null ? 0 : rendered.pageSetup);
                row.put("resultType", rendered == null ? null : rendered.resultType);
                row.put("requestParams", rendered == null ? List.of() : rendered.requestParams);
                row.put("responseParams", rendered == null ? List.of() : rendered.responseParams);
                items.add(row);
            }
            tableMap.put("items", items);
            tables.add(tableMap);
        }
        return tables;
    }

    private Map<String, Object> skippedItem(ItemPlan item) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("tableName", item.tableName);
        row.put("moduleCode", item.module.getCode());
        row.put("moduleName", item.module.getLabel());
        row.put("apiName", item.apiName);
        row.put("apiPath", item.apiPath);
        row.put("reason", item.reason);
        return row;
    }

    private static final class PlanResult {
        final List<TablePlan> tables = new ArrayList<>();

        int readyCount() {
            int count = 0;
            for (TablePlan table : tables) {
                for (ItemPlan item : table.items) {
                    if (item.reason == null) {
                        count++;
                    }
                }
            }
            return count;
        }

        int skippedCount() {
            int count = 0;
            for (TablePlan table : tables) {
                for (ItemPlan item : table.items) {
                    if (item.reason != null) {
                        count++;
                    }
                }
            }
            return count;
        }
    }

    private static final class TablePlan {
        String tableName;
        String tableComment;
        String tableType;
        boolean hasPrimaryKey;
        String error;
        List<String> generatedModules = List.of();
        final List<ItemPlan> items = new ArrayList<>();
    }

    private static final class ItemPlan {
        String tableName;
        CrudModule module;
        String datasourceType;
        String apiName;
        String apiPath;
        CrudSqlRenderer.Rendered rendered;
        String reason;
    }
}
