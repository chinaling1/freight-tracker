package ft.web.servlet;  // 包声明：Web 层

import ft.web.support.Web;

import ft.web.support.BaseServlet;

import java.io.IOException;  // 导入 IOException
import java.util.ArrayList;  // 导入 ArrayList：脱敏后的列表
import java.util.HashMap;  // 导入 HashMap
import java.util.LinkedHashMap;  // 导入 LinkedHashMap：有序表单/模型
import java.util.List;  // 导入 List
import java.util.Map;  // 导入 Map

import javax.servlet.ServletException;  // 导入 ServletException
import javax.servlet.http.HttpServletRequest;  // 导入 HttpServletRequest
import javax.servlet.http.HttpServletResponse;  // 导入 HttpServletResponse

import ft.store.customer.ContactStore;  // 导入 ContactStore：联系人主表读写
import ft.store.customer.CustomerStore;  // 导入 CustomerStore：客户下拉
import ft.service.security.FieldCrypto;  // 导入 FieldCrypto：手机/邮箱字段级加密

/** 客户联系人管理（表 2 的增删查改，手机号/邮箱字段级加密）。 */
public final class ContactServlet extends BaseServlet {  // 类：客户联系人的增删查改（表 2，手机/邮箱加密）

    private static final long serialVersionUID = 1L;  // 序列化版本号
    private static final int PAGE = 20;  // 分页大小：每页 20 条

