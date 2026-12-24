package cn.crabc.core.app.entity;

import lombok.Getter;
import lombok.Setter;

import java.util.Date;

/**
 * CRUD 快捷创建记录：一张表的一个模块已生成到哪个接口。
 *
 * @author yuqf
 */
@Getter
@Setter
public class BaseApiCrudRecord {

    private Long recordId;
    private Integer datasourceId;
    private String schemaName;
    private String tableName;
    private String moduleCode;
    private Long apiId;
    private String createBy;
    private Date createTime;
}
