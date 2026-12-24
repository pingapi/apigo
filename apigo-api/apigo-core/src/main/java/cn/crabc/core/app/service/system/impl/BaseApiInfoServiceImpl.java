package cn.crabc.core.app.service.system.impl;

import cn.crabc.core.app.entity.*;
import cn.crabc.core.app.entity.dto.ApiInfoDTO;
import cn.crabc.core.app.entity.param.ApiInfoParam;
import cn.crabc.core.app.entity.param.ApiRateLimitParam;
import cn.crabc.core.app.entity.vo.ApiComboBoxVO;
import cn.crabc.core.app.entity.vo.ApiInfoVO;
import cn.crabc.core.app.entity.vo.ApiRateLimitVO;
import cn.crabc.core.app.entity.vo.BaseApiInfoVO;
import cn.crabc.core.app.enums.ApiStateEnum;
import cn.crabc.core.app.mapper.BaseApiInfoMapper;
import cn.crabc.core.app.mapper.BaseApiCrudRecordMapper;
import cn.crabc.core.app.mapper.BaseApiParamMapper;
import cn.crabc.core.app.mapper.BaseAppApiMapper;
import cn.crabc.core.app.mapper.BaseAppMapper;
import cn.crabc.core.app.service.system.IBaseApiInfoService;
import cn.crabc.core.datasource.constant.BaseConstant;
import cn.crabc.core.datasource.util.PageInfo;
import cn.crabc.core.app.util.ResourceOwnerGuard;
import cn.crabc.core.app.util.UserContext;
import cn.crabc.core.datasource.enums.ErrorStatusEnum;
import cn.crabc.core.datasource.exception.CustomException;
import cn.crabc.core.plugin.DataPluginConfigValidator;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.pagehelper.PageHelper;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * API基本信息 服务实现
 *
 * @author yuqf
 */
@Service
public class BaseApiInfoServiceImpl implements IBaseApiInfoService {

    /**
     * 允许的鉴权类型；与运行时 {@code AuthInterceptor} 的严格匹配保持一致，
     * 未知值在保存/发布期即被拒绝，避免运行时 fail-open。
     */
    private static final Set<String> ALLOWED_AUTH_TYPES = Set.of("none", "app_code", "app_key", "app_secret");

    @Autowired
    private BaseApiInfoMapper apiInfoMapper;
    @Autowired
    private BaseApiCrudRecordMapper crudRecordMapper;
    @Autowired
    private BaseAppMapper baseAppMapper;
    @Autowired
    private BaseAppApiMapper baseAppApiMapper;
    @Autowired
    private BaseApiParamMapper apiParamMapper;
    @Autowired
    @Qualifier("apiCache")
    Cache<String, ApiInfoDTO> apiInfoCache;
    @Autowired
    @Qualifier("apiMissCache")
    Cache<String, Boolean> apiMissCache;
    @Autowired
    private JsonMapper jsonMapper;
    @Autowired
    private ApiRateLimitService apiRateLimitService;
    @Autowired
    private DataPluginConfigValidator dataPluginConfigValidator;
    @Autowired
    private ResourceOwnerGuard ownerGuard;


    @Override
    public ApiInfoDTO getApiInfoCache(String method, String apiPath) {
        ApiInfoDTO apiInfo = apiInfoMapper.getApiDetail(method, apiPath);
        if (apiInfo == null) {
            return null;
        }
        fillTransactionDefault(apiInfo);
        // 应用
        List<BaseApp> appApis = baseAppMapper.selectApiApp(apiInfo.getApiId());
        // 请求参数
        List<BaseApiParam> baseApiParams = apiParamMapper.selectReqParams(apiInfo.getApiId());

        apiInfo.setAppList(appApis == null ? new ArrayList<>() : appApis);
        apiInfo.setRequestParams(baseApiParams == null ? new ArrayList<>() : baseApiParams);
        return apiInfo;
    }

    private void invalidateApiCache(String method, String apiPath) {
        if (method == null || apiPath == null || apiPath.isBlank()) {
            return;
        }
        String cacheKey = IBaseApiInfoService.buildCacheKey(method, apiPath);
        apiInfoCache.invalidate(cacheKey);
        // 负缓存必须一起清：发布前该路径被探测过（健康检查、爬虫、作者自测）会留下 miss 记录，
        // 只清正缓存的话新接口最长要等 60s TTL 过期才能访问
        apiMissCache.invalidate(cacheKey);
    }

