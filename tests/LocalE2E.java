import java.util.List;
import java.util.Map;

import ft.app.Config;
import ft.crypto.Pq;
import ft.store.customer.ContactStore;
import ft.store.customer.CustomerStore;
import ft.store.customer.CustomFieldStore;
import ft.db.Db;
import ft.db.Migrator;
import ft.service.security.FieldCrypto;
import ft.service.security.Password;
import ft.util.Codec;
import ft.util.Json;

/** 本地端到端测试：覆盖口令、加解密、Store 乐观锁、自定义字段、导出负载与迁移登记。 */
public class LocalE2E {

    private static int pass = 0;
    private static int fail = 0;
    private static final String COMPANY = "01COMPANY00000000000000001";

    public static void main(String[] args) throws Exception {
        Config.init();
        Db.ensureReady();
        Migrator.migrate();

        testPassword();
        testLocalKey();
        testPq();
        testFieldCrypto();
        testCustomerStore();
        testContactStore();
        testCustomFields();
        testCustomFieldExport();
        testMigrations();

        System.out.println("--------------------------------");
        System.out.println("PASS=" + pass + "  FAIL=" + fail);
        if (fail > 0) System.exit(1);
    }

    /* ---------------- 用例 ---------------- */

    private static void testPassword() {
        String h = Password.hash("Abcd1234!xyz");
        ok("argon2id 编码格式", h.startsWith("$argon2id$v=19$m=19456,t=2,p=1$"));
        ok("正确口令校验通过", Password.verify("Abcd1234!xyz", h));
        ok("错误口令校验拒绝", !Password.verify("Abcd1234!xyZ", h));
        ok("非法编码被拒绝", !Password.verify("x", "not-a-hash"));
        ok("口令强度：过短被拒", Password.strengthError("abc") != null);
        ok("口令强度：缺数字被拒", Password.strengthError("abcdefghijk") != null);
        ok("口令强度：合规通过", Password.strengthError("Abcd1234!xyz") == null);
    }

    private static void testLocalKey() throws Exception {
        // 离线版独立密钥体系：三把彼此独立的 32 字节密钥（field / index / vault）
        byte[] f = ft.service.security.OfflineKeyring.fieldKey();
        byte[] i = ft.service.security.OfflineKeyring.indexKey();
        byte[] v = ft.service.security.OfflineKeyring.vaultKey();
        ok("离线字段密钥 32 字节", f != null && f.length == 32);
        ok("离线盲索引密钥 32 字节", i != null && i.length == 32);
        ok("离线封装密钥 32 字节", v != null && v.length == 32);
        ok("三把密钥彼此独立（不相等）",
                !java.util.Arrays.equals(f, i) && !java.util.Arrays.equals(f, v) && !java.util.Arrays.equals(i, v));
        byte[] sealed = ft.service.security.OfflineKeyring.sealVault("hello".getBytes("UTF-8"), "aad");
        byte[] open = ft.service.security.OfflineKeyring.openVault(sealed, "aad");
        ok("离线封装密钥可解", "hello".equals(new String(open, "UTF-8")));
        boolean crossPurpose = false;
        try { ft.service.security.OfflineKeyring.openVault(sealed, "other"); crossPurpose = true; } catch (Exception ignore) { }
        ok("不同用途不可解（AAD 绑定）", !crossPurpose);
        // 密钥文件存在且为 108 字节（魔数 FTOLKEY1）
        java.io.File kf = ft.app.Config.file(ft.service.security.OfflineKeyring.FILE_NAME);
        ok("离线密钥库文件存在且长度正确", kf.exists() && kf.length() == ft.service.security.OfflineKeyring.FILE_LENGTH);
    }

    private static void testPq() throws Exception {
        org.bouncycastle.crypto.AsymmetricCipherKeyPair dsa = Pq.dsaKeyPair();
        byte[] dsaPub = Pq.dsaPubEncoded(dsa);
        byte[] dsaPriv = Pq.dsaPrivEncoded(dsa);
        byte[] s = Pq.dsaSign(dsaPriv, "msg".getBytes("UTF-8"));
        ok("ML-DSA-65 签名可验", Pq.dsaVerify(dsaPub, "msg".getBytes("UTF-8"), s));
        ok("ML-DSA-65 篡改后不可验", !Pq.dsaVerify(dsaPub, "msg2".getBytes("UTF-8"), s));
        ok("ML-DSA-65 公钥 1952 字节", dsaPub.length == 1952);

        org.bouncycastle.crypto.AsymmetricCipherKeyPair kem = Pq.kemKeyPair();
        byte[] kemPub = Pq.kemPubEncoded(kem);
        byte[] kemPriv = Pq.kemPrivEncoded(kem);
        ok("ML-KEM-768 公钥 1184 字节", kemPub.length == 1184);
        byte[][] enc = Pq.kemEncapsulate(kemPub);
        byte[] k1 = Pq.kemDecapsulate(kemPriv, enc[0]);
        ok("ML-KEM-768 封装密文 1088 字节", enc[0].length == 1088);
        ok("ML-KEM-768 共享密钥一致", java.util.Arrays.equals(enc[1], k1));

        byte[] key = Codec.random(32);
        byte[] ct = Pq.seal(key, "aad-1", "secret".getBytes("UTF-8"));
        ok("AES-256-GCM 解封还原", "secret".equals(new String(Pq.open(key, "aad-1", ct), "UTF-8")));
        boolean aadFail = false;
        try { Pq.open(key, "aad-2", ct); aadFail = true; } catch (Exception ignore) { }
        ok("AAD 不匹配解密失败", !aadFail);
    }

