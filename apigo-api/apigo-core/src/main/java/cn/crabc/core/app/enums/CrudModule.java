package cn.crabc.core.app.enums;

/**
 * CRUD 快捷创建内置模块，顺序即界面展示与生成顺序。
 *
 * @author yuqf
 */
public enum CrudModule {
    PAGE("分页查询", "query", "GET", "page", true),
    LIST("列表查询", "query", "GET", "list", true),
    DETAIL("详情查询", "query", "GET", "detail", true),
    CONDITION("条件查询", "query", "GET", "query", true),
    ADD("新增", "write", "POST", "add", false),
    UPDATE("修改", "write", "PUT", "update", false),
    DELETE("删除", "write", "DELETE", "delete", false),
    BATCH_ADD("批量新增", "write", "POST", "batchAdd", false),
    BATCH_DELETE("批量删除", "write", "DELETE", "batchDelete", false);

    private final String label;
    private final String category;
    private final String method;
    private final String action;
    private final boolean defaultSelected;

    CrudModule(String label, String category, String method, String action, boolean defaultSelected) {
        this.label = label;
        this.category = category;
        this.method = method;
        this.action = action;
        this.defaultSelected = defaultSelected;
    }

    public String getCode() {
        return name();
    }

    public String getLabel() {
        return label;
    }

    public String getCategory() {
        return category;
    }

    public String getMethod() {
        return method;
    }

    public String getAction() {
        return action;
    }

    public boolean isDefaultSelected() {
        return defaultSelected;
    }

    public boolean isQuery() {
        return "query".equals(category);
    }

    public boolean write() {
        return "write".equals(category);
    }
}