    private void invalidateApiCache(BaseApiInfo apiInfo) {
        if (apiInfo == null) {
            return;
        }
        invalidateApiCache(apiInfo.getApiMethod(), apiInfo.getApiPath());
    }

    private BaseApiInfo getApiForCacheInvalidation(Long apiId) {
        if (apiId == null) {
            return null;
        }
        return apiInfoMapper.selectApiById(apiId);
    }

    @Override
    public List<ApiInfoDTO> getApiCache(Long apiId) {
        List<ApiInfoDTO> apiInfos = apiInfoMapper.selectApiDetail(apiId);
        if (apiInfos.isEmpty()) {
            return apiInfos;
        }
        // 应用
        List<BaseApp> appApis = baseAppMapper.selectApiApp(apiId);
        Map<Long, List<BaseApp>> appMap = appApis.stream().collect(Collectors.groupingBy(BaseApp::getApiId));
        // 请求参数
        List<BaseApiParam> baseApiParams = apiParamMapper.selectReqParams(apiId);
        Map<Long, List<BaseApiParam>> paramMap = baseApiParams.stream().collect(Collectors.groupingBy(BaseApiParam::getApiId));
        for (ApiInfoDTO api : apiInfos) {
            fillTransactionDefault(api);
            Long apiIdKey = api.getApiId();
            if (appMap.containsKey(apiIdKey)) {
                api.setAppList(appMap.get(apiIdKey));
            }
            if (paramMap.containsKey(apiIdKey)) {
                api.setRequestParams(paramMap.get(apiIdKey));
            }
        }
        return apiInfos;
    }

    @Override
    public PageInfo<BaseApiInfo> getApiPage(String apiName, String devType, int pageNum, int pageSize) {
        PageHelper.startPage(pageNum, pageSize);
        List<BaseApiInfo> list = apiInfoMapper.selectList(apiName, devType, ownerGuard.ownerScope());
        return new PageInfo<>(list, pageNum, pageSize);
    }

    @Override
    public List<BaseApiInfo> getApiList(String apiName) {
        return apiInfoMapper.selectList(apiName, null, ownerGuard.ownerScope());
    }

    @Override
    public List<ApiComboBoxVO> getApiListGroup(Integer groupId) {
        return apiInfoMapper.selectApiGroup(groupId, null);
    }

    @Override
    public List<ApiComboBoxVO> getApiListUser(String userId) {
        return apiInfoMapper.selectApiGroup(null, userId);
    }

    @Override
    public Boolean checkApiPath(Long apiId, String apiPath, String method) {
        Integer count = apiInfoMapper.checkApiPath(apiId, apiPath, method);
        return count > 0 ? true : false;
    }

    @Override
    public ApiRateLimitVO getRateLimit(Long apiId) {
        BaseApiInfo apiInfo = ownerGuard.assertApi(apiId);
        ApiRateLimitVO result = new ApiRateLimitVO();
        result.setApiId(apiInfo.getApiId());
        result.setApiName(apiInfo.getApiName());
        result.setApiMethod(apiInfo.getApiMethod());
        result.setApiPath(apiInfo.getApiPath());
        result.setLimitCount(apiInfo.getRateLimitCount());
        fillWindowDisplay(apiInfo.getRateLimitWindowSeconds(), result);
        return result;
    }

    @Override
    public Integer saveRateLimit(ApiRateLimitParam param) {
        if (param == null || param.getApiId() == null) {
            throw new CustomException(ErrorStatusEnum.PARAM_NOT_FOUNT.getCode(), "接口ID不能为空");
        }
        ownerGuard.assertApi(param.getApiId());
        BaseApiInfo oldApi = getApiForCacheInvalidation(param.getApiId());
        BaseApiInfo apiInfo = new BaseApiInfo();
        apiInfo.setApiId(param.getApiId());
        apiInfo.setUpdateTime(new Date());
        apiInfo.setUpdateBy(UserContext.getUserId());
        if (!isClearRateLimit(param)) {
            apiInfo.setRateLimitWindowSeconds(parseWindowSeconds(param));
            apiInfo.setRateLimitCount(parseLimitCount(param));
        }
        Integer result = apiInfoMapper.updateRateLimit(apiInfo);
        invalidateApiCache(oldApi);
        apiRateLimitService.invalidate(oldApi.getApiMethod(), oldApi.getApiPath());
        return result;
    }

