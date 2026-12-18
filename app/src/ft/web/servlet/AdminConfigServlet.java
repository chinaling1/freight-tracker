package ft.web.servlet;  // 包声明：Web 层

import ft.web.support.Web;

import ft.web.support.BaseServlet;

import java.io.IOException;  // 导入 IOException
import java.util.HashMap;  // 导入 HashMap：字段定义表单
import java.util.LinkedHashMap;  // 导入 LinkedHashMap：有序页面模型
import java.util.List;  // 导入 List：占位方法返回类型
import java.util.Map;  // 导入 Map

import javax.servlet.ServletException;  // 导入 ServletException
import javax.servlet.http.HttpServletRequest;  // 导入 HttpServletRequest
import javax.servlet.http.HttpServletResponse;  // 导入 HttpServletResponse

import ft.store.system.ConfigStore;  // 导入 ConfigStore：字典/视图/打印/规则
import ft.store.customer.CustomFieldStore;  // 导入 CustomFieldStore：自定义字段

/** 自定义能力管理：自定义字段、数据字典、列表视图、表单布局、打印模板、提醒规则。 */
public final class AdminConfigServlet extends BaseServlet {  // 类：自定义能力管理（字段/字典/视图/表单/打印/提醒）

    private static final long serialVersionUID = 1L;  // 序列化版本号

    protected void doGet(HttpServletRequest req, HttpServletResponse res)  // 查：配置页读取入口（字段/字典/视图/打印/规则）
            throws ServletException, IOException {  // 声明容器/IO 异常
        try {  // 统一异常转 error 页
            String cid = Web.companyId(req);  // 当前公司 id
            String tab = Web.param(req, "tab", "fields");  // 选项卡，默认 fields
            String entity = Web.param(req, "entity", "core.customers");  // 实体名，默认客户

            Map<String, Object> m = new LinkedHashMap<String, Object>();  // 页面模型
            m.put("title", title());  // 页面标题
            m.put("tab", tab);  // 当前选项卡
            m.put("entity", entity);  // 当前实体
            m.put("flash", Web.takeFlash(req));  // 一次性提示

            if ("fields".equals(tab)) {  // 选项卡：自定义字段
                m.put("fields", CustomFieldStore.listFields(cid, entity));  // 字段定义列表
            } else if ("dict".equals(tab)) {  // 选项卡：数据字典
                m.put("dicts", ConfigStore.dictionaries(cid));  // 字典表列表
                m.put("items", ConfigStore.dictItems(Web.param(req, "dict", "CUSTOMER_STATUS"), cid));  // 当前字典的字典项
                m.put("dict", Web.param(req, "dict", "CUSTOMER_STATUS"));  // 当前字典编码
            } else if ("views".equals(tab)) {  // 选项卡：列表视图
                m.put("views", ConfigStore.listViews(cid, entity));  // 视图列表
            } else if ("forms".equals(tab)) {  // 选项卡：表单布局
                m.put("forms", ConfigStore.formLayouts(cid, entity));  // 布局列表
            } else if ("print".equals(tab)) {  // 选项卡：打印模板
                m.put("templates", ConfigStore.printTemplates(cid, entity));  // 打印模板列表
            } else if ("alerts".equals(tab)) {  // 选项卡：提醒规则
                m.put("rules", ConfigStore.alertRules(cid));  // 规则列表
            }  // 选项卡分支结束
            req.setAttribute("m", m);  // 模型放入 request
            forward(req, res, "config");  // 转发到 config.jsp
        } catch (Exception e) {  // 查询异常
            e.printStackTrace();  // 打印堆栈
            req.setAttribute("error", e.getMessage());  // 错误信息
            forward(req, res, "error");  // 转发到 error.jsp
        }  // 异常分支结束
    }  // doGet 结束

