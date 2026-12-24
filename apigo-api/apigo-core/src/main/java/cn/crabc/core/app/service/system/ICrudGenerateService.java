package cn.crabc.core.app.service.system;

import cn.crabc.core.app.entity.param.CrudGenerateParam;

import java.util.List;
import java.util.Map;

/**
 * CRUD 通用接口快捷生成。
 *
 * @author yuqf
 */
public interface ICrudGenerateService {

    /** 内置模块目录，不返回模板源码。 */
    List<Map<String, Object>> getModules();

    /** 数据源+Schema 下可选的表和生成状态。 */
    List<Map<String, Object>> getTables(Integer datasourceId, String schema, String keyword);

    /** 只计算并返回预览，不写库。 */
    Map<String, Object> preview(CrudGenerateParam param);

    /** 重新计算并事务内生成，返回实际创建结果。 */
    Map<String, Object> generate(CrudGenerateParam param);
}