    @Override
    public BaseApiInfoVO getApiDetail(Long apiId) {
        BaseApiInfoVO apiInfo = apiInfoMapper.selectBaseApi(apiId);
        fillTransactionDefault(apiInfo);
        return apiInfo;
    }

    @Override
    public ApiInfoVO getApiInfo(Long apiId) {
        // 详情包含 sql_script 等敏感内容，必须校验归属
        BaseApiInfo baseApiInfo = ownerGuard.assertApi(apiId);
        ApiInfoVO result = new ApiInfoVO();
        fillTransactionDefault(baseApiInfo);
        if (ApiStateEnum.RELEASE.getName().equals(baseApiInfo.getApiStatus()) && hasDraft(baseApiInfo)) {
            result = buildApiInfoVO(readDraftContent(baseApiInfo.getDraftContent()), true);
            result.getBaseInfo().setApiId(apiId);
            result.getBaseInfo().setApiStatus(ApiStateEnum.RELEASE.getName());
            result.getBaseInfo().setEnabled(baseApiInfo.getEnabled());
            return result;
        }
        BaseApiSql baseApiSql = new BaseApiSql();
        BeanUtils.copyProperties(baseApiInfo, baseApiSql);
        result.setSqlInfo(baseApiSql);
        baseApiInfo.setPageSetup(baseApiSql.getPageSetup());
        result.setBaseInfo(baseApiInfo);
        result.setQueryEngine("jdbc");
        List<BaseApiParam> baseApiParams = apiParamMapper.selectList(apiId);
        if (!baseApiParams.isEmpty()) {
            Map<String, List<BaseApiParam>> map = baseApiParams.stream().collect(Collectors.groupingBy(BaseApiParam::getParamModel));
            result.setRequestParam(map.get("request") == null ? new ArrayList<>() : map.get("request"));
            result.setResponseParam(map.get("response") == null ? new ArrayList<>() : map.get("response"));
        }
        return result;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long addApiInfo(ApiInfoParam params) {
        validatePluginConfig(params.getBaseInfo());
        validateScriptTimeout(params.getBaseInfo());
        Date date = new Date();
        BaseApiInfo api = params.getBaseInfo();
        BaseApiSql sql = params.getSqlInfo();
        // 不允许把接口挂到他人（或已删除）的数据源上
        this.assertDatasourceAccessible(sql == null ? null : sql.getDatasourceId());
        this.validateAuthType(api);
        // 新建接口必须显式声明鉴权类型，避免运行时对空值做模糊判断
        this.fillAuthTypeDefault(api);
        api.setApiStatus(ApiStateEnum.EDIT.getName());
        api.setEnabled(0);
        api.setApiType("SQL");
        api.setDatasourceId(sql.getDatasourceId());
        api.setSchemaName(sql.getSchemaName());
        api.setTableName(sql.getTableName());
        api.setDatasourceType(sql.getDatasourceType());
        api.setSqlScript(sql.getSqlScript());
        api.setPageSetup(sql.getPageSetup());
        fillTransactionDefault(api);
        fillScriptTimeoutDefault(api);
        api.setCreateTime(date);
        api.setUpdateTime(date);
        api.setCreateBy(UserContext.getUserId());
        if (api.getGroupId() == null) {
            api.setGroupId(1);
        }
        apiInfoMapper.insertApiInfo(api);
        // 参数
        this.insertApiParams(params.getRequestParam(),params.getResponseParam(),api.getApiId());
        return api.getApiId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long updateApiInfo(ApiInfoParam params) {
        validatePluginConfig(params.getBaseInfo());
        validateScriptTimeout(params.getBaseInfo());
        Long apiId = params.getBaseInfo().getApiId();
        ownerGuard.assertApi(apiId);
        this.assertDatasourceAccessible(params.getSqlInfo() == null ? null : params.getSqlInfo().getDatasourceId());
        // 局部更新未传 authType 时不做默认填充，避免把已配置的鉴权改成"无认证"
        this.validateAuthType(params.getBaseInfo());
        BaseApiInfo previousApi = getApiForCacheInvalidation(apiId);
        if (ApiStateEnum.RELEASE.getName().equals(previousApi.getApiStatus())) {
            saveDraftContent(apiId, params, previousApi);
            return apiId;
        }
        BaseApiInfo api = params.getBaseInfo();
        BaseApiSql sql = params.getSqlInfo();
        Date updateTime = new Date();
        api.setApiStatus(ApiStateEnum.EDIT.getName());
        api.setEnabled(0);
        api.setDatasourceId(sql.getDatasourceId());
        api.setSchemaName(sql.getSchemaName());
        api.setTableName(sql.getTableName());
        api.setDatasourceType(sql.getDatasourceType());
        api.setSqlScript(sql.getSqlScript());
        fillTransactionDefault(api);
        fillScriptTimeoutDefault(api);
        api.setUpdateTime(updateTime);
        api.setUpdateBy(UserContext.getUserId());
        apiInfoMapper.updateApiInfo(api);
        apiParamMapper.delete(apiId);
        // 参数
        this.insertApiParams(params.getRequestParam(),params.getResponseParam(), api.getApiId());
        invalidateApiCache(previousApi);
        invalidateApiCache(api);
        return apiId;
    }

    @Override
    public Integer updateApiState(Long apiId, String status, Integer enabled) {
        ownerGuard.assertApi(apiId);
        BaseApiInfo previousApi = getApiForCacheInvalidation(apiId);
        BaseApiInfo baseApiInfo = new BaseApiInfo();
        baseApiInfo.setApiId(apiId);
        baseApiInfo.setUpdateTime(new Date());
        baseApiInfo.setUpdateBy(UserContext.getUserId());
        if (status != null && !"".equals(status)) {
            baseApiInfo.setApiStatus(status);
        }
        if (enabled != null) {
            baseApiInfo.setEnabled(enabled);
        }
        apiInfoMapper.updateApiState(baseApiInfo);
        invalidateApiCache(previousApi);
        return 1;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Integer deleteApi(Long apiId, String userId) {
        ownerGuard.assertApi(apiId);
        BaseApiInfo previousApi = getApiForCacheInvalidation(apiId);
        // 管理员传 null 表示不限归属，普通用户由 SQL 再兜一层 create_by
        Integer result = apiInfoMapper.deleteApiInfo(apiId, ownerGuard.ownerScope());
        if (result != null && result > 0) {
            // 同事务清掉快捷生成记录，避免孤儿记录占住唯一键
            crudRecordMapper.deleteByApiId(apiId);
        }
        invalidateApiCache(previousApi);
        return result;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long apiPublish(ApiInfoParam apiInfoParam) {
        Long apiId = apiInfoParam.getBaseInfo().getApiId();
        BaseApiInfo oldApiInfo = ownerGuard.assertApi(apiId);
        BaseApiInfo previousApi = copyApiInfo(oldApiInfo);
        boolean publishDraft = ApiStateEnum.RELEASE.getName().equals(oldApiInfo.getApiStatus()) && hasDraft(oldApiInfo);
        ApiInfoParam publishParam = publishDraft ? readDraftContent(oldApiInfo.getDraftContent()) : apiInfoParam;
        Date updateTime = new Date();
        BaseApiInfo api = publishDraft ? publishParam.getBaseInfo() : oldApiInfo;
        BaseApiSql sql = publishDraft ? publishParam.getSqlInfo() : null;
        api.setApiId(apiId);
        api.setEnabled(1);
        api.setParentId(0L);
        api.setReleaseTime(updateTime);
        api.setUpdateTime(updateTime);
        api.setUpdateBy(UserContext.getUserId());
        api.setApiStatus(ApiStateEnum.RELEASE.getName());
        if (sql != null) {
            api.setDatasourceId(sql.getDatasourceId());
            api.setSchemaName(sql.getSchemaName());
            api.setTableName(sql.getTableName());
            api.setDatasourceType(sql.getDatasourceType());
            api.setSqlScript(sql.getSqlScript());
            api.setPageSetup(sql.getPageSetup());
        }
        fillTransactionDefault(api);
        fillScriptTimeoutDefault(api);
        this.assertDatasourceAccessible(api.getDatasourceId());
        this.validateAuthType(api);
        apiInfoMapper.updateApiInfo(api);
        if (publishDraft) {
            apiParamMapper.delete(apiId);
            this.insertApiParams(publishParam.getRequestParam(), publishParam.getResponseParam(), apiId);
            apiInfoMapper.updateDraftContent(apiId, null, UserContext.getUserId());
        }
        invalidateApiCache(previousApi);
        invalidateApiCache(api);
        return apiId;
    }

    @Override
    public PageInfo getNotChooseApi(Long appId, Integer pageNum, Integer pageSize) {
        // 候选列表只能来自当前用户自己的已发布接口，避免泄露他人接口名与路径
        ownerGuard.assertApp(appId);
        List<ApiComboBoxVO> allApi = apiInfoMapper.selectApiGroup(null, ownerGuard.ownerScope()).stream()
                .filter(api -> ApiStateEnum.RELEASE.getName().equals(api.getApiStatus()))
                .collect(Collectors.toList());
        List<ApiComboBoxVO> appApis = apiInfoMapper.selectApiApp(appId);
        Set<Long> boundApiIds = appApis.stream().map(ApiComboBoxVO::getApiId).collect(Collectors.toSet());
        allApi.removeIf(api -> boundApiIds.contains(api.getApiId()));
        return new PageInfo<>(allApi, pageNum, pageSize);
    }

    @Override
    public PageInfo getChooseApi(Long appId, Integer pageNum, Integer pageSize) {
        ownerGuard.assertApp(appId);
        List<ApiComboBoxVO> list = apiInfoMapper.selectApiApp(appId);
        return new PageInfo<>(list, pageNum, pageSize);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Integer addChooseApi(BaseAppApi appApi) {
        // 应用与接口都必须归属当前用户，否则等于跨租户越权绑定
        ownerGuard.assertApp(appApi.getAppId());
        ownerGuard.assertApisOwnedAndReleased(appApi.getApiIds());
        String userId = UserContext.getUserId();
        baseAppApiMapper.delete(appApi.getAppId(), userId);

        if (appApi.getApiIds() == null || appApi.getApiIds().size() == 0) {
            return 1;
        }
        Date time = new Date();
        List<BaseAppApi> list = new ArrayList<>();
        for (Long apiId : appApi.getApiIds()) {
            BaseAppApi a = new BaseAppApi();
            a.setAppId(appApi.getAppId());
            a.setApiId(apiId);
            a.setCreateBy(userId);
            a.setCreateTime(time);
            list.add(a);
        }
        baseAppApiMapper.insert(list);
        apiInfoCache.invalidateAll();
        return 1;
    }

    @Override
    public Integer destroyApiInfo(Long apiId) {
        ownerGuard.assertApi(apiId);
        String userId = UserContext.getUserId();
        BaseApiInfo previousApi = getApiForCacheInvalidation(apiId);

        BaseApiInfo baseApiInfo = new BaseApiInfo();
        baseApiInfo.setUpdateTime(new Date());
        baseApiInfo.setUpdateBy(userId);
        baseApiInfo.setApiStatus(ApiStateEnum.DESTROY.getName());
        baseApiInfo.setApiId(apiId);
        apiInfoMapper.updateApiState(baseApiInfo);
        crudRecordMapper.deleteByApiId(apiId);
        invalidateApiCache(previousApi);
        return 1;
    }

    /**
     * api信息历史发布版本存档
     *
     * @param apiInfo
     */
    public void insertHistory(BaseApiInfo apiInfo) {
        Long apiId = apiInfo.getApiId();
        Date updateTime = new Date();
        apiInfo.setApiStatus(ApiStateEnum.HISTORY.getName());
        apiInfo.setParentId(apiId);
        apiInfo.setApiPath(apiInfo.getApiPath() + "/" + apiInfo.getVersion());
        apiInfo.setUpdateTime(updateTime);
        apiInfo.setApiId(null);
        apiInfoMapper.insertApiInfo(apiInfo);
    }

    /**
     * 新增API参数
     * @param requestParams
     * @param responseParams
     */
    private void insertApiParams(List<BaseApiParam> requestParams, List<BaseApiParam> responseParams, Long apiId){
        List<BaseApiParam> params = new ArrayList<>();
        if (requestParams != null && requestParams.size() > 0) {
            params.addAll(requestParams);
        }
        if (responseParams != null && responseParams.size() > 0) {
            params.addAll(responseParams);
        }
        if (params.size() > 0) {
            apiParamMapper.insertBatch(params,apiId);
        }
    }

    private boolean hasDraft(BaseApiInfo apiInfo) {
        return apiInfo.getDraftContent() != null && !apiInfo.getDraftContent().isBlank();
    }

    private void saveDraftContent(Long apiId, ApiInfoParam params, BaseApiInfo publishedApi) {
        BaseApiInfo draftBaseInfo = params.getBaseInfo();
        draftBaseInfo.setApiId(apiId);
        draftBaseInfo.setApiStatus(ApiStateEnum.RELEASE.getName());
        draftBaseInfo.setEnabled(publishedApi.getEnabled());
        fillTransactionDefault(draftBaseInfo);
        fillScriptTimeoutDefault(draftBaseInfo);
        if (params.getSqlInfo() != null) {
            params.getSqlInfo().setApiId(apiId);
        }
        try {
            apiInfoMapper.updateDraftContent(apiId, jsonMapper.writeValueAsString(params), UserContext.getUserId());
        } catch (Exception e) {
            throw new CustomException(ErrorStatusEnum.SYSTEM_ERROR.getCode(), "暂存接口信息失败");
        }
    }

    private ApiInfoParam readDraftContent(String draftContent) {
        try {
            return jsonMapper.readValue(draftContent, ApiInfoParam.class);
        } catch (Exception e) {
            throw new CustomException(ErrorStatusEnum.SYSTEM_ERROR.getCode(), "读取暂存接口信息失败");
        }
    }

    private ApiInfoVO buildApiInfoVO(ApiInfoParam params, boolean hasDraft) {
        ApiInfoVO result = new ApiInfoVO();
        BaseApiInfo baseInfo = params.getBaseInfo() == null ? new BaseApiInfo() : params.getBaseInfo();
        fillTransactionDefault(baseInfo);
        result.setBaseInfo(baseInfo);
        result.setSqlInfo(params.getSqlInfo() == null ? new BaseApiSql() : params.getSqlInfo());
        result.setRequestParam(params.getRequestParam() == null ? new ArrayList<>() : params.getRequestParam());
        result.setResponseParam(params.getResponseParam() == null ? new ArrayList<>() : params.getResponseParam());
        result.setQueryEngine(params.getQueryEngine() == null ? "jdbc" : params.getQueryEngine());
        result.setHasDraft(hasDraft);
        return result;
    }

    /**
     * 事务开关对旧数据和旧草稿保持向后兼容：缺省按关闭处理，避免空值被执行层误判。
     *
     * @param apiInfo API基本信息
     */
    private void fillTransactionDefault(BaseApiInfo apiInfo) {
        if (apiInfo != null && apiInfo.getTransactionEnabled() == null) {
            apiInfo.setTransactionEnabled(0);
        }
    }

    /**
     * 脚本超时时间只在显式配置时校验，空值或0表示沿用平台默认。
     *
     * @param apiInfo API基本信息
     */
    private void validateScriptTimeout(BaseApiInfo apiInfo) {
        if (apiInfo == null || apiInfo.getScriptTimeoutSeconds() == null || apiInfo.getScriptTimeoutSeconds() == 0) {
            return;
        }
        Integer timeout = apiInfo.getScriptTimeoutSeconds();
        if (timeout < BaseConstant.MIN_SCRIPT_TIMEOUT_SECONDS || timeout > BaseConstant.MAX_SCRIPT_TIMEOUT_SECONDS) {
            throw new CustomException(ErrorStatusEnum.PARAM_NOT_FOUNT.getCode(),
                "脚本超时时间需在" + BaseConstant.MIN_SCRIPT_TIMEOUT_SECONDS
                    + "-" + BaseConstant.MAX_SCRIPT_TIMEOUT_SECONDS + "秒之间");
        }
    }

    /**
     * 落库统一用0表示未配置，保证清空超时时间后更新语句也能覆盖旧值。
     *
     * @param apiInfo API基本信息
     */
    private void fillScriptTimeoutDefault(BaseApiInfo apiInfo) {
        if (apiInfo != null && apiInfo.getScriptTimeoutSeconds() == null) {
            apiInfo.setScriptTimeoutSeconds(0);
        }
    }

    /**
     * 数据插件配置校验：拦截非法配置，避免"保存成功但运行时静默失效"
     *
     * @param api 接口基本信息
     */
    private void validatePluginConfig(BaseApiInfo api) {
        if (api == null) {
            return;
        }
        try {
            dataPluginConfigValidator.validate(api.getPluginConfig());
        } catch (IllegalArgumentException e) {
            throw new CustomException(ErrorStatusEnum.PARAM_NOT_FOUNT.getCode(), e.getMessage());
        }
    }

    /**
     * 限流弹框允许三个字段同时为空，表示清空当前接口限流配置。
     */
    private boolean isClearRateLimit(ApiRateLimitParam param) {
        return param.getWindowValue() == null
                && (param.getWindowUnit() == null || param.getWindowUnit().isBlank())
                && param.getLimitCount() == null;
    }

    /**
     * 限流窗口统一落库为秒，避免执行链路反复处理单位换算。
     */
    private Integer parseWindowSeconds(ApiRateLimitParam param) {
        if (param.getWindowValue() == null || param.getWindowValue() <= 0
                || param.getWindowUnit() == null || param.getWindowUnit().isBlank()) {
            throw new CustomException(ErrorStatusEnum.PARAM_NOT_FOUNT.getCode(), "限流时间窗口不能为空");
        }
        String unit = param.getWindowUnit().toUpperCase();
        return switch (unit) {
            case "SECOND" -> param.getWindowValue();
            case "MINUTE" -> param.getWindowValue() * 60;
            case "HOUR" -> param.getWindowValue() * 3600;
            default -> throw new CustomException(ErrorStatusEnum.FORBID_OPERATE.getCode(), "限流时间单位无效");
        };
    }

    /**
     * 请求次数必须为正数，窗口和次数任一缺失都不能形成有效限流规则。
     */
    private Integer parseLimitCount(ApiRateLimitParam param) {
        if (param.getLimitCount() == null || param.getLimitCount() <= 0) {
            throw new CustomException(ErrorStatusEnum.PARAM_NOT_FOUNT.getCode(), "限流请求次数不能为空");
        }
        return param.getLimitCount();
    }

    /**
     * 回显时优先使用能整除的最大常用单位，保持页面展示简洁。
     */
    private void fillWindowDisplay(Integer windowSeconds, ApiRateLimitVO result) {
        if (windowSeconds == null || windowSeconds <= 0) {
            return;
        }
        if (windowSeconds % 3600 == 0) {
            result.setWindowValue(windowSeconds / 3600);
            result.setWindowUnit("HOUR");
        } else if (windowSeconds % 60 == 0) {
            result.setWindowValue(windowSeconds / 60);
            result.setWindowUnit("MINUTE");
        } else {
            result.setWindowValue(windowSeconds);
            result.setWindowUnit("SECOND");
        }
    }

    /**
     * 详情VO直接返回给前端，旧接口没有事务字段时统一回填关闭状态。
     *
     * @param apiInfo API详情VO
     */
    private void fillTransactionDefault(BaseApiInfoVO apiInfo) {
        if (apiInfo != null && apiInfo.getTransactionEnabled() == null) {
            apiInfo.setTransactionEnabled(0);
        }
    }

    /**
     * 接口只能绑定自己（或管理员）的数据源：防止把 SQL 指向他人库。
     *
     * @param datasourceId 数据源ID，允许为空（新建未选数据源）
     */
    private void assertDatasourceAccessible(Integer datasourceId) {
        if (datasourceId == null) {
            return;
        }
        ownerGuard.assertDataSource(datasourceId);
    }

    /**
     * 鉴权类型校验与归一：历史别名（code/secret）保存时顺手改写为新值，存量数据逐步收敛。
     *
     * @param api 接口基本信息（authType 为空时跳过，由调用方决定是否填充默认值）
     */
    private void validateAuthType(BaseApiInfo api) {
        if (api == null || api.getAuthType() == null || api.getAuthType().isBlank()) {
            return;
        }
        String normalized = api.getAuthType().trim().toLowerCase();
        normalized = switch (normalized) {
            case "code" -> "app_code";
            case "secret" -> "app_secret";
            default -> normalized;
        };
        if (!ALLOWED_AUTH_TYPES.contains(normalized)) {
            throw new CustomException(ErrorStatusEnum.PARAM_NOT_FOUNT.getCode(),
                    "不支持的鉴权类型：" + api.getAuthType() + "，可选 none / app_code / app_key / app_secret");
        }
        api.setAuthType(normalized);
    }

    /**
     * 新建接口未选择鉴权类型时显式落成 none（无认证），保持既有产品语义。
     *
     * @param api 接口基本信息
     */
    private void fillAuthTypeDefault(BaseApiInfo api) {
        if (api != null && (api.getAuthType() == null || api.getAuthType().isBlank())) {
            api.setAuthType("none");
        }
    }

    private BaseApiInfo copyApiInfo(BaseApiInfo apiInfo) {
        BaseApiInfo copy = new BaseApiInfo();
        BeanUtils.copyProperties(apiInfo, copy);
        return copy;
    }
}
