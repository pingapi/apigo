package cn.crabc.core.app.mapper;

import cn.crabc.core.app.entity.BaseApiCrudRecord;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * CRUD 快捷创建记录 Mapper。
 *
 * @author yuqf
 */
@Mapper
public interface BaseApiCrudRecordMapper {

    /** 只返回接口仍存在的记录，已删除接口不占用生成状态。 */
    List<BaseApiCrudRecord> selectBySchema(@Param("datasourceId") Integer datasourceId,
                                           @Param("schemaName") String schemaName);

    Integer insert(BaseApiCrudRecord record);

    Integer deleteByApiId(@Param("apiId") Long apiId);
}
