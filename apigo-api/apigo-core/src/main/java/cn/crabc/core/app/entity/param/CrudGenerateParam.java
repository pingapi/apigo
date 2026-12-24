package cn.crabc.core.app.entity.param;

import lombok.Getter;
import lombok.Setter;

import java.util.List;

/**
 * CRUD 快捷创建预览/生成入参，只接受选择项，不接受前端 SQL 或字段清单。
 *
 * @author yuqf
 */
@Getter
@Setter
public class CrudGenerateParam {

    private Integer datasourceId;
    private String schema;
    private List<String> tables;
    private List<String> modules;
    private Integer groupId;
    private String pathPrefix;
}
