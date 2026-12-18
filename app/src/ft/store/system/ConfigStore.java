package ft.store.system;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import ft.db.Db;
import ft.util.Codec;

/**
 * 扩展配置访问层，一一对应以下 5 张 ext 表：
 *   - ext.dictionaries      数据字典定义（code/name/status）
 *   - ext.dictionary_items  字典项（label/sort_no），经 dict_id 关联字典
 *   - ext.list_views        列表视图配置（columns_json/filters_json）
 *   - ext.form_layouts      表单布局配置（layout_json）
 *   - ext.print_templates   打印模板（paper/orientation/template_html）
 *   - ext.alert_rules       提醒规则（trigger_expr/offset_minutes）
 *
 * 全部按 company_id 隔离；字典项通过 JOIN ext.dictionaries 查询。
 * 链路：Web 配置页 / 桌面「系统设置」→ AdminConfigServlet 或 DesktopApiServlet
 *      → 本类 → 上述 ext 表。当前这些表数据为空（功能已实现但未录入配置）。
 */
public final class ConfigStore {

    private ConfigStore() {}

    /* ---------------- 字典 ---------------- */

    public static List<Map<String, Object>> dictionaries(String companyId) throws Exception {
        String sql = "SELECT id, code, name, is_builtin FROM ext.dictionaries WHERE company_id=? AND status='active' ORDER BY code";
        List<Map<String, Object>> l = new ArrayList<Map<String, Object>>();
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, companyId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<String, Object>();
                    m.put("id", rs.getString(1));
                    m.put("code", rs.getString(2));
                    m.put("name", rs.getString(3));
                    m.put("is_builtin", rs.getBoolean(4));
                    l.add(m);
                }
            }
        }
        return l;
    }

    public static List<Map<String, Object>> dictItems(String dictCode, String companyId) throws Exception {
        String sql = "SELECT i.id, i.code, i.label, i.sort_no FROM ext.dictionary_items i "
                   + "JOIN ext.dictionaries d ON d.id = i.dict_id "
                   + "WHERE d.code=? AND i.company_id=? AND i.is_active=1 ORDER BY i.sort_no, i.code";
        List<Map<String, Object>> l = new ArrayList<Map<String, Object>>();
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, dictCode);
            ps.setString(2, companyId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<String, Object>();
                    m.put("id", rs.getString(1));
                    m.put("code", rs.getString(2));
                    m.put("label", rs.getString(3));
                    m.put("sort_no", rs.getInt(4));
                    l.add(m);
                }
            }
        }
        return l;
    }

    public static String addDictItem(String dictCode, String companyId, String code, String label, int sortNo)  // 增：字典项入口
            throws Exception {
        String dictId = null;
        try (Connection c = Db.get();
             PreparedStatement ps = c.prepareStatement("SELECT id FROM ext.dictionaries WHERE code=? AND company_id=?")) {
            ps.setString(1, dictCode);
            ps.setString(2, companyId);
            try (ResultSet rs = ps.executeQuery()) { if (rs.next()) dictId = rs.getString(1); }
        }
        if (dictId == null) throw new IllegalArgumentException("字典不存在: " + dictCode);
        String id = Codec.ulid();
        try (Connection c = Db.get();
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO ext.dictionary_items(id,dict_id,company_id,code,label,sort_no) VALUES(?,?,?,?,?,?)")) {  // 增：数据字典项 INSERT
            ps.setString(1, id);
            ps.setString(2, dictId);
            ps.setString(3, companyId);
            ps.setString(4, code);
            ps.setString(5, label);
            ps.setInt(6, sortNo);
            ps.executeUpdate();  // 执行 INSERT
        }
        return id;
    }

    /* ---------------- 列表视图 ---------------- */

    public static List<Map<String, Object>> listViews(String companyId, String entity) throws Exception {
        String sql = "SELECT id, name, columns_json, filters_json, sort_json, page_size, is_default "
                   + "FROM ext.list_views WHERE company_id=? AND entity=? ORDER BY is_default DESC, name";
        List<Map<String, Object>> l = new ArrayList<Map<String, Object>>();
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, companyId);
            ps.setString(2, entity);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<String, Object>();
                    m.put("id", rs.getString(1));
                    m.put("name", rs.getString(2));
                    m.put("columns_json", rs.getString(3));
                    m.put("filters_json", rs.getString(4));
                    m.put("sort_json", rs.getString(5));
                    m.put("page_size", rs.getInt(6));
                    m.put("is_default", rs.getBoolean(7));
                    l.add(m);
                }
            }
        }
        return l;
    }

    public static String saveListView(String companyId, String entity, String name, String columnsJson,  // 增：列表视图入口
                                      String filtersJson, String sortJson, int pageSize, boolean isDefault)
            throws Exception {
        String id = Codec.ulid();
        String sql = "INSERT INTO ext.list_views(id,company_id,entity,name,columns_json,filters_json,"  // 增：列表视图 INSERT
                   + "sort_json,page_size,is_default) VALUES(?,?,?,?,?,?,?,?,?)";
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, id);
            ps.setString(2, companyId);
            ps.setString(3, entity);
            ps.setString(4, name);
            ps.setString(5, columnsJson);
            ps.setString(6, filtersJson);
            ps.setString(7, sortJson);
            ps.setInt(8, pageSize);
            ps.setBoolean(9, isDefault);
            ps.executeUpdate();  // 执行 INSERT
        }
        return id;
    }

    /* ---------------- 表单布局 ---------------- */

    public static List<Map<String, Object>> formLayouts(String companyId, String entity) throws Exception {
        String sql = "SELECT id, name, layout_json, is_default FROM ext.form_layouts "
                   + "WHERE company_id=? AND entity=? ORDER BY is_default DESC, name";
        List<Map<String, Object>> l = new ArrayList<Map<String, Object>>();
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, companyId);
            ps.setString(2, entity);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<String, Object>();
                    m.put("id", rs.getString(1));
                    m.put("name", rs.getString(2));
                    m.put("layout_json", rs.getString(3));
                    m.put("is_default", rs.getBoolean(4));
                    l.add(m);
                }
            }
        }
        return l;
    }

    /* ---------------- 打印模板 ---------------- */

    public static List<Map<String, Object>> printTemplates(String companyId, String entity) throws Exception {
        String sql = "SELECT id, name, paper, orientation, template_html, is_default FROM ext.print_templates "
                   + "WHERE company_id=? AND entity=? ORDER BY is_default DESC, name";
        List<Map<String, Object>> l = new ArrayList<Map<String, Object>>();
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, companyId);
            ps.setString(2, entity);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<String, Object>();
                    m.put("id", rs.getString(1));
                    m.put("name", rs.getString(2));
                    m.put("paper", rs.getString(3));
                    m.put("orientation", rs.getString(4));
                    m.put("template_html", rs.getString(5));
                    m.put("is_default", rs.getBoolean(6));
                    l.add(m);
                }
            }
        }
        return l;
    }

    public static String savePrintTemplate(String companyId, String entity, String name, String paper,  // 增：打印模板入口
                                           String orientation, String html, boolean isDefault) throws Exception {
        String id = Codec.ulid();
        String sql = "INSERT INTO ext.print_templates(id,company_id,entity,name,paper,orientation,"  // 增：打印模板 INSERT
                   + "template_html,is_default) VALUES(?,?,?,?,?,?,?,?)";
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, id);
            ps.setString(2, companyId);
            ps.setString(3, entity);
            ps.setString(4, name);
            ps.setString(5, paper);
            ps.setString(6, orientation);
            ps.setString(7, html);
            ps.setBoolean(8, isDefault);
            ps.executeUpdate();  // 执行 INSERT
        }
        return id;
    }

    /* ---------------- 提醒规则 ---------------- */

    public static List<Map<String, Object>> alertRules(String companyId) throws Exception {
        String sql = "SELECT id, entity, name, trigger_expr, offset_minutes, channel, is_active, last_fired_at "
                   + "FROM ext.alert_rules WHERE company_id=? ORDER BY entity, name";
        List<Map<String, Object>> l = new ArrayList<Map<String, Object>>();
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, companyId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<String, Object>();
                    m.put("id", rs.getString(1));
                    m.put("entity", rs.getString(2));
                    m.put("name", rs.getString(3));
                    m.put("trigger_expr", rs.getString(4));
                    m.put("offset_minutes", rs.getInt(5));
                    m.put("channel", rs.getString(6));
                    m.put("is_active", rs.getBoolean(7));
                    m.put("last_fired_at", rs.getTimestamp(8));
                    l.add(m);
                }
            }
        }
        return l;
    }

    public static String saveAlertRule(String companyId, String entity, String name, String expr,  // 增：提醒规则入口
                                       int offsetMinutes, String channel, String recipientsJson) throws Exception {
        String id = Codec.ulid();
        String sql = "INSERT INTO ext.alert_rules(id,company_id,entity,name,trigger_expr,offset_minutes,"  // 增：提醒规则 INSERT
                   + "channel,recipients_json) VALUES(?,?,?,?,?,?,?,?)";
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, id);
            ps.setString(2, companyId);
            ps.setString(3, entity);
            ps.setString(4, name);
            ps.setString(5, expr);
            ps.setInt(6, offsetMinutes);
            ps.setString(7, channel);
            ps.setString(8, recipientsJson);
            ps.executeUpdate();  // 执行 INSERT
        }
        return id;
    }

    public static boolean toggleAlertRule(String id, String companyId, boolean active) throws Exception {  // 改：启停提醒规则入口
        String sql = "UPDATE ext.alert_rules SET is_active=? WHERE id=? AND company_id=?";  // 改：启停提醒规则
        try (Connection c = Db.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setBoolean(1, active);
            ps.setString(2, id);
            ps.setString(3, companyId);
            return ps.executeUpdate() == 1;  // 执行 UPDATE
        }
    }
}
