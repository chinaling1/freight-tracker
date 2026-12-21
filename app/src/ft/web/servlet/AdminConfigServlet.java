package ft.web.servlet;  // 包声明：Web 层

import ft.service.app.SystemService;  // 系统能力服务（Model 层）
import ft.web.support.Web;  // 会话/参数/Flash 工具
import ft.web.support.BaseServlet;  // Servlet 基类：forward/redirect/handle

import java.io.IOException;  // 导入 IOException
import java.util.LinkedHashMap;  // 有序参数/模型
import java.util.Map;  // Map 类型

import javax.servlet.ServletException;  // 导入 ServletException
import javax.servlet.http.HttpServletRequest;  // 导入 HttpServletRequest
import javax.servlet.http.HttpServletResponse;  // 导入 HttpServletResponse

/** 自定义能力管理 Controller：取参 → SystemService → 转发配置页 / 重定向。 */
public final class AdminConfigServlet extends BaseServlet {  // 配置控制器：读写编排下沉 SystemService

    private static final long serialVersionUID = 1L;  // 序列化版本号

    /** 配置写操作允许收集的表单字段白名单（与重构前逐项取值一致）。 */
    private static final String[] PARAMS = {  // 白名单：避免把无关参数传给 Service
            "code", "label", "field_type", "is_required", "is_unique", "is_filterable",  // 字段定义
            "is_listed", "default_value", "options_json", "validation_json", "help_text",  // 字段定义续
            "sort_no", "id", "dict", "name", "columns_json", "filters_json", "sort_json",  // 字典/视图
            "page_size", "is_default", "paper", "orientation", "template_html",  // 视图/打印
            "trigger_expr", "offset_minutes", "channel", "recipients_json", "active"  // 提醒规则
    };  // 白名单结束

    protected void doGet(HttpServletRequest req, HttpServletResponse res)  // 查：配置页读取入口
            throws ServletException, IOException {  // 声明容器/IO 异常
        try {  // 统一异常转 error 页
            String tab = Web.param(req, "tab", "fields");  // 选项卡，默认 fields
            String entity = Web.param(req, "entity", "core.customers");  // 实体名，默认客户
            Map<String, Object> m = SystemService.configPage(Web.companyId(req), tab, entity,  // 页面数据下沉 Service
                    Web.param(req, "dict", "CUSTOMER_STATUS"));  // 当前字典编码
            m.put("flash", Web.takeFlash(req));  // 一次性提示
            req.setAttribute("m", m);  // 模型放入 request
            forward(req, res, "config");  // 转发到 config.jsp
        } catch (Exception e) {  // 查询异常
            e.printStackTrace();  // 保留排障日志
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
                Map<String, String> params = new LinkedHashMap<String, String>();  // 表单参数
                for (String k : PARAMS) params.put(k, Web.param(r, k, null));  // 按白名单收集（保留 null 语义）
                String note = SystemService.configWrite(cid, uid, act, entity, params);  // 写操作下沉 Service
                Web.flash(r, "info", note);  // 提示 Service 返回的中文结果
                redirect(r, p, "/admin/config?tab=" + Web.param(r, "tab", "fields") + "&entity=" + entity);  // 302 回配置页
            }  // 结束 run() 业务动作
        });  // 匿名 Action 结束
    }  // doPost 结束
}  // 结束配置 Servlet
