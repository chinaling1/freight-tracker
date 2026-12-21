package ft.service.app;  // 应用服务层：面向 Controller 的业务编排

import ft.service.security.FieldCrypto;  // 手机/邮箱字段级加密与解密
import ft.store.customer.ContactStore;  // 联系人主表存取
import ft.store.customer.CustomerStore;  // 客户下拉数据

import java.util.ArrayList;  // 视图列表
import java.util.LinkedHashMap;  // 有序模型
import java.util.List;  // 行集合
import java.util.Map;  // 普通 Java 值，不依赖 Servlet API

/**
 * 联系人业务编排服务（Model 层）。
 *
 * <p><b>职责</b>：联系人分页查询（解密后按用途返回明文或掩码）、编辑回显、
 * 新增/编辑（字段级加密 + 乐观锁）、软删除、客户下拉选项。</p>
 *
 * <p><b>与其他层的关系</b>：供 {@code ft.web.servlet.ContactServlet} 与
 * {@code ft.web.servlet.DesktopApiServlet} 调用；内部调用 {@link ContactStore}、
 * {@link CustomerStore}、{@link FieldCrypto}；不接触 Servlet API，不 import
 * javax.servlet.*。</p>
 *
 * <p><b>调用链</b>：Controller 取参 → ContactService.list/page/save/softDelete →
 * FieldCrypto + ContactStore → 返回 Map → Controller 输出 JSON 或转发 JSP。</p>
 */
public final class ContactService {  // 联系人编排服务：加密写入、解密读取统一在此完成

    private ContactService() {}  // 工具类禁止实例化

    /** 乐观锁冲突信号：桌面端映射 409，Web 端转成带说明的业务异常。 */
    public static final class ConflictException extends IllegalStateException {  // 0 行更新=记录已被他人修改
        private static final long serialVersionUID = 1L;  // 序列化版本号

        public ConflictException() { super("记录已被他人修改，请刷新后重试"); }  // 固定中文提示
    }  // 冲突异常结束

    /**
     * 桌面端联系人列表：返回解密后的明文（mobile/email）与 ok/total/items，
     * 桌面客户端在同机可信环境下使用，行为与重构前一致。
     */
    public static Map<String, Object> list(String companyId, String customerId, int offset, int limit) throws Exception {  // 查：解密视图
        List<Map<String, Object>> rows = ContactStore.list(companyId, customerId, offset, limit);  // 查库
        List<Map<String, Object>> view = new ArrayList<Map<String, Object>>();  // 解密结果
        for (Map<String, Object> r : rows) {  // 逐行解密
            Map<String, Object> v = new LinkedHashMap<String, Object>(r);  // 复制，避免改动原 Map
            v.put("mobile", FieldCrypto.decrypt((String) r.get("mobile_enc")));  // 明文手机
            v.put("email", FieldCrypto.decrypt((String) r.get("email_enc")));  // 明文邮箱
            view.add(v);  // 加入结果
        }  // 行循环结束
        Map<String, Object> m = ok();  // 结果
        m.put("total", ContactStore.count(companyId, customerId));  // 总数
        m.put("items", view);  // 解密后的数据
        return m;  // 返回
    }  // list 结束

    /** Web 列表页数据：rows 为掩码后的视图（138****8000），total 为总数。 */
    public static Map<String, Object> page(String companyId, String customerId, int offset, int limit) throws Exception {  // 查：脱敏视图
        List<Map<String, Object>> rows = ContactStore.list(companyId, customerId, offset, limit);  // 查库
        List<Map<String, Object>> view = new ArrayList<Map<String, Object>>();  // 脱敏结果
        for (Map<String, Object> r : rows) {  // 逐行
            Map<String, Object> v = new LinkedHashMap<String, Object>(r);  // 复制行
            v.put("mobile", mask(FieldCrypto.decrypt((String) r.get("mobile_enc"))));  // 手机掩码
            v.put("email", mask(FieldCrypto.decrypt((String) r.get("email_enc"))));  // 邮箱掩码
            view.add(v);  // 加入结果
        }  // 行循环结束
        Map<String, Object> m = new LinkedHashMap<String, Object>();  // 结果
        m.put("rows", view);  // 页面数据
        m.put("total", ContactStore.count(companyId, customerId));  // 总数
        return m;  // 返回
    }  // page 结束

