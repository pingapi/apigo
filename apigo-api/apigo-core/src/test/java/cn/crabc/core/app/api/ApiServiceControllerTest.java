package cn.crabc.core.app.api;

import cn.crabc.core.app.entity.BaseApiParam;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * API 请求参数校验与类型转换测试。
 *
 * @author yuqf
 */
class ApiServiceControllerTest {

    private final ApiServiceController controller = new ApiServiceController();

    private BaseApiParam param(String name, String type, String required) {
        BaseApiParam param = new BaseApiParam();
        param.setParamName(name);
        param.setParamType(type);
        param.setRequired(required);
        return param;
    }

    @Test
    void intQueryParamIsParsedAndWrittenBack() {
        Map<String, Object> params = new HashMap<>();
        params.put("id", "42");

        assertTrue(controller.checkParams(List.of(param("id", "Int", "Y")), params));
        assertEquals(42L, params.get("id"));
    }

    @Test
    void invalidNumberAndEmptyRequiredListAreRejected() {
        Map<String, Object> invalid = new HashMap<>();
        invalid.put("id", "abc");
        assertFalse(controller.checkParams(List.of(param("id", "Int", "Y")), invalid));

        Map<String, Object> empty = new HashMap<>();
        empty.put("list", List.of());
        assertFalse(controller.checkParams(List.of(param("list", "Object", "Y")), empty));
    }

    @Test
    void numberArrayAndDateAreConvertedToJdbcTypes() {
        Map<String, Object> ids = new HashMap<>();
        ids.put("ids", "2,3");
        assertTrue(controller.checkParams(List.of(param("ids", "NumberArray", "Y")), ids));
        assertEquals(List.of(2L, 3L), ids.get("ids"));

        Map<String, Object> date = new HashMap<>();
        date.put("createdAt", "2026-12-24T19:00:38");
        assertTrue(controller.checkParams(List.of(param("createdAt", "Date", "Y")), date));
        assertTrue(date.get("createdAt") instanceof java.sql.Timestamp);
        assertEquals("2026-12-24 19:00:38.0", date.get("createdAt").toString());
    }
}