    protected void doGet(HttpServletRequest req, HttpServletResponse res)  // 查：联系人列表入口（GET /contacts）
            throws ServletException, IOException {  // 声明容器/IO 异常
        try {  // 统一异常转 error 页
            String cid = Web.companyId(req);  // 当前公司 id
            String act = Web.param(req, "act", "list");  // act：list（默认）/edit/new
            if ("edit".equals(act) || "new".equals(act)) {  // 编辑或新增：走表单回显分支
                String id = Web.param(req, "id", null);  // 取客户端传入的 id
                Map<String, Object> row = id == null ? new LinkedHashMap<String, Object>() : ContactStore.find(id);  // 按 id 取记录（新增时为空 Map）
                if (row != null) {  // 记录存在才需要解密
                    row.put("mobile", FieldCrypto.decrypt((String) row.get("mobile_enc")));  // 解密手机号用于回显
                    row.put("email", FieldCrypto.decrypt((String) row.get("email_enc")));  // 解密邮箱用于回显
                }  // 解密分支结束
                req.setAttribute("row", row);  // 回显数据
                req.setAttribute("customers", CustomerStore.list(cid, null, 0, 500));  // 客户下拉数据（最多 500 条）
                req.setAttribute("title", title());  // 页面标题
                forward(req, res, "contact_edit");  // 转发到 contact_edit.jsp
                return;  // 表单分支结束
            }  // 编辑/新增分支结束
            String customerId = Web.param(req, "customer_id", null);  // 按客户筛选
            int page = Math.max(1, Web.paramInt(req, "page", 1));  // 页码，最小为 1
            int total = ContactStore.count(cid, customerId);  // 查：总数 → ContactStore.count
            List<Map<String, Object>> rows = ContactStore.list(cid, customerId, (page - 1) * PAGE, PAGE);  // 查：分页 → ContactStore.list
            List<Map<String, Object>> view = new ArrayList<Map<String, Object>>();  // 脱敏后的页面数据
            for (Map<String, Object> r : rows) {  // 遍历当前页每一行
                Map<String, Object> m = new LinkedHashMap<String, Object>(r);  // 复制一行，避免改动原 Map
                m.put("mobile", mask(FieldCrypto.decrypt((String) r.get("mobile_enc"))));  // 返回：解密后掩码，不输出明文
                m.put("email", mask(FieldCrypto.decrypt((String) r.get("email_enc"))));  // 邮箱同样掩码
                view.add(m);  // 加入页面数据
            }  // 行遍历结束
            Map<String, Object> m = new LinkedHashMap<String, Object>();  // 列表页模型
            m.put("title", title());  // 页面标题
            m.put("rows", view);  // 脱敏后的数据
            m.put("total", total);  // 总条数
            m.put("page", page);  // 当前页码
            m.put("pages", (total + PAGE - 1) / PAGE);  // 总页数（向上取整）
            m.put("customer_id", customerId);  // 保留客户筛选条件
            m.put("flash", Web.takeFlash(req));  // 一次性提示
            req.setAttribute("m", m);  // 模型放入 request
            forward(req, res, "contact_list");  // 转发到 contact_list.jsp
        } catch (Exception e) {  // 查询异常
            e.printStackTrace();  // 打印堆栈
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
                    ContactStore.softDelete(id, uid);  // 删：落库 → ContactStore.softDelete
                    Web.flash(r, "info", "已删除");  // 提示已删除
                    redirect(r, p, "/contacts");  // 302 回列表
                    return;  // 删除分支返回（结束请求）
                }  // 删除分支结束

                Map<String, String> f = new LinkedHashMap<String, String>();  // 联系人表单字段
                f.put("customer_id", Web.param(r, "customer_id", ""));  // 所属客户（必填）
                f.put("name", Web.param(r, "name", ""));  // 姓名（必填）
                f.put("role_type", Web.param(r, "role_type", "other"));  // 角色类型，默认 other
                f.put("is_default", Web.param(r, "is_default", "0"));  // 是否默认联系人
                if (f.get("customer_id").isEmpty() || f.get("name").isEmpty()) {  // 必填校验
                    throw new IllegalArgumentException("所属客户与姓名必填");  // 缺少客户或姓名直接拒绝
                }  // 校验分支结束

                String mobile = Web.param(r, "mobile", null);  // 明文手机号
                String email = Web.param(r, "email", null);  // 明文邮箱
                // 密文列的 kid 有外键指向 sec.crypto_keys，写入前必须先登记字段密钥
                FieldCrypto.ensureRegistered(cid);  // 登记字段密钥（kid 外键指向 sec.crypto_keys）
                String mobileEnc = FieldCrypto.encrypt(mobile);  // 加密手机号（null 保持 null）
                String emailEnc = FieldCrypto.encrypt(email);  // 加密邮箱
                String mobileKid = mobileEnc == null ? null : FieldCrypto.kid();  // 手机号密钥版本 kid
                String emailKid = emailEnc == null ? null : FieldCrypto.kid();  // 邮箱密钥版本 kid

                String id = Web.param(r, "id", null);  // 编辑时非空，新增时为 null
                if (id == null) {  // id 为空 → 新增
                    id = ContactStore.insert(cid, f, mobileEnc, emailEnc, mobileKid, emailKid, uid);  // 增：落库（密文）→ ContactStore.insert
                    Web.flash(r, "info", "已新增联系人");  // 提示新增成功
                } else {  // 否则为编辑
                    long rv = Long.parseLong(Web.param(r, "row_version", "0"));  // 解析乐观锁版本号
                    if (!ContactStore.update(id, f, mobileEnc, emailEnc, mobileKid, emailKid, rv, uid)) {  // 改：乐观锁更新
                        throw new IllegalArgumentException("记录已被他人修改，请刷新后重试（乐观锁冲突）");  // 乐观锁冲突提示
                    }  // 冲突分支结束
                    Web.flash(r, "info", "已保存");  // 提示保存成功
                }  // 新增/编辑分支结束
                redirect(r, p, "/contacts");  // 返回：302 回列表
            }  // 业务动作结束
        });  // 匿名 Action 结束
    }  // doPost 结束

    /** 列表页脱敏：138****8000。 */
    private static String mask(String s) {  // 返回：手机/邮箱掩码（不返回明文）
        if (s == null || s.isEmpty()) return "";  // 空值直接返回空串
        if (s.length() <= 4) return "****";  // 长度不足 4 位全部掩码
        if (s.indexOf('@') > 0) {  // 含 @ 按邮箱掩码
            int at = s.indexOf('@');  // 定位 @ 位置
            return s.substring(0, Math.min(2, at)) + "***" + s.substring(at);  // 保留前 2 位与域名
        }  // 邮箱分支结束
        return s.substring(0, Math.min(3, s.length())) + "****" + s.substring(s.length() - Math.min(4, s.length()));  // 手机号：前 3 位 + **** + 后 4 位
    }  // 结束 mask 方法
}  // 结束联系人 Servlet
