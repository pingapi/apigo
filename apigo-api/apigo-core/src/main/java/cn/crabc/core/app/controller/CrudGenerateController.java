package cn.crabc.core.app.controller;

import cn.crabc.core.app.entity.param.CrudGenerateParam;
import cn.crabc.core.app.service.system.ICrudGenerateService;
import cn.crabc.core.app.util.Result;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * CRUD 通用接口快捷生成。
 *
 * @author yuqf
 */
@RestController
@RequestMapping("/api/box/sys/api/crud")
public class CrudGenerateController {

    @Autowired
    private ICrudGenerateService crudGenerateService;

    @GetMapping("/modules")
    public Result modules() {
        return Result.success(crudGenerateService.getModules());
    }

    @GetMapping("/tables")
    public Result tables(@RequestParam("datasourceId") Integer datasourceId,
                         @RequestParam("schema") String schema,
                         @RequestParam(required = false) String keyword) {
        List<Map<String, Object>> list = crudGenerateService.getTables(datasourceId, schema, keyword);
        return Result.success(list);
    }

    @PostMapping("/preview")
    public Result preview(@RequestBody CrudGenerateParam param) {
        return Result.success(crudGenerateService.preview(param));
    }

    @PostMapping("/generate")
    public Result generate(@RequestBody CrudGenerateParam param) {
        return Result.success(crudGenerateService.generate(param));
    }
}