    /** 编辑回显：返回解密后的明文手机/邮箱；id 为空时返回空 Map。 */
    public static Map<String, Object> findDecrypted(String id) throws Exception {  // 查：编辑回显
        if (id == null) return new LinkedHashMap<String, Object>();  // 新增：空 Map
        Map<String, Object> row = ContactStore.find(id);  // 查库
        if (row != null) {  // 存在才解密
            row.put("mobile", FieldCrypto.decrypt((String) row.get("mobile_enc")));  // 明文手机
            row.put("email", FieldCrypto.decrypt((String) row.get("email_enc")));  // 明文邮箱
        }  // 解密结束
        return row;  // 返回
    }  // findDecrypted 结束

    /**
     * 联系人新增/编辑。fields 需含 customer_id/name/role_type/is_default，
     * 可含 row_version；mobile/email 以明文传入，本服务完成登记密钥、加密与 kid 关联。
     */
    public static String save(String companyId, String id, Map<String, String> fields, String mobile,  // 增改：统一入口
                              String email, String userId) throws Exception {
        String customerId = fields.get("customer_id");  // 所属客户
        String name = fields.get("name");  // 姓名
        if (customerId == null || customerId.isEmpty() || name == null || name.isEmpty()) {  // 必填校验
            throw new IllegalArgumentException("所属客户与姓名必填");  // 抛业务异常
        }  // 校验结束
        FieldCrypto.ensureRegistered(companyId);  // 先登记字段密钥（kid 外键指向 sec.crypto_keys）
        String mobileEnc = FieldCrypto.encrypt(mobile);  // 加密手机号（null 保持 null）
        String emailEnc = FieldCrypto.encrypt(email);  // 加密邮箱
        String mobileKid = mobileEnc == null ? null : FieldCrypto.kid();  // 手机号密钥版本
        String emailKid = emailEnc == null ? null : FieldCrypto.kid();  // 邮箱密钥版本
        if (id == null || id.isEmpty()) {  // 新增分支
            return ContactStore.insert(companyId, fields, mobileEnc, emailEnc, mobileKid, emailKid, userId);  // 落库
        }  // 新增结束
        long rv = parseLong(fields.get("row_version"), 0L);  // 乐观锁版本号
        if (!ContactStore.update(id, fields, mobileEnc, emailEnc, mobileKid, emailKid, rv, userId)) {  // 更新 0 行
            throw new ConflictException();  // 抛冲突信号
        }  // 冲突分支结束
        return id;  // 编辑返回原 id
    }  // save 结束

    /** 客户下拉选项（最多 500 条，与重构前页面口径一致）。 */
    public static List<Map<String, Object>> customerOptions(String companyId) throws Exception {  // 查：客户下拉
        return CustomerStore.list(companyId, null, 0, 500);  // 按公司隔离
    }  // customerOptions 结束

    /** 软删除：只写 deleted_at/deleted_by。 */
    public static void softDelete(String id, String userId) throws Exception {  // 删：软删除
        ContactStore.softDelete(id, userId);  // 落库
    }  // softDelete 结束

    /** 列表页脱敏：138****8000 / ab***@domain。 */
    private static String mask(String s) {  // 返回掩码，不输出明文
        if (s == null || s.isEmpty()) return "";  // 空值
        if (s.length() <= 4) return "****";  // 短值全掩码
        if (s.indexOf('@') > 0) {  // 邮箱
            int at = s.indexOf('@');  // @ 位置
            return s.substring(0, Math.min(2, at)) + "***" + s.substring(at);  // 前 2 位 + *** + 域名
        }  // 邮箱结束
        return s.substring(0, Math.min(3, s.length())) + "****" + s.substring(s.length() - Math.min(4, s.length()));  // 手机号
    }  // mask 结束

    private static Map<String, Object> ok() {  // 构造成功骨架
        Map<String, Object> m = new LinkedHashMap<String, Object>();  // 有序结果
        m.put("ok", true);  // 桌面 API 成功标记
        return m;  // 返回
    }  // ok 结束

    private static long parseLong(String s, long def) {  // 解析版本号，非法回退默认
        try { return Long.parseLong(s); } catch (Exception e) { return def; }  // 解析失败用默认值
    }  // parseLong 结束
}  // 类结束
