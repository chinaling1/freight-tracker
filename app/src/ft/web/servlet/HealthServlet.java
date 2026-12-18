package ft.web.servlet;  // 包声明：Web 层

import ft.web.support.Web;

import ft.web.support.BaseServlet;

import java.io.IOException;  // 导入 IOException
import java.util.LinkedHashMap;  // 导入 LinkedHashMap：有序结果
import java.util.Map;  // 导入 Map

import javax.servlet.http.HttpServletRequest;  // 导入 HttpServletRequest
import javax.servlet.http.HttpServletResponse;  // 导入 HttpServletResponse

import ft.app.Config;  // 导入 Config：应用名/版本
import ft.db.Db;  // 导入 Db：数据库探测

/** 健康检查（供安装器与运维探测，不需登录）。 */
public final class HealthServlet extends BaseServlet {  // 类：健康检查（供安装器与运维探测，免登录）

    private static final long serialVersionUID = 1L;  // 序列化版本号

    protected void doGet(HttpServletRequest req, HttpServletResponse res) throws IOException {  // 功能：返回应用与数据库健康状态 JSON
        Map<String, Object> m = new LinkedHashMap<String, Object>();  // 结果 Map
        m.put("ok", true);  // 整体健康标记
        m.put("app", Config.APP_NAME);  // 应用名
        m.put("version", Config.VERSION);  // 版本号
        try {  // 开始探测数据库
            m.put("db", Db.queryInt("SELECT 1"));  // 执行 SELECT 1 验证连接
        } catch (Exception e) {  // 数据库异常（不抛出，返回错误信息）
            m.put("db", "error: " + e.getMessage());  // 把错误写进结果，便于运维定位
        }  // 探测结束
        json(res, m);  // 输出 JSON
    }  // 结束 doGet
}  // 结束健康检查 Servlet