    protected void doPost(HttpServletRequest req, HttpServletResponse res) throws IOException {  // 增改：配置写操作入口
        final HttpServletRequest r = req;  // 给匿名内部类使用的请求引用
        final HttpServletResponse p = res;  // 给匿名内部类使用的响应引用
        handle(req, res, r, new Action() {  // 统一异常处理：业务异常回配置页并提示
            public void run() throws Exception {  // 业务动作体
                String cid = Web.companyId(r);  // 当前公司 id
                String uid = Web.userId(r);  // 当前用户 id
                String act = Web.param(r, "act", "");  // 动作编码
                String entity = Web.param(r, "entity", "core.customers");  // 实体名

                if ("field_add".equals(act)) {  // 增：新增自定义字段分支
                    Map<String, String> f = new HashMap<String, String>();  // 字段定义表单
                    f.put("entity", entity);  // 所属实体
                    f.put("code", Web.param(r, "code", ""));  // 字段编码（必填）
                    f.put("label", Web.param(r, "label", ""));  // 显示名（必填）
                    f.put("field_type", Web.param(r, "field_type", "text"));  // 字段类型，默认 text
                    f.put("is_required", Web.param(r, "is_required", "0"));  // 是否必填
                    f.put("is_unique", Web.param(r, "is_unique", "0"));  // 是否唯一
                    f.put("is_filterable", Web.param(r, "is_filterable", "1"));  // 是否可筛选
                    f.put("is_listed", Web.param(r, "is_listed", "1"));  // 是否在列表显示
                    f.put("default_value", Web.param(r, "default_value", null));  // 默认值
                    f.put("options_json", Web.param(r, "options_json", null));  // 下拉选项 JSON
                    f.put("validation_json", Web.param(r, "validation_json", null));  // 校验规则 JSON
                    f.put("help_text", Web.param(r, "help_text", null));  // 帮助说明
                    f.put("sort_no", Web.param(r, "sort_no", "0"));  // 排序号
                    if (f.get("code").isEmpty() || f.get("label").isEmpty()) {  // 编码与显示名必填
                        throw new IllegalArgumentException("字段编码与显示名必填");  // 缺少必填项直接拒绝
                    }  // 必填校验结束
                    if (!f.get("code").matches("[a-z][a-z0-9_]{1,63}")) {  // 编码必须是 lower_snake 命名
                        throw new IllegalArgumentException("字段编码需为小写字母开头的下划线命名");  // 命名不合规直接拒绝
                    }  // 命名校验结束
                    CustomFieldStore.insertField(cid, f, uid);  // 增：落库 → insertField
                    Web.flash(r, "info", "已新增自定义字段");  // 提示新增成功
                } else if ("field_disable".equals(act)) {  // 改：停用字段分支
                    CustomFieldStore.disableField(Web.param(r, "id", ""), cid, uid);  // 改：落库 → disableField
                    Web.flash(r, "info", "已停用字段");  // 提示已停用
                } else if ("dict_item_add".equals(act)) {  // 增：字典项分支
                    ConfigStore.addDictItem(Web.param(r, "dict", "CUSTOMER_STATUS"), cid,  // 增：落库 → addDictItem
                            Web.param(r, "code", ""), Web.param(r, "label", ""),  // 字典项编码
                            Web.paramInt(r, "sort_no", 10));  // 字典项显示名
                    Web.flash(r, "info", "已新增字典项");  // 提示已新增字典项
                } else if ("view_add".equals(act)) {  // 增：列表视图分支
                    ConfigStore.saveListView(cid, entity, Web.param(r, "name", "未命名视图"),  // 增：落库 → saveListView
                            Web.param(r, "columns_json", "[]"), Web.param(r, "filters_json", null),  // 列定义 JSON
                            Web.param(r, "sort_json", null), Web.paramInt(r, "page_size", 20),  // 排序 JSON / 每页条数
                            "1".equals(Web.param(r, "is_default", "0")));  // 是否默认视图
                    Web.flash(r, "info", "已新增列表视图");  // 提示已新增视图
                } else if ("print_add".equals(act)) {  // 增：打印模板分支
                    ConfigStore.savePrintTemplate(cid, entity, Web.param(r, "name", "未命名模板"),  // 增：落库 → savePrintTemplate
                            Web.param(r, "paper", "A4"), Web.param(r, "orientation", "portrait"),  // 纸张与方向
                            Web.param(r, "template_html", "<p>${name}</p>"),  // 模板 HTML
                            "1".equals(Web.param(r, "is_default", "0")));  // 是否默认模板
                    Web.flash(r, "info", "已新增打印模板");  // 提示已新增打印模板
                } else if ("alert_add".equals(act)) {  // 增：提醒规则分支
                    ConfigStore.saveAlertRule(cid, entity, Web.param(r, "name", "未命名规则"),  // 增：落库 → saveAlertRule
                            Web.param(r, "trigger_expr", "1=1"), Web.paramInt(r, "offset_minutes", 0),  // 触发条件与提前量
                            Web.param(r, "channel", "inbox"), Web.param(r, "recipients_json", null));  // 渠道与接收人
                    Web.flash(r, "info", "已新增提醒规则");  // 提示已新增提醒规则
                } else if ("alert_toggle".equals(act)) {  // 改：启停提醒规则分支
                    ConfigStore.toggleAlertRule(Web.param(r, "id", ""), cid,  // 改：落库 → toggleAlertRule
                            "1".equals(Web.param(r, "active", "0")));  // 目标状态：启用/停用
                    Web.flash(r, "info", "已更新提醒规则");  // 提示已更新规则
                } else {  // 未知动作
                    throw new IllegalArgumentException("未知操作: " + act);  // 拒绝未知操作
                }  // 动作分支结束
                redirect(r, p, "/admin/config?tab=" + Web.param(r, "tab", "fields") + "&entity=" + entity);  // 返回：302 回配置页
            }  // 结束 run() 业务动作
        });  // 匿名 Action 结束
    }  // doPost 结束

    @SuppressWarnings("unused")  // 抑制未使用警告
    private static List<Map<String, Object>> empty() { return java.util.Collections.emptyList(); }  // 占位方法：返回空列表（保留扩展）
}  // 结束配置 Servlet