    private static void testFieldCrypto() throws Exception {
        FieldCrypto.ensureRegistered(COMPANY);
        FieldCrypto.ensureRegistered(COMPANY);   // 幂等
        ok("字段密钥已登记且幂等",
                Db.queryInt("SELECT COUNT(*) FROM sec.crypto_keys WHERE kid='" + FieldCrypto.kid() + "'") == 1);
        String c = FieldCrypto.encrypt("13800138000");
        ok("密文格式 FTO1.offv1.<b64url>", c.startsWith("FTO1.offv1."));
        ok("密文不含明文", !c.contains("13800138000"));
        ok("解密还原", "13800138000".equals(FieldCrypto.decrypt(c)));
        ok("空值不加密", FieldCrypto.encrypt(null) == null && FieldCrypto.encrypt("") == null);
        byte[] b1 = FieldCrypto.blindIndex("13800138000");
        byte[] b2 = FieldCrypto.blindIndex("13800138000");
        ok("盲索引确定性", java.util.Arrays.equals(b1, b2) && b1.length == 32);
        ok("盲索引不可逆推明文", !new String(b1, "UTF-8").contains("13800138000"));
    }

    private static void testCustomerStore() throws Exception {
        Map<String, String> f = new java.util.LinkedHashMap<String, String>();
        f.put("code", "T-LOCAL-1");
        f.put("name", "本地测试客户");
        f.put("short_name", "本地测试");
        f.put("status", "potential");
        f.put("settle_type", "月结");
        f.put("address", "测试地址");
        f.put("country_code", "CN");
        f.put("remark", "LocalE2E");
        String id = CustomerStore.insert(COMPANY, f, null);
        try {
            Map<String, Object> row = CustomerStore.find(id);
            ok("客户写入后可查", row != null && "T-LOCAL-1".equals(row.get("code")));
            ok("row_version 为数值", row.get("row_version") instanceof Long);
            long rv = (Long) row.get("row_version");

            f.put("name", "本地测试客户-改");
            ok("乐观锁：版本匹配可更新", CustomerStore.update(id, f, rv, null));
            Map<String, Object> after = CustomerStore.find(id);
            ok("更新已生效", "本地测试客户-改".equals(after.get("name")));
            ok("row_version 已自动递增", ((Long) after.get("row_version")) > rv);
            ok("乐观锁：版本过期被拒", !CustomerStore.update(id, f, rv, null));

            String payload = CustomerStore.payload(id);
            Map<String, Object> parsed = Json.obj(payload);
            ok("导出负载是合法 JSON", "T-LOCAL-1".equals(parsed.get("code")));
            ok("导出负载不含 row_version", !payload.contains("row_version"));
            ok("导出负载可往返序列化", Json.obj(Json.write(parsed)).equals(parsed));

            ok("软删除成功", CustomerStore.softDelete(id, null));
            ok("软删除后不可查", CustomerStore.find(id) == null);
        } finally {
            hardDelete("core.customers", id);
        }
    }

    private static void testContactStore() throws Exception {
        FieldCrypto.ensureRegistered(COMPANY);
        Map<String, String> f = new java.util.LinkedHashMap<String, String>();
        f.put("customer_id", "01M98FV05YNNK3N7CS5NEY9AX0");
        f.put("name", "本地测试联系人");
        f.put("role_type", "sales");
        f.put("is_default", "0");
        String mob = FieldCrypto.encrypt("13700001111");
        String eml = FieldCrypto.encrypt("local@example.com");
        String id = ContactStore.insert(COMPANY, f, mob, eml, FieldCrypto.kid(), FieldCrypto.kid(), null);
        try {
            Map<String, Object> row = ContactStore.find(id);
            ok("联系人写入后可查", row != null && "本地测试联系人".equals(row.get("name")));
            ok("手机号密文落库", String.valueOf(row.get("mobile_enc")).startsWith("FT1."));
            ok("手机号可解密", "13700001111".equals(FieldCrypto.decrypt((String) row.get("mobile_enc"))));
            ok("邮箱可解密", "local@example.com".equals(FieldCrypto.decrypt((String) row.get("email_enc"))));
            ok("导出负载是合法 JSON", Json.obj(ContactStore.payload(id)).get("name").equals("本地测试联系人"));
            long rv = (Long) row.get("row_version");
            ok("联系人乐观锁：过期被拒", !ContactStore.update(id, f, mob, eml, FieldCrypto.kid(), FieldCrypto.kid(), rv - 1, null));
        } finally {
            hardDelete("core.customer_contacts", id);
        }
    }

