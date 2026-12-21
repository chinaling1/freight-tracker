package ft.web.servlet;  // 包声明：Web 层

import ft.service.app.CustomerService;  // 客户业务编排服务（Model 层）
import ft.web.support.Web;  // 会话/参数/Flash 工具
import ft.web.support.BaseServlet;  // Servlet 基类：forward/redirect/handle

import java.io.IOException;  // 导入 IOException
import java.util.HashMap;  // 自定义字段值
import java.util.LinkedHashMap;  // 有序表单/模型
import java.util.List;  // 字段定义
import java.util.Map;  // Map 类型

import javax.servlet.ServletException;  // 导入 ServletException
import javax.servlet.http.HttpServletRequest;  // 导入 HttpServletRequest
import javax.servlet.http.HttpServletResponse;  // 导入 HttpServletResponse

/** 客户管理 Controller：取参 → CustomerService → 转发 JSP / 重定向。 */
public final class CustomerServlet extends BaseServlet {  // 客户控制器：业务全部下沉 CustomerService

    private static final long serialVersionUID = 1L;  // 序列化版本号
    private static final int PAGE = 20;  // 分页大小：每页 20 条

    protected void doGet(HttpServletRequest req, HttpServletResponse res)  // 查：列表/编辑表单入口
            throws ServletException, IOException {  // 声明容器/IO 异常
        try {  // 统一异常转 error 页
            String cid = Web.companyId(req);  // 当前公司 id（数据隔离）
            String act = Web.param(req, "act", "list");  // act：list（默认）/edit/new
            if ("edit".equals(act) || "new".equals(act)) {  // 编辑或新增：表单回显分支
                Map<String, Object> form = CustomerService.form(cid, Web.param(req, "id", null));  // 回显数据下沉 Service
                req.setAttribute("row", form.get("row"));  // 主表数据（新增为空 Map）
                req.setAttribute("fields", form.get("fields"));  // 字段定义
                req.setAttribute("values", form.get("values"));  // 自定义字段值
                req.setAttribute("title", title());  // 页面标题
                forward(req, res, "customer_edit");  // 转发到 customer_edit.jsp
                return;  // 表单分支结束
            }  // 编辑/新增分支结束
            String kw = Web.param(req, "q", null);  // 搜索关键词
            int page = Math.max(1, Web.paramInt(req, "page", 1));  // 页码，最小为 1
            Map<String, Object> data = CustomerService.page(cid, kw, page, PAGE);  // 列表数据下沉 Service
            int total = (Integer) data.get("total");  // 总条数
            Map<String, Object> m = new LinkedHashMap<String, Object>();  // 列表页模型
            m.put("title", title());  // 页面标题
            m.put("rows", data.get("rows"));  // 当前页数据（已补 cfv）
            m.put("total", total);  // 总条数
            m.put("page", page);  // 当前页码
            m.put("pages", (total + PAGE - 1) / PAGE);  // 总页数（向上取整）
            m.put("q", kw);  // 保留搜索词
            m.put("fields", data.get("fields"));  // 动态列定义
            m.put("flash", Web.takeFlash(req));  // 一次性提示（读完即删）
            req.setAttribute("m", m);  // 模型放入 request
            forward(req, res, "customer_list");  // 返回：渲染 customer_list.jsp
        } catch (Exception e) {  // 查询异常
            e.printStackTrace();  // 保留排障日志
            req.setAttribute("error", e.getMessage());  // 错误信息
            forward(req, res, "error");  // 转发到 error.jsp
        }  // 异常分支结束
    }  // doGet 结束

    protected void doPost(HttpServletRequest req, HttpServletResponse res) throws IOException {  // 增改删：表单提交入口
        final HttpServletRequest r = req;  // 给匿名内部类使用的请求引用
        final HttpServletResponse p = res;  // 给匿名内部类使用的响应引用
        handle(req, res, r, new Action() {  // 统一异常处理：业务异常回列表并提示
            public void run() throws Exception {  // 业务动作体
                String act = Web.param(r, "act", "");  // 分支：读取 act（delete/save）
                String cid = Web.companyId(r);  // 当前公司 id
                String uid = Web.userId(r);  // 当前用户 id
                if ("delete".equals(act)) {  // 删：act=delete 分支
                    String id = Web.param(r, "id", null);  // 待删除的客户 id
                    if (id == null) throw new IllegalArgumentException("缺少 id");  // 缺少 id 直接拒绝
                    CustomerService.softDelete(id, uid);  // 删：Service 编排软删除
                    Web.flash(r, "info", "已删除");  // 提示已删除
                    redirect(r, p, "/customers");  // 返回：302 回列表
                    return;  // 删除分支结束
                }  // 删除分支返回

                Map<String, String> f = new LinkedHashMap<String, String>();  // 客户表单字段
                f.put("code", Web.param(r, "code", ""));  // 客户编码（必填）
                f.put("name", Web.param(r, "name", ""));  // 客户名称（必填）
                f.put("short_name", Web.param(r, "short_name", null));  // 简称
                f.put("tax_no", Web.param(r, "tax_no", null));  // 税号
                f.put("status", Web.param(r, "status", "potential"));  // 状态，默认 potential
                f.put("settle_type", Web.param(r, "settle_type", null));  // 结算方式
                f.put("address", Web.param(r, "address", null));  // 地址
                f.put("country_code", Web.param(r, "country_code", null));  // 国家代码
                f.put("remark", Web.param(r, "remark", null));  // 备注
                f.put("row_version", Web.param(r, "row_version", "0"));  // 乐观锁版本号（Service 取用）

                String id = Web.param(r, "id", null);  // 编辑时非空，新增时为 null
                List<Map<String, Object>> fields = CustomerService.fieldDefinitions(cid);  // 字段定义
                Map<String, String> posted = new HashMap<String, String>();  // 收集 cf_* 自定义字段值
                for (Map<String, Object> cf : fields) {  // 遍历字段定义
                    String code = String.valueOf(cf.get("code"));  // 字段编码
                    posted.put("cf_" + code, Web.param(r, "cf_" + code, ""));  // 按 cf_<code> 取值
                }  // 字段遍历结束

                try {  // 保存（含自定义字段值）
                    CustomerService.saveWithCustomFields(cid, id, f, posted, uid);  // 增改：Service 编排
                } catch (CustomerService.ConflictException e) {  // 乐观锁冲突：转成本页原提示
                    throw new IllegalArgumentException("记录已被他人修改，请刷新后重试（乐观锁冲突）");
                }  // 冲突转换结束
                Web.flash(r, "info", id == null ? "已新增客户" : "已保存");  // 提示保存成功
                redirect(r, p, "/customers");  // 返回：302 回列表重新查询
            }  // 业务动作结束
        });  // 匿名 Action 结束
    }  // doPost 结束
}  // 结束客户 Servlet
