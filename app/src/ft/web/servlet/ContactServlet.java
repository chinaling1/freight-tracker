package ft.web.servlet;  // 包声明：Web 层

import ft.service.app.ContactService;  // 联系人业务编排服务（Model 层）
import ft.web.support.Web;  // 会话/参数/Flash 工具
import ft.web.support.BaseServlet;  // Servlet 基类：forward/redirect/handle

import java.io.IOException;  // 导入 IOException
import java.util.LinkedHashMap;  // 有序表单/模型
import java.util.Map;  // Map 类型

import javax.servlet.ServletException;  // 导入 ServletException
import javax.servlet.http.HttpServletRequest;  // 导入 HttpServletRequest
import javax.servlet.http.HttpServletResponse;  // 导入 HttpServletResponse

/** 联系人管理 Controller：取参 → ContactService → 转发 JSP / 重定向。 */
public final class ContactServlet extends BaseServlet {  // 联系人控制器：加密与编排下沉 Service

    private static final long serialVersionUID = 1L;  // 序列化版本号
    private static final int PAGE = 20;  // 分页大小：每页 20 条

    protected void doGet(HttpServletRequest req, HttpServletResponse res)  // 查：列表/编辑表单入口
            throws ServletException, IOException {  // 声明容器/IO 异常
        try {  // 统一异常转 error 页
            String cid = Web.companyId(req);  // 当前公司 id
            String act = Web.param(req, "act", "list");  // act：list（默认）/edit/new
            if ("edit".equals(act) || "new".equals(act)) {  // 编辑或新增：表单回显分支
                req.setAttribute("row", ContactService.findDecrypted(Web.param(req, "id", null)));  // 明文回显由 Service 解密
                req.setAttribute("customers", ContactService.customerOptions(cid));  // 客户下拉数据
                req.setAttribute("title", title());  // 页面标题
                forward(req, res, "contact_edit");  // 转发到 contact_edit.jsp
                return;  // 表单分支结束
            }  // 编辑/新增分支结束
            String customerId = Web.param(req, "customer_id", null);  // 按客户筛选
            int page = Math.max(1, Web.paramInt(req, "page", 1));  // 页码，最小为 1
            Map<String, Object> data = ContactService.page(cid, customerId, (page - 1) * PAGE, PAGE);  // 脱敏列表下沉 Service
            int total = (Integer) data.get("total");  // 总条数
            Map<String, Object> m = new LinkedHashMap<String, Object>();  // 列表页模型
            m.put("title", title());  // 页面标题
            m.put("rows", data.get("rows"));  // 脱敏后的数据
            m.put("total", total);  // 总条数
            m.put("page", page);  // 当前页码
            m.put("pages", (total + PAGE - 1) / PAGE);  // 总页数（向上取整）
            m.put("customer_id", customerId);  // 保留客户筛选条件
            m.put("flash", Web.takeFlash(req));  // 一次性提示
            req.setAttribute("m", m);  // 模型放入 request
            forward(req, res, "contact_list");  // 转发到 contact_list.jsp
        } catch (Exception e) {  // 查询异常
            e.printStackTrace();  // 保留排障日志
            req.setAttribute("error", e.getMessage());  // 错误信息
            forward(req, res, "error");  // 转发到 error.jsp
        }  // 异常分支结束
    }  // doGet 结束

    protected void doPost(HttpServletRequest req, HttpServletResponse res) throws IOException {  // 功能：POST 入口（新增/编辑/删除）
        final HttpServletRequest r = req;  // 给匿名内部类使用的请求引用
        final HttpServletResponse p = res;  // 给匿名内部类使用的响应引用
        handle(req, res, r, new Action() {  // 统一异常处理：业务异常回列表并提示
            public void run() throws Exception {  // 业务动作体
                String act = Web.param(r, "act", "");  // 动作：delete 或 save
                String cid = Web.companyId(r);  // 当前公司 id
                String uid = Web.userId(r);  // 当前用户 id

                if ("delete".equals(act)) {  // 删：act=delete 分支
                    String id = Web.param(r, "id", null);  // 取待删除的联系人 id
                    if (id == null) throw new IllegalArgumentException("缺少 id");  // 缺少 id 直接拒绝
                    ContactService.softDelete(id, uid);  // 删：Service 编排软删除
                    Web.flash(r, "info", "已删除");  // 提示已删除
                    redirect(r, p, "/contacts");  // 302 回列表
                    return;  // 删除分支返回（结束请求）
                }  // 删除分支结束

                Map<String, String> f = new LinkedHashMap<String, String>();  // 联系人表单字段
                f.put("customer_id", Web.param(r, "customer_id", ""));  // 所属客户（必填）
                f.put("name", Web.param(r, "name", ""));  // 姓名（必填）
                f.put("role_type", Web.param(r, "role_type", "other"));  // 角色类型，默认 other
                f.put("is_default", Web.param(r, "is_default", "0"));  // 是否默认联系人
                f.put("row_version", Web.param(r, "row_version", "0"));  // 乐观锁版本号（Service 取用）
                String mobile = Web.param(r, "mobile", null);  // 明文手机号
                String email = Web.param(r, "email", null);  // 明文邮箱
                String id = Web.param(r, "id", null);  // 编辑时非空，新增时为 null

                try {  // 保存（含字段级加密）
                    ContactService.save(cid, id, f, mobile, email, uid);  // 增改：Service 编排
                } catch (ContactService.ConflictException e) {  // 乐观锁冲突：转成本页原提示
                    throw new IllegalArgumentException("记录已被他人修改，请刷新后重试（乐观锁冲突）");
                }  // 冲突转换结束
                Web.flash(r, "info", id == null ? "已新增联系人" : "已保存");  // 提示保存成功
                redirect(r, p, "/contacts");  // 返回：302 回列表
            }  // 业务动作结束
        });  // 匿名 Action 结束
    }  // doPost 结束
}  // 结束联系人 Servlet