    private static void testCustomFields() throws Exception {
        String code = "t_local_" + Codec.randomHex(3);
        Map<String, String> f = new java.util.HashMap<String, String>();
        f.put("entity", "core.customers");
        f.put("code", code);
        f.put("label", "本地测试字段");
        f.put("field_type", "select");
        f.put("is_required", "1");
        f.put("is_unique", "0");
        f.put("is_filterable", "1");
        f.put("is_listed", "1");
        f.put("options_json", "[\"X\",\"Y\"]");
        f.put("sort_no", "99");
        String fieldId = CustomFieldStore.insertField(COMPANY, f, null);
        try {
            List<Map<String, Object>> fields = CustomFieldStore.listFields(COMPANY, "core.customers");
            boolean found = false;
            for (Map<String, Object> x : fields) if (code.equals(x.get("code"))) found = true;
            ok("自定义字段已定义", found);

            String recordId = Codec.ulid();
            Map<String, String> posted = new java.util.HashMap<String, String>();
            posted.put("cf_" + code, "X");
            List<Map<String, Object>> only = new java.util.ArrayList<Map<String, Object>>();
            for (Map<String, Object> x : fields) if (code.equals(x.get("code"))) only.add(x);
            CustomFieldStore.saveValues(COMPANY, "core.customers", recordId, only, posted);
            Map<String, Object> values = CustomFieldStore.values(COMPANY, "core.customers", recordId);
            ok("自定义字段值写入并可读", "X".equals(String.valueOf(values.get(code))));

            boolean requiredRejected = false;
            try {
                Map<String, String> empty = new java.util.HashMap<String, String>();
                empty.put("cf_" + code, "");
                CustomFieldStore.saveValues(COMPANY, "core.customers", recordId, only, empty);
                requiredRejected = true;
            } catch (IllegalArgumentException ignore) { }
            ok("必填字段校验生效", !requiredRejected);
        } finally {
            Db.exec("DELETE FROM ext.custom_values WHERE field_id='" + fieldId + "'");
            Db.exec("DELETE FROM ext.custom_fields WHERE id='" + fieldId + "'");
        }
    }

    private static void testCustomFieldExport() throws Exception {
        String code = "t_sync_" + Codec.randomHex(3);
        Map<String, String> f = new java.util.HashMap<String, String>();
        f.put("entity", "core.customers");
        f.put("code", code);
        f.put("label", "导出测试字段");
        f.put("field_type", "text");
        f.put("is_required", "0");
        f.put("is_unique", "0");
        f.put("is_filterable", "1");
        f.put("is_listed", "1");
        f.put("sort_no", "98");
        String fieldId = CustomFieldStore.insertField(COMPANY, f, null);

        Map<String, String> cf = new java.util.LinkedHashMap<String, String>();
        cf.put("code", "T-SYNC-1");
        cf.put("name", "导出测试客户");
        cf.put("status", "active");
        String id = CustomerStore.insert(COMPANY, cf, null);
        try {
            List<Map<String, Object>> only = new java.util.ArrayList<Map<String, Object>>();
            for (Map<String, Object> x : CustomFieldStore.listFields(COMPANY, "core.customers")) {
                if (code.equals(x.get("code"))) only.add(x);
            }
            Map<String, String> posted = new java.util.HashMap<String, String>();
            posted.put("cf_" + code, "Z");
            CustomFieldStore.saveValues(COMPANY, "core.customers", id, only, posted);

            String payload = CustomerStore.payload(id);
            ok("导出负载包含自定义字段 cf", payload.contains("\"cf\"") && payload.contains(code));
            Map<String, Object> values = CustomFieldStore.values(COMPANY, "core.customers", id);
            ok("自定义字段值可读回", "Z".equals(String.valueOf(values.get(code))));
        } finally {
            Db.exec("DELETE FROM ext.custom_values WHERE record_id='" + id + "'");
            hardDelete("core.customers", id);
            Db.exec("DELETE FROM ext.custom_fields WHERE id='" + fieldId + "'");
        }
    }

    private static void testMigrations() throws Exception {
        List<String> applied = Migrator.applied();
        for (String v : new String[] { "1.0.0-base", "1.0.0-core", "1.0.0-views", "1.0.0-sec", "1.0.0-ext" }) {
            ok("迁移已登记 " + v, applied.contains(v));
        }
        ok("无待应用迁移", Migrator.pending().isEmpty());
    }

    /* ---------------- 工具 ---------------- */

    private static void hardDelete(String table, String id) throws Exception {
        Db.exec("DELETE FROM " + table + " WHERE id='" + id + "'");
    }

    private static void ok(String name, boolean cond) {
        if (cond) { pass++; System.out.println("  PASS  " + name); }
        else { fail++; System.out.println("  FAIL  " + name); }
    }
}
