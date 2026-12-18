package ft.web.servlet;  // 包声明：Web 层

import ft.web.support.Web;

import ft.web.support.BaseServlet;

import java.io.IOException;  // 导入 IOException
import java.util.ArrayList;  // 导入 ArrayList：可见字段列表
import java.util.HashMap;  // 导入 HashMap：空的自定义字段值
import java.util.LinkedHashMap;  // 导入 LinkedHashMap：有序表单/模型
import java.util.List;  // 导入 List
import java.util.Map;  // 导入 Map

import javax.servlet.ServletException;  // 导入 ServletException
import javax.servlet.http.HttpServletRequest;  // 导入 HttpServletRequest
import javax.servlet.http.HttpServletResponse;  // 导入 HttpServletResponse

import ft.store.customer.CustomFieldStore;  // 导入 CustomFieldStore：自定义字段读写
import ft.store.customer.CustomerStore;  // 导入 CustomerStore：客户主表读写

/** 客户管理（表 1 的增删查改）。 */
public final class CustomerServlet extends BaseServlet {  // 类：客户管理的增删查改（表 1）

    private static final long serialVersionUID = 1L;  // 序列化版本号
    private static final int PAGE = 20;  // 分页大小：每页 20 条

    protected void doGet(HttpServletRequest req, HttpServletResponse res)  // 查：客户列表入口（GET /customers）
            throws ServletException, IOException {  // 声明容器/IO 异常
        try {  // 统一异常转 error 页
            String cid = Web.companyId(req);  // 当前公司 id（数据隔离）
            String act = Web.param(req, "act", "list");  // act：list（默认）/edit/new
            if ("edit".equals(act) || "new".equals(act)) {  // 编辑或新增：走表单回显分支
                String id = Web.param(req, "id", null);  // 取客户端传入的 id
                Map<String, Object> row = id == null ? new LinkedHashMap<String, Object>() : CustomerStore.find(id);  // 查：编辑回显 → CustomerStore.find
                req.setAttribute("row", row);  // 编辑回显数据（新增时为空 Map）
                req.setAttribute("fields", CustomFieldStore.listFields(cid, CustomerStore.ENTITY));  // 查：字段定义（用于回显/收集 cf_*）
                req.setAttribute("values", id == null ? new HashMap<String, Object>()  // 新增：空的自定义字段值
                        : CustomFieldStore.values(cid, CustomerStore.ENTITY, id));  // 编辑：读该记录的自定义字段值
                req.setAttribute("title", title());  // 页面标题
                forward(req, res, "customer_edit");  // 转发到 customer_edit.jsp
                return;  // 表单分支结束
            }  // 编辑/新增分支结束
            String kw = Web.param(req, "q", null);  // 搜索关键词
            int page = Math.max(1, Web.paramInt(req, "page", 1));  // 页码，最小为 1
            int total = CustomerStore.count(cid, kw);  // 查：总数 → CustomerStore.count
            List<Map<String, Object>> rows = CustomerStore.list(cid, kw, (page - 1) * PAGE, PAGE);  // 查：分页 → CustomerStore.list
            List<Map<String, Object>> fields = CustomFieldStore.listFields(cid, CustomerStore.ENTITY);  // 全部字段定义
            List<Map<String, Object>> shown = new ArrayList<Map<String, Object>>();  // 列表可见字段集合
            for (Map<String, Object> f : fields) if (Boolean.TRUE.equals(f.get("is_listed"))) shown.add(f);  // 只保留 is_listed=1 的字段作为动态列
            if (!shown.isEmpty()) {  // 有可见字段才需要补值
                for (Map<String, Object> r : rows) {  // 遍历当前页每一行
                    r.put("cfv", CustomFieldStore.values(cid, CustomerStore.ENTITY, String.valueOf(r.get("id"))));  // 查：读取该行自定义字段值（cfv）
                }  // 行遍历结束
            }  // 可见字段判断结束

            Map<String, Object> m = new LinkedHashMap<String, Object>();  // 列表页模型
            m.put("title", title());  // 页面标题
            m.put("rows", rows);  // 当前页数据
            m.put("total", total);  // 总条数
            m.put("page", page);  // 当前页码
            m.put("pages", (total + PAGE - 1) / PAGE);  // 总页数（向上取整）
            m.put("q", kw);  // 保留搜索词
            m.put("fields", shown);  // 动态列定义
            m.put("flash", Web.takeFlash(req));  // 一次性提示（读完即删）
            req.setAttribute("m", m);  // 模型放入 request
            forward(req, res, "customer_list");  // 返回：渲染 customer_list.jsp
        } catch (Exception e) {  // 查询异常
            e.printStackTrace();  // 打印堆栈
            req.setAttribute("error", e.getMessage());  // 错误信息
            forward(req, res, "error");  // 转发到 error.jsp
        }  // 异常分支结束
    }  // doGet 结束

    protected void doPost(HttpServletRequest req, HttpServletResponse res) throws IOException {  // 增改删：表单提交入口（POST /customers）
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
                    CustomerStore.softDelete(id, uid);  // 删：落库 → CustomerStore.softDelete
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
                if (f.get("code").isEmpty() || f.get("name").isEmpty()) {  // 必填校验
                    throw new IllegalArgumentException("客户编码与名称必填");  // 校验：编码/名称必填
                }  // 校验分支结束

                String id = Web.param(r, "id", null);  // 编辑时非空，新增时为 null
                List<Map<String, Object>> fields = CustomFieldStore.listFields(cid, CustomerStore.ENTITY);  // 查：字段定义（用于收集 cf_* 值）
                Map<String, String> posted = new HashMap<String, String>();  // 收集 cf_* 自定义字段值
                for (Map<String, Object> cf : fields) {  // 遍历字段定义
                    String code = String.valueOf(cf.get("code"));  // 字段编码
                    posted.put("cf_" + code, Web.param(r, "cf_" + code, ""));  // 按 cf_<code> 取值
                }  // 字段遍历结束

                if (id == null) {  // id 为空 → 新增
                    id = CustomerStore.insert(cid, f, uid);  // 增：落库 → CustomerStore.insert
                    CustomFieldStore.saveValues(cid, CustomerStore.ENTITY, id, fields, posted);  // 增改：自定义字段值（先删后批量插）
                    Web.flash(r, "info", "已新增客户");  // 提示新增成功
                } else {  // 否则为编辑
                    long rv = Long.parseLong(Web.param(r, "row_version", "0"));  // 解析乐观锁版本号
                    if (!CustomerStore.update(id, f, rv, uid)) {  // 改：乐观锁更新，0 行抛冲突
                        throw new IllegalArgumentException("记录已被他人修改，请刷新后重试（乐观锁冲突）");  // 冲突：0 行更新 → 抛乐观锁冲突
                    }  // 乐观锁校验分支结束
                    CustomFieldStore.saveValues(cid, CustomerStore.ENTITY, id, fields, posted);  // 改：重写自定义字段值
                    Web.flash(r, "info", "已保存");  // 提示保存成功
                }  // 新增/编辑分支结束
                redirect(r, p, "/customers");  // 返回：302 回列表重新查询
            }  // 业务动作结束
        });  // 匿名 Action 结束
    }  // doPost 结束
}  // 结束客户 Servlet
